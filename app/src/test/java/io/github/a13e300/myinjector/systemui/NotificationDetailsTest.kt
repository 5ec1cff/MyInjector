package io.github.a13e300.myinjector.systemui

import org.junit.Assert.*
import org.junit.Test

class NotificationDetailsTest {
    private fun details(real: String = "app", op: String = "app") = NotificationDetails(
        "channel-id", "很长的通知渠道名称\n保留完整值", "app", real, op, 42, 123, 1700000000000,
    )

    @Test fun preservesRealPackageAndSenderWithoutRepeatingMatchingPackages() {
        assertEquals(listOf("channelId", "channel", "pkg", "id", "initialPid", "time"),
            details().fields { "formatted" }.map { it.name })
        val fields = details("real.app", "sender.app").fields { "formatted" }
        assertEquals("real.app", fields.single { it.name == "realPkg" }.value)
        assertEquals("sender.app", fields.single { it.name == "opPkg" }.value)
    }

    @Test fun timestampHasTwoLinesAndCopyKeepsEveryFullValue() {
        val fields = details().fields { "2023-11-14 22:13:20.000" }
        assertTrue(fields.filter { it.name != "time" }.all { it.lines == 1 })
        val time = fields.single { it.name == "time" }
        assertEquals(2, time.lines)
        assertEquals("1700000000000\n2023-11-14 22:13:20.000", time.value)
        val copied = copyAllNotificationDetails(fields)
        assertTrue(copied.contains("channel: 很长的通知渠道名称\n保留完整值"))
        assertTrue(copied.endsWith("time: ${time.value}"))
        fields.forEach { assertTrue(copied.contains("${it.name}: ${it.value}")) }
    }

    @Test fun choosesLargerSideAndLeavesNativeActionsUntouched() {
        val viewport = DetailBounds(0, 0, 400, 800)
        val above = placeNotificationDetails(viewport, DetailBounds(20, 500, 380, 600), 680, 500, 12)!!
        assertTrue(above.above)
        assertEquals(0, above.top)
        assertEquals(488, above.height)
        val below = placeNotificationDetails(viewport, DetailBounds(20, 100, 380, 200), 300, 400, 12)!!
        assertFalse(below.above)
        assertEquals(312, below.top)
        assertEquals(400, below.height)
    }

    @Test fun capsLongListsAndStaysInsideInsetsOnNarrowDisplays() {
        val viewport = DetailBounds(16, 48, 384, 760)
        val placement = placeNotificationDetails(viewport, DetailBounds(-30, 80, 450, 200), 300, 1000, 12)!!
        assertEquals(16, placement.left)
        assertEquals(368, placement.width)
        assertEquals(448, placement.height)
        assertEquals(760, placement.top + placement.height)
        assertNull(placeNotificationDetails(viewport, viewport, 760, 100, 12))
    }
}
