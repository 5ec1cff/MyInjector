package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal fun biliAvSelector(type: Class<*>): Method = type.declaredMethods.single {
    Modifier.isStatic(it.modifiers) && it.returnType == String::class.java &&
        it.parameterTypes.contentEquals(arrayOf(String::class.java, String::class.java))
}

internal data class BiliVideoId(val aid: Long, val bvid: String)

/** 只改当前标题区的 ID 文案，正文里的 BV 链接仍由宿主识别。 */
internal class BiliAvHeadlineScope(private val videoId: (Any) -> BiliVideoId) {
    private data class Frame(val mode: BiliVideoIdMode, var id: BiliVideoId? = null,
        var extra: Pair<Any, Any>? = null)
    private val stack = ThreadLocal.withInitial { mutableListOf<Frame>() }

    fun enter(receiver: Any, mode: BiliVideoIdMode = BiliVideoIdMode.AV) {
        val frames = stack.get()!!
        val frame = Frame(mode)
        frames.add(frame)
        if (mode != BiliVideoIdMode.BV) frame.id = videoId(receiver)
    }

    fun leave() {
        val frames = stack.get() ?: return
        if (frames.isNotEmpty()) frames.removeAt(frames.lastIndex)
        if (frames.isEmpty()) stack.remove()
    }

    fun text(original: Any?): Any? {
        val frame = stack.get()?.lastOrNull() ?: return original
        val id = frame.id ?: return original
        return if (frame.mode == BiliVideoIdMode.AV && id.aid > 0 && id.bvid.isNotEmpty() && original == id.bvid)
            "AV${id.aid}" else original
    }

    fun addAvItem(text: Any?, item: Any, create: (String) -> Any) {
        val frame = stack.get()?.lastOrNull() ?: return
        val id = frame.id ?: return
        if (frame.mode == BiliVideoIdMode.BOTH && id.aid > 0 && id.bvid.isNotEmpty() && text == id.bvid) {
            frame.extra = item to create("AV${id.aid}")
        }
    }

    fun items(original: Any?): Any? {
        val frame = stack.get()?.lastOrNull() ?: return original
        val extra = frame.extra ?: return original
        val items = original as? List<*> ?: return original
        val index = items.indexOfFirst { it === extra.first }
        if (index < 0) return original
        // 只改首次构建的元信息列表，后续复用该 BV 项时不重复插入。
        frame.extra = null
        return items.toMutableList().apply { add(index, extra.second) }
    }
}

internal class BiliAvHeadline(private val loader: ClassLoader, private val members: Map<String, ObfsInfo>) {
    private fun method(key: String) = DexMethod(members.getValue(key).descriptor).getMethodInstance(loader)
    val render = method("render")
    val item = loader.loadClass(members.getValue("item").className).declaredConstructors.single()
    val build = loader.loadClass("kotlin.collections.CollectionsKt").getMethod("build", List::class.java)
    private val helper = DexField(members.getValue("helper").descriptor).getFieldInstance(loader)
        .apply { isAccessible = true }
    private val aid = method("aid")
    private val bvid = method("bvid")
    val scope = BiliAvHeadlineScope { receiver ->
        val current = helper.get(receiver)
        BiliVideoId(aid.invoke(current) as Long, bvid.invoke(current) as String)
    }
}
