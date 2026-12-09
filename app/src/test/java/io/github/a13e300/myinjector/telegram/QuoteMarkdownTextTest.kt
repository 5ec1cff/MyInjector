package io.github.a13e300.myinjector.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteMarkdownTextTest {
    @Test fun protectsEveryMarkdownMarkerInsideQuote() {
        val original = "`code` ```pre``` **bold** __italic__ ||spoiler|| ~~strike~~"
        val protected = QuoteMarkdownText.protect(original, listOf(original.indices))!!
        assertEquals(original.length, protected.masked.length)
        assertFalse(protected.masked.any { it in "`*_~|" })
        assertEquals(original, protected.restore(protected.masked))
    }

    @Test fun keepsOutsideMarkdownAndProtectsSeveralQuotes() {
        val original = "**外部** 引用`a` 间隔__外部__ 引用~~b~~"
        val first = original.indexOf("引用") until original.indexOf(" 间隔")
        val last = original.lastIndexOf("引用") until original.length
        val protected = QuoteMarkdownText.protect(original, listOf(first, last))!!
        assertTrue(protected.masked.startsWith("**外部** "))
        assertTrue(protected.masked.contains("__外部__"))
        assertFalse(protected.masked.contains('`'))
        assertFalse(protected.masked.contains('~'))
        assertEquals(original, protected.restore(protected.masked))
    }

    @Test fun skipsMessagesWithoutQuoteMarkers() {
        assertNull(QuoteMarkdownText.protect("外部**bold** 引用普通文字", listOf(12..17)))
        assertNull(QuoteMarkdownText.protect("**bold**", emptyList()))
        assertNull(QuoteMarkdownText.protect("", listOf(IntRange.EMPTY)))
    }

    @Test fun keepsUnicodeAndExistingMarkerCharacters() {
        val original = "㐀㐁㐂㐃㐄 😀👨‍👩‍👧 `文字`"
        val protected = QuoteMarkdownText.protect(original, listOf(original.indices))!!
        assertTrue(protected.masked.startsWith("㐀㐁㐂㐃㐄 😀👨‍👩‍👧 "))
        assertEquals(original.length, protected.masked.length)
        assertEquals(original, protected.restore(protected.masked))
    }

    @Test fun restoresAfterOutsideMarkdownChangedTextOffsets() {
        val protected = QuoteMarkdownText.protect("**外部** 引用`文字`", listOf(7..12))!!
        val parsed = protected.masked.removePrefix("**外部**")
        assertEquals(" 引用`文字`", protected.restore(parsed))
    }

    @Test fun restoresUrlValuesCopiedFromMaskedText() {
        val original = "https://example.com/a__b?q=**x**"
        val protected = QuoteMarkdownText.protect(original, listOf(original.indices))!!
        assertEquals(original, protected.restore(protected.masked))
        assertEquals("https://example.com/a__b", protected.restore(protected.masked.substringBefore('?')))
    }

    @Test fun overlappingQuotesAreIdempotent() {
        val original = "前`a` **b**后"
        val protected = QuoteMarkdownText.protect(original, listOf(original.indices, 2..8))!!
        assertEquals(original, protected.restore(protected.masked))
    }

    @Test fun keepsHiddenLinkTargetsUnchanged() {
        val original = "链接`文字`"
        val url = "https://example.com/㐀㐁㐂㐃㐄"
        val protected = QuoteMarkdownText.protect(original, listOf(original.indices), url)!!
        assertEquals(url, protected.restore(url))
        assertEquals(original, protected.restore(protected.masked))
    }
}
