package io.github.a13e300.myinjector.systemui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeformOpacityTest {
    @Test fun clampsOpacityAndPreservesSystemFade() {
        val opacity = FreeformOpacity()
        opacity.percent = 0
        assertEquals(10, opacity.percent)
        assertEquals(0.04f, opacity.apply(0.4f), 0.0001f)
        opacity.percent = 150
        assertEquals(100, opacity.percent)
        assertEquals(0f, opacity.apply(0f), 0f)
    }

    @Test fun pinUsesOriginalAlphaAndRestoreKeepsValue() {
        val opacity = FreeformOpacity().apply { percent = 35 }
        for (pinMode in listOf(2, 3)) {
            opacity.mode = pinMode
            assertEquals(0.6f, opacity.apply(0.6f), 0f)
            assertEquals(35, opacity.percent)
        }
        for (windowMode in listOf(0, 1)) {
            opacity.mode = windowMode
            assertEquals(0.21f, opacity.apply(0.6f), 0.0001f)
        }
    }

    @Test fun leavingFreeformForgetsValueAndWindowsAreIndependent() {
        for (mode in listOf(1, 6)) {
            val first = FreeformOpacity().apply { percent = 25 }
            val second = FreeformOpacity().apply { percent = 70 }
            assertTrue(first.onWindowingMode(5))
            assertEquals(25, first.percent)
            assertFalse(first.onWindowingMode(mode))
            assertEquals(100, first.percent)
            assertTrue(first.onWindowingMode(5))
            assertEquals(100, first.percent)
            assertEquals(70, second.percent)
            assertEquals(100, FreeformOpacity().percent)
        }
    }
}
