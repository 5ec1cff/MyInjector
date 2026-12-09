package io.github.a13e300.myinjector.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomEmojiMappingTest {
    private val emoji = "<animated-emoji data-document-id=\"123\">&#128512;</animated-emoji>"
    private val map = CustomEmojiMapping.EmotionMap(
        mapOf("[笑]" to CustomEmojiMapping.SingleEmoji("123", "😀")), Regex(Regex.escape("[笑]"))
    )

    @Test fun keepsNestedFormattingLinksAndAttributeText() {
        val html = "<DIV data-note='[笑] >'><b>你好[笑]</b><a href='https://example.com/[笑]'><i>[笑]</i></a></DIV>"
        val result = CustomEmojiMapping.convertClipboardText("你好[笑][笑]", html, map)!!
        assertEquals("<DIV data-note='[笑] >'><b>你好$emoji</b><a href='https://example.com/[笑]'><i>$emoji</i></a></DIV>", result.html)
        assertEquals("你好😀😀", result.text)
    }

    @Test fun decodesEntitiesForMatchingAndEscapesLiteralMarkup() {
        val result = CustomEmojiMapping.convertClipboardText(
            "<[笑]> & [笑]", "<b>&lt;&#91;笑&#93;&gt; &amp; [笑]</b>", map
        )!!
        assertEquals("<b>&lt;$emoji&gt; &amp; $emoji</b>", result.html)
        assertEquals("<😀> & 😀", result.text)
    }

    @Test fun leavesExistingEmojiCommentsAndNonMessageTextAlone() {
        val existing = "<animated-emoji data-document-id='456'><b>[笑]</b></animated-emoji>"
        val ignored = "<head><title>[笑]</title><style>.x{content:'[笑]'}</style></head><!--[笑]--><script>'[笑]'</script>"
        val result = CustomEmojiMapping.convertClipboardText(
            "[笑][笑]", "$ignored$existing<p>[笑]</p>", map
        )!!
        assertEquals("$ignored$existing<p>$emoji</p>", result.html)
        assertNull(CustomEmojiMapping.convertClipboardText(result.text, result.html, map))
    }

    @Test fun leavesClipboardUnchangedWhenOnlyAttributesMatch() {
        assertNull(CustomEmojiMapping.convertClipboardText("正文", "<a title='[笑]'>正文</a>", map))
        assertNull(CustomEmojiMapping.convertClipboardText("[笑]", "<b>[</b>笑]", map))
        assertNull(CustomEmojiMapping.convertClipboardText(null, null, map))
    }

    @Test fun keepsPlainTextEscapingAndProvidesActualPlainText() {
        val result = CustomEmojiMapping.convertClipboardText("<b> [笑]\n&", null, map)!!
        assertEquals("&lt;b&gt;&nbsp;$emoji<br>&amp;", result.html)
        assertEquals("<b> 😀\n&", result.text)
    }

    @Test fun supportsPackPreferenceInFormattedText() {
        val packs = map.copy(map = mapOf("[笑]" to CustomEmojiMapping.MultiEmoji(listOf(
            CustomEmojiMapping.MultiEmojiItem("123", "😀", "default"),
            CustomEmojiMapping.MultiEmojiItem("456", "😃", "other")
        ))))
        val result = CustomEmojiMapping.convertClipboardText(
            "!!use:other [笑]", "<b>!!use:other [笑]</b>", packs
        )!!
        assertEquals("<b><animated-emoji data-document-id=\"456\">&#128515;</animated-emoji></b>", result.html)
        assertEquals("😃", result.text)
    }

    @Test fun supportsHtmlWithoutPlainTextAndUnclosedTags() {
        val result = CustomEmojiMapping.convertClipboardText(null, "<b>[笑]", map)!!
        assertEquals("<b>$emoji", result.html)
        assertEquals("😀", result.text)
    }
}
