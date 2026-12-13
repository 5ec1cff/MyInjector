package io.github.a13e300.myinjector.bili

internal data class BiliCommentCopyText(val text: String, val html: String)

/** content 使用原生复制的 rawText，保留表情文字、空白和换行。 */
internal fun biliCommentCopyText(author: String, content: String, url: String): BiliCommentCopyText {
    fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
    val label = "[bilibili] @$author 的评论"
    val body = escape(content).replace("\r\n", "\n").replace("\r", "\n").replace("\n", "<br>")
    return BiliCommentCopyText(
        "$label\n$content\n$url",
        "<a href=\"${escape(url)}\">${escape(label)}</a><br><blockquote>$body</blockquote>",
    )
}
