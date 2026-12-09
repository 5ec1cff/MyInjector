package io.github.a13e300.myinjector.telegram

// Keep UTF-16 lengths unchanged so Telegram can still calculate entity offsets.
internal class QuoteMarkdownText private constructor(
    val masked: String,
    private val originals: String,
    private val markers: String
) {
    fun restore(text: String): String {
        val chars = text.toCharArray()
        for (i in chars.indices) {
            val index = markers.indexOf(chars[i])
            if (index >= 0) chars[i] = originals[index]
        }
        return chars.concatToString()
    }

    companion object {
        fun protect(text: String, ranges: List<IntRange>, reserved: String = ""): QuoteMarkdownText? {
            val originals = "`*_~|"
            if (ranges.none { range -> range.any { it in text.indices && text[it] in originals } }) return null
            // Unused letters keep URL matching valid while hiding Markdown.
            val markers = (0x3400..0x4dbf).asSequence().map { it.toChar() }
                .filter { it !in text && it !in reserved }.take(originals.length).joinToString("")
            check(markers.length == originals.length) { "No free quote Markdown markers" }
            val chars = text.toCharArray()
            for (range in ranges) {
                for (i in range) {
                    if (i !in chars.indices) continue
                    val index = originals.indexOf(chars[i])
                    if (index >= 0) chars[i] = markers[index]
                }
            }
            return QuoteMarkdownText(chars.concatToString(), originals, markers)
        }
    }
}
