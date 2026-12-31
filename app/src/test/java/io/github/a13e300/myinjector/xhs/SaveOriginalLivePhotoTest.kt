package io.github.a13e300.myinjector.xhs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class SaveOriginalLivePhotoTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun jpegIsCopiedWithoutReencodingAndCacheSurvivesEncoderCleanup() {
        val bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2, 3)
        val source = temporary.newFile("cached_image").apply { writeBytes(bytes) }
        val outputDir = temporary.newFolder("output")
        val cover = prepareXhsLivePhotoCover(source, outputDir) { _, _ -> error("Unexpected decode") }
        assertNotEquals(source, cover)
        assertEquals("jpg", cover.extension)
        assertArrayEquals(bytes, cover.readBytes())
        cover.delete()
        assertTrue(source.exists())
        assertArrayEquals(bytes, source.readBytes())
    }

    @Test fun nonJpegIsConvertedByContentsEvenIfNamedJpg() {
        val source = temporary.newFile("cached.jpg").apply { writeText("RIFF WEBP") }
        val cover = prepareXhsLivePhotoCover(source, temporary.newFolder("output")) { input, target ->
            assertEquals(source, input)
            target.writeBytes(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))
        }
        assertEquals(3L, cover.length())
        assertEquals("RIFF WEBP", source.readText())
    }

    @Test fun failedConversionRemovesPartialOutputAndKeepsSource() {
        val source = temporary.newFile("cached").apply { writeText("original") }
        val outputDir = temporary.newFolder("output")
        val failure = runCatching {
            prepareXhsLivePhotoCover(source, outputDir) { _, target ->
                target.writeText("partial")
                throw IOException("decode failed")
            }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(outputDir.listFiles()!!.isEmpty())
        assertEquals("original", source.readText())
    }

    @Test fun emptyOutputIsRejected() {
        val source = temporary.newFile("empty")
        val outputDir = temporary.newFolder("output")
        assertTrue(runCatching { prepareXhsLivePhotoCover(source, outputDir) { _, _ -> } }.isFailure)
        assertTrue(outputDir.listFiles()!!.isEmpty())
    }
}
