package io.github.a13e300.myinjector.bili

import org.junit.Assert.assertEquals
import org.junit.Test

class BiliCommentCopyTextTest {
    private val url = "https://www.bilibili.com/video/av123?comment_on=1&comment_root_id=456#reply456"

    @Test
    fun keepsEmojiNamesMentionsAndOriginalWhitespaceInPlainText() {
        val body = "  [doge][妙啊] @朋友 😀\n\t第二行  "
        val result = biliCommentCopyText("测试用户", body, url)
        assertEquals("[bilibili] @测试用户 的评论\n$body\n$url", result.text)
        assertEquals(
            "<a href=\"${url.replace("&", "&amp;")}\">[bilibili] @测试用户 的评论</a><br>" +
                "<blockquote>  [doge][妙啊] @朋友 😀<br>\t第二行  </blockquote>", result.html,
        )
    }

    @Test
    fun escapesHtmlInNameCommentAndLinkWithoutChangingPlainText() {
        val author = "A&B<\"'"
        val body = "<img src=x onerror='x'> & \"原文\""
        val link = "$url\"<"
        val result = biliCommentCopyText(author, body, link)
        assertEquals("[bilibili] @$author 的评论\n$body\n$link", result.text)
        assertEquals(
            "<a href=\"${url.replace("&", "&amp;")}&quot;&lt;\">" +
                "[bilibili] @A&amp;B&lt;&quot;&#39; 的评论</a><br>" +
                "<blockquote>&lt;img src=x onerror=&#39;x&#39;&gt; &amp; &quot;原文&quot;</blockquote>", result.html,
        )
    }

    @Test
    fun rendersLineEndingsInHtmlAndKeepsEmptyBody() {
        val body = "第一行\r\n第二行\r第三行\n"
        val result = biliCommentCopyText("用户", body, url)
        assertEquals("[bilibili] @用户 的评论\n$body\n$url", result.text)
        assertEquals("第一行<br>第二行<br>第三行<br>", result.html.substringAfter("<blockquote>").substringBefore("</blockquote>"))
        val empty = biliCommentCopyText("用户", "", url)
        assertEquals("[bilibili] @用户 的评论\n\n$url", empty.text)
        assertEquals("", empty.html.substringAfter("<blockquote>").substringBefore("</blockquote>"))
    }
}
