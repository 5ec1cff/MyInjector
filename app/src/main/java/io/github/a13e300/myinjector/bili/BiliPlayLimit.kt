package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import org.luckypray.dexkit.wrap.DexField
import java.lang.reflect.Proxy

internal fun biliPlayLimitContinuation(loader: ClassLoader, delegate: Any, transform: (Any?) -> Any?): Any {
    val continuation = loader.loadClass("kotlin.coroutines.Continuation")
    val resume = continuation.getMethod("resumeWith", Any::class.java)
    return Proxy.newProxyInstance(loader, arrayOf(continuation)) { _, method, args ->
        if (method.name == "resumeWith") resume.invoke(delegate, transform(args!![0]))
        else method.invoke(delegate, *(args ?: emptyArray()))
    }
}

internal class BiliPlayLimit(
    private val loader: ClassLoader,
    private val enabled: () -> Boolean,
    val store: BiliPlayRestrictionStore,
    private val onError: (String, Throwable) -> Unit,
) {
    val proto = BiliHostProto(loader)
    private lateinit var kotlinSupport: java.lang.reflect.Field

    fun install(creator: ObfsTableCreator, hooks: MutableList<Unhook>) {
        runCatching {
            val info = creator.create("playLimit.kotlinSupport", ::locateBiliKArcSupport)
            kotlinSupport = DexField(info.descriptor).getFieldInstance(loader).apply { isAccessible = true }
            installKotlin(hooks)
        }.onFailure { onError("安装新版播放限制 Hook", it) }
        for ((type, name, kind) in listOf(
            Triple("app.playerunite.v1.PlayerMoss", "executePlayViewUnite", "unite"),
            Triple("app.playurl.v1.PlayURLMoss", "executePlayView", "legacy"),
        )) runCatching {
            val moss = proto.type(type)
            hooks += proto.method(moss, name, 1).hookAfter { param ->
                if (param.throwable != null || param.result == null) return@hookAfter
                runCatching { param.result = process(param.args[0]!!, param.result!!, kind) }
                    .onFailure { onError("处理播放响应 ($kind)", it) }
            }
            val async = if (kind == "unite") "playViewUnite" else "playView"
            hooks += proto.method(moss, async, 2).hookBefore { param ->
                val request = param.args[0]!!
                val delegate = param.args[1] ?: return@hookBefore
                param.args[1] = responseHandler(delegate) { process(request, it, kind) }
            }
        }.onFailure { onError("安装播放限制 Hook ($kind)", it) }
    }

    private fun installKotlin(hooks: MutableList<Unhook>) {
        val moss = proto.type("app.playerunite.v1.KPlayerMoss")
        val request = proto.type("app.playerunite.v1.KPlayViewUniteReq")
        val continuation = loader.loadClass("kotlin.coroutines.Continuation")
        val suspended = loader.loadClass("kotlin.coroutines.intrinsics.IntrinsicsKt")
            .getMethod("getCOROUTINE_SUSPENDED").invoke(null)
        val reply = proto.type("app.playerunite.v1.KPlayViewUniteReply")
        fun transform(req: Any, value: Any?): Any? = if (reply.isInstance(value)) runCatching {
            process(req, value!!, "kotlin")
        }.onFailure { onError("处理新版播放响应", it) }.getOrDefault(value) else value
        hooks += moss.getDeclaredMethod("playViewUnite", request, continuation).hook(before = { param ->
            val req = param.args[0]!!
            val delegate = param.args[1]!!
            param.args[1] = biliPlayLimitContinuation(loader, delegate) { transform(req, it) }
        }, after = { param ->
            if (param.throwable == null && param.result !== suspended)
                param.result = transform(param.args[0]!!, param.result)
        })
    }

    fun responseHandler(delegate: Any, transform: (Any) -> Any): Any {
        val type = loader.loadClass("com.bilibili.lib.moss.api.MossResponseHandler")
        return Proxy.newProxyInstance(loader, arrayOf(type)) { _, method, args ->
            val values = args?.copyOf() ?: emptyArray()
            if (method.name == "onNext" && values.firstOrNull() != null) {
                values[0] = runCatching { transform(values[0]!!) }
                    .onFailure { onError("处理异步播放响应", it) }.getOrDefault(values[0])
            }
            method.invoke(delegate, *values)
        }
    }

    fun process(request: Any, response: Any, kind: String): Any {
        val kotlin = kind == "kotlin"
        val legacy = kind == "legacy"
        val vod = if (legacy) request else proto.call(request, "getVod")
        val video = if (legacy) null else proto.call(response, "getPlayArc")
        val responseAid = video?.let { proto.number(it, "getAid") } ?: 0L
        val aid = responseAid.takeIf { it > 0 } ?: vod?.let { proto.number(it, "getAid") } ?: 0L
        val responseCid = video?.let { proto.number(it, "getCid") } ?: 0L
        val cid = responseCid.takeIf { it > 0 } ?: vod?.let { proto.number(it, "getCid") } ?: 0L
        val arc = proto.call(response, if (legacy) "getPlayArc" else "getPlayArcConf") ?: return response
        val values = if (legacy) BiliPlayAbility.entries.mapNotNull { ability ->
            ability.legacyGetter?.takeIf { proto.get(arc, it.replaceFirst("get", "has")) == true }
                ?.let { ability to restriction(proto.get(arc, it), false, true) }
        }.toMap() else {
            val map = proto.get(arc, if (kotlin) "getArcConfs" else "getArcConfsMap") as Map<*, *>
            BiliPlayAbility.entries.mapNotNull { ability ->
                map[ability.id]?.let { ability to restriction(it, kotlin) }
            }.toMap()
        }
        store.record(BiliPlayTarget(aid, cid), BiliPlayRestrictions(values))
        if (!enabled()) return response
        if (legacy) {
            val copy = proto.copy(response)
            val playArc = proto.copy(arc)
            for (ability in BiliPlayAbility.entries) ability.legacyGetter?.let { getter ->
                val conf = proto.copy(proto.get(arc, getter))
                proto.set(conf, "setDisabled", false)
                proto.set(conf, "setIsSupport", true)
                proto.call(conf, "clearUnsupportScene")
                proto.set(playArc, getter.replaceFirst("get", "set"), conf)
            }
            proto.set(copy, "setPlayArc", playArc)
            return copy
        }
        return if (kotlin) {
            val original = proto.get(arc, "getArcConfs") as Map<*, *>
            val constructor = kotlinSupport.declaringClass.declaredConstructors.single {
                it.parameterTypes.take(3) == listOf(Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            }.apply { isAccessible = true }
            val args = arrayOfNulls<Any>(constructor.parameterCount)
            args[0] = 3; args[1] = true; args[2] = false
            val supported = constructor.newInstance(*args)
            val map = original.toMutableMap()
            BiliPlayAbility.entries.forEach { map[it.id] = supported }
            val conf = arc.javaClass.getDeclaredConstructor(Int::class.javaPrimitiveType, Map::class.java)
                .apply { isAccessible = true }.newInstance(1, map)
            proto.copyKotlin(response, conf)
        } else {
            val copy = proto.copy(response)
            val conf = proto.make("playershared.PlayArcConf")
            val supported = proto.make("playershared.ArcConf")
            proto.set(supported, "setIsSupport", true)
            @Suppress("UNCHECKED_CAST")
            val map = proto.get(conf, "internalGetMutableArcConfs") as MutableMap<Int, Any>
            BiliPlayAbility.entries.forEach { map[it.id] = supported }
            proto.set(copy, "mergePlayArcConf", conf)
            copy
        }
    }

    private fun restriction(conf: Any, kotlin: Boolean, legacy: Boolean = false): BiliPlayRestriction {
        val extra = proto.call(conf, "getExtraContent")
        val reason = extra?.let { proto.get(it, "getDisabledReason") as String }.orEmpty()
        // Java unite 的枚举列表会丢失未知编号，读取原始数值列表。
        val sceneGetter = when {
            kotlin -> "getUnsupportScene"
            legacy -> "getUnsupportSceneList"
            else -> "getUnsupportSceneValueList"
        }
        val scenes = proto.list(conf, sceneGetter)
            .map { if (kotlin) proto.number(it!!, "getValue").toString() else it.toString() }
        return BiliPlayRestriction(if (kotlin) kotlinSupport.getBoolean(conf)
            else proto.get(conf, "getIsSupport") as Boolean,
            proto.get(conf, "getDisabled") as Boolean, reason, scenes)
    }
}
