package io.github.a13e300.myinjector.bili

import org.junit.Assert.*
import org.junit.Test

class BiliCommentEmoteTest {
    private val first = BiliCommentEmoteLabel("[测试表情]", 1234567890123)
    private val second = BiliCommentEmoteLabel("另一个表情", 456)
    private fun args(text: Any?) = arrayOf<Any?>(text, null, null, null, 2, false, 1, 1,
        null, null, null, 1597440, 1023)

    @Test
    fun formatsPackageIdAndAllowsFullLabelToWrap() {
        val scope = BiliCommentEmoteScope { it as BiliCommentEmoteLabel }
        scope.enter(first, true)
        val values = args(first.text)
        val original = values.copyOf()
        scope.updateText(values)
        assertEquals("[测试表情] (1234567890123)", values[0])
        assertEquals(true, values[5])
        assertEquals(Int.MAX_VALUE, values[6])
        assertEquals(1023 and ((1 shl 5) or (1 shl 6)).inv(), values.last())
        for (i in 1..11) if (i != 5 && i != 6) assertEquals(original[i], values[i])
        val once = values.copyOf()
        scope.updateText(values)
        assertArrayEquals(once, values)
        scope.leave()
        val outside = args(first.text)
        scope.updateText(outside)
        assertArrayEquals(original, outside)
    }

    @Test
    fun missingPackageEmptyTextAndOtherTextKeepOriginalArguments() {
        val scope = BiliCommentEmoteScope { it as BiliCommentEmoteLabel }
        for (label in listOf(first.copy(packageId = 0), first.copy(packageId = -1), first.copy(text = ""))) {
            scope.enter(label, true)
            val values = args(label.text)
            val original = values.copyOf()
            scope.updateText(values)
            assertArrayEquals(original, values)
            scope.leave()
        }
        scope.enter(first, true)
        for (text in listOf(null, "其他文字", first.packageId)) {
            val values = args(text)
            val original = values.copyOf()
            scope.updateText(values)
            assertArrayEquals(original, values)
        }
        scope.leave()
    }

    @Test
    fun nestedDisabledAndFailedReadDoNotUseOuterPackage() {
        val scope = BiliCommentEmoteScope { it as? BiliCommentEmoteLabel ?: error("missing emote") }
        scope.enter(first, true)
        scope.enter(second, true)
        val inner = args(second.text)
        scope.updateText(inner)
        assertEquals("另一个表情 (456)", inner[0])
        scope.leave()
        scope.enter(Unit, false)
        val disabled = args(first.text)
        scope.updateText(disabled)
        assertEquals(first.text, disabled[0])
        scope.leave()
        assertThrows(IllegalStateException::class.java) { scope.enter(Unit, true) }
        val failed = args(first.text)
        scope.updateText(failed)
        assertEquals(first.text, failed[0])
        scope.leave()
        val outer = args(first.text)
        scope.updateText(outer)
        assertEquals("[测试表情] (1234567890123)", outer[0])
        scope.leave()
    }

    @Test
    fun anotherThreadDoesNotUseCurrentPopup() {
        val scope = BiliCommentEmoteScope { it as BiliCommentEmoteLabel }
        scope.enter(first, true)
        val values = args(first.text)
        val worker = Thread { scope.updateText(values) }
        worker.start()
        worker.join()
        assertEquals(first.text, values[0])
        scope.leave()
    }
}
