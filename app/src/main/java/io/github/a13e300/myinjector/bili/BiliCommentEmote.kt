package io.github.a13e300.myinjector.bili

import io.github.a13e300.myinjector.arch.ObfsInfo
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal data class BiliCommentEmoteLabel(val text: String, val packageId: Long)

/** 只修改表情预览里的文字，不写回评论、表情模型或复制内容。 */
internal class BiliCommentEmoteScope(private val readLabel: (Any) -> BiliCommentEmoteLabel) {
    private val stack = ThreadLocal<MutableList<BiliCommentEmoteLabel?>>()

    fun enter(emote: Any, enabled: Boolean) {
        val frames = stack.get() ?: mutableListOf<BiliCommentEmoteLabel?>().also { stack.set(it) }
        frames.add(null)
        if (enabled) frames[frames.lastIndex] = readLabel(emote)
    }

    fun leave() {
        val frames = stack.get() ?: return
        frames.removeAt(frames.lastIndex)
        if (frames.isEmpty()) stack.remove()
    }

    fun updateText(args: Array<Any?>) {
        val label = stack.get()?.lastOrNull() ?: return
        if (label.packageId <= 0 || label.text.isEmpty() || args[0] != label.text) return
        args[0] = "${label.text} (${label.packageId})"
        // 原弹窗只显示一行，允许换行才能完整显示名称和包 ID。
        args[5] = true
        args[6] = Int.MAX_VALUE
        args[args.lastIndex] = (args.last() as Int) and ((1 shl 5) or (1 shl 6)).inv()
    }
}

internal class BiliCommentEmote(private val loader: ClassLoader, private val members: Map<String, ObfsInfo>) {
    private fun method(key: String) = DexMethod(members.getValue(key).descriptor).getMethodInstance(loader)
        .apply { isAccessible = true }
    private fun field(key: String) = DexField(members.getValue(key).descriptor).getFieldInstance(loader)
        .apply { isAccessible = true }

    val content = method("content")
    val text = method("text")
    private val packageId = field("packageId")
    private val emoteText = field("emoteText")
    private val jumpTitle = field("jumpTitle")
    val scope = BiliCommentEmoteScope { emote ->
        // 与宿主保持一致：有跳转标题时优先显示它，否则显示表情文本。
        val title = (jumpTitle.get(emote) as? String)?.takeIf { it.isNotEmpty() }
            ?: (emoteText.get(emote) as String)
        BiliCommentEmoteLabel(title, packageId.getLong(emote))
    }
}
