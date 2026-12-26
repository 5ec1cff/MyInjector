package io.github.a13e300.myinjector.bili

import android.net.Uri
import android.os.Handler
import android.os.Looper
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import java.lang.reflect.Proxy
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/** 仅在听视频接口缺少分 P 或音轨时，使用普通视频接口补齐。 */
internal class BiliListenUnlock(
    private val proto: BiliHostProto,
    private val enabled: () -> Boolean,
    private val onError: (String, Throwable) -> Unit,
) {
    // 闲置后退出工作线程，卸载 Hook 时仍允许已排队的回调完成。
    private val worker by lazy { ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "MyInjector-BiliListen").apply { isDaemon = true }
    } }

    fun install(hooks: MutableList<Unhook>) {
        runCatching {
            val channels = proto.loader.loadClass("com.bilibili.lib.sharewrapper.online.api.ShareChannels")
            val item = proto.loader.loadClass("com.bilibili.lib.sharewrapper.online.api.ShareChannels\$ChannelItem")
            hooks += channels.getDeclaredMethod("getBelowChannels").hookAfter { param ->
                if (!enabled() || param.throwable != null) return@hookAfter
                runCatching {
                    val original = param.result as? List<*> ?: return@runCatching
                    if (original.any { proto.get(it!!, "getShareChannel") == "LISTEN" }) return@runCatching
                    val position = original.indexOfFirst { proto.get(it!!, "getShareChannel") == "PLAY_BACKGROUND_OFF" }
                    if (position < 0) return@runCatching
                    val entry = proto.make(item)
                    proto.set(entry, "setName", "听视频")
                    proto.set(entry, "setShareChannel", "LISTEN")
                    proto.set(entry, "setPicture", "https://i0.hdslb.com/bfs/share/f88d8c420a59ff1ca5975b38722408056e7337b7.png")
                    param.result = ArrayList(original).apply { add(position, entry) }
                }.onFailure { onError("添加旧版听视频菜单", it) }
            }
        }.onFailure { onError("安装旧版听视频菜单 Hook", it) }
        runCatching {
            val moss = proto.type("app.listener.v1.ListenerMoss")
            for (name in listOf("playlist", "rcmdPlaylist", "playHistory")) {
                hooks += proto.method(moss, name, 2).hookBefore { param ->
                    if (!enabled()) return@hookBefore
                    val request = param.args[0]!!
                    param.args[1] = wrap(param.args[1]!!) { response -> playlist(request, response) }
                }
            }
            hooks += proto.method(moss, "executePlayURL", 1).hookAfter { param ->
                if (!enabled() || param.throwable != null || param.result == null) return@hookAfter
                runCatching { param.result = playUrl(param.args[0]!!, param.result!!) }
                    .onFailure { onError("补齐听视频音轨", it) }
            }
            hooks += proto.method(moss, "playURL", 2).hookBefore { param ->
                if (!enabled()) return@hookBefore
                val request = param.args[0]!!
                param.args[1] = wrap(param.args[1]!!) { response -> playUrl(request, response) }
            }
        }.onFailure { onError("安装听视频限制 Hook", it) }
        runCatching {
            val view = proto.type("app.view.v1.ViewMoss")
            hooks += proto.method(view, "executeView", 1).hookAfter { param ->
                if (!enabled() || param.throwable != null || param.result == null) return@hookAfter
                runCatching {
                    val result = proto.copy(param.result!!)
                    val config = proto.copy(proto.get(result, "getConfig"))
                    proto.set(config, "setShowListenButton", true)
                    proto.set(result, "setConfig", config)
                    param.result = result
                }.onFailure { onError("显示旧版听视频入口", it) }
            }
        }.onFailure { onError("安装旧版听视频入口 Hook", it) }
    }

    private fun wrap(delegate: Any, transform: (Any) -> Any): Any {
        val type = proto.loader.loadClass("com.bilibili.lib.moss.api.MossResponseHandler")
        return Proxy.newProxyInstance(proto.loader, arrayOf(type)) { _, method, args ->
            val values = args?.copyOf() ?: emptyArray()
            if (method.returnType != Void.TYPE) return@newProxyInstance method.invoke(delegate, *values)
            val caller = Looper.myLooper()?.let(::Handler)
            // 所有事件串行排队，保持 onNext、onCompleted 顺序，网络请求不占用回调线程。
            worker.execute {
                if (method.name == "onNext" && enabled() && values.firstOrNull() != null) {
                    values[0] = runCatching { transform(values[0]!!) }
                        .onFailure { onError("补齐听视频响应", it) }.getOrDefault(values[0])
                }
                val deliver = Runnable {
                    runCatching { method.invoke(delegate, *values) }
                        .onFailure { onError("交付听视频响应", it) }
                }
                if (caller == null) deliver.run() else caller.post(deliver)
            }
            null
        }
    }

    fun playlist(request: Any, response: Any): Any {
        val original = proto.list(response, "getListList")
        if (original.none { proto.number(it!!, "getPlayable") != 0L }) return response
        val copy = proto.copy(response)
        for (item in proto.list(copy, "getListList")) {
            item ?: continue
            if (proto.number(item, "getPlayable") == 0L) continue
            if (proto.number(item, "getPartsCount") == 0L) {
                val aid = proto.number(proto.get(item, "getArc"), "getOid")
                if (aid <= 0) continue
                val req = proto.make("app.view.v1.ViewReq")
                proto.set(req, "setAid", aid)
                proto.set(req, "setPlayerArgs", proto.get(request, "getPlayerArgs"))
                val view = proto.call(proto.make("app.view.v1.ViewMoss"), "executeView", req)!!
                val parts = proto.list(view, "getPagesList").mapNotNull { page ->
                    val value = proto.get(page!!, "getPage")
                    val cid = proto.number(value, "getCid")
                    if (cid <= 0) return@mapNotNull null
                    proto.make("app.listener.v1.BKArcPart").apply {
                        proto.set(this, "setOid", aid)
                        proto.set(this, "setSubId", cid)
                        proto.set(this, "setDuration", proto.number(value, "getDuration"))
                        proto.set(this, "setPage", proto.number(value, "getPage"))
                        proto.set(this, "setTitle", proto.get(value, "getPart"))
                    }
                }
                if (parts.isEmpty()) continue
                proto.set(item, "addAllParts", parts)
            }
            proto.set(item, "setPlayable", 0)
        }
        return copy
    }

    fun playUrl(request: Any, response: Any): Any {
        val existing = proto.get(response, "getPlayerInfoMap") as Map<*, *>
        if (proto.number(response, "getPlayable") == 0L && existing.isNotEmpty()) return response
        val item = proto.get(request, "getItem")
        val aid = proto.number(item, "getOid")
        if (aid <= 0) return response
        val player = proto.get(request, "getPlayerArgs")
        val map = linkedMapOf<Long, Any>()
        for (value in proto.list(item, "getSubIdList")) {
            val cid = (value as Number).toLong()
            val req = proto.make("app.playurl.v1.PlayViewReq")
            proto.set(req, "setAid", aid)
            proto.set(req, "setCid", cid)
            proto.set(req, "setQn", proto.number(player, "getQn"))
            // 听视频需要独立音轨，请求 DASH，同时保留原有能力位。
            proto.set(req, "setFnval", proto.number(player, "getFnval") or 16L)
            proto.set(req, "setForceHost", proto.number(player, "getForceHost"))
            proto.set(req, "setFourk", true)
            val reply = proto.call(proto.make("app.playurl.v1.PlayURLMoss"), "executePlayView", req)!!
            val video = proto.get(reply, "getVideoInfo")
            val info = audioInfo(video, proto.number(player, "getFnval")) ?: continue
            map[cid] = info
        }
        if (map.isEmpty()) return response
        val result = proto.copy(response)
        proto.set(result, "setItem", item)
        @Suppress("UNCHECKED_CAST")
        (proto.get(result, "getMutablePlayerInfoMap") as MutableMap<Long, Any>).putAll(map)
        proto.set(result, "setPlayable", 0)
        return result
    }

    fun audioInfo(video: Any, fnval: Long): Any? {
        val audio = proto.list(video, "getDashAudioList")
        if (audio.isEmpty()) return null
        var deadline = 0L
        val tracks = audio.map { entry ->
            val value = entry!!
            val url = proto.get(value, "getBaseUrl") as String
            if (deadline == 0L) deadline = Uri.parse(url).getQueryParameter("deadline")?.toLongOrNull() ?: 0
            proto.make("app.listener.v1.DashItem").apply {
                for (field in listOf("Id", "Size", "Bandwidth", "BaseUrl"))
                    proto.set(this, "set$field", proto.get(value, "get$field"))
                proto.set(this, "addAllBackupUrl", proto.list(value, "getBackupUrlList"))
            }
        }
        val dash = proto.make("app.listener.v1.PlayDASH")
        proto.set(dash, "addAllAudio", tracks)
        proto.set(dash, "setDuration", ceil(proto.number(video, "getTimelength") / 1000.0).toInt())
        val info = proto.make("app.listener.v1.PlayInfo")
        for ((target, source) in listOf("Format" to "Format", "Length" to "Timelength",
            "Qn" to "Quality", "VideoCodecid" to "VideoCodecid"))
            proto.set(info, "set$target", proto.get(video, "get$source"))
        proto.set(info, "setFnval", fnval)
        proto.set(info, "setExpireTime", deadline)
        proto.set(info, "setPlayDash", dash)
        val formats = proto.list(video, "getStreamListList").map { stream ->
            val value = proto.get(stream!!, "getStreamInfo")
            proto.make("app.listener.v1.FormatDescription").apply {
                for (field in listOf("Description", "DisplayDesc", "Format", "Quality", "Superscript"))
                    proto.set(this, "set$field", proto.get(value, "get$field"))
            }
        }
        proto.set(info, "addAllFormats", formats)
        return info
    }
}
