package io.github.a13e300.myinjector.battery

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryInfoReaderTest {
    private class Source : BatteryInfoReader.Source {
        val official = mutableMapOf<String, String>()
        val miCharge = mutableMapOf<String, String>()
        val sysfs = mutableMapOf<String, String>()
        val properties = mutableMapOf<Int, Long>()
        var cycles: Int? = null
        override fun official(key: String) = official[key]
        override fun miCharge(method: String) = miCharge[method]
        override fun sysfs(path: String) = sysfs[path]
        override fun property(id: Int) = properties[id]
        override fun broadcastCycles() = cycles
    }

    @Test fun healthPropertyMustNeverBecomeCycleCount() {
        val source = Source().apply { properties[10] = 94 }
        val info = BatteryInfoReader(source).read()
        assertEquals(94, info.health)
        assertNull(info.cycles)
        source.cycles = 567
        assertEquals(567L, BatteryInfoReader(source).read().cycles)
    }

    @Test fun invalidOfficialCapacitiesFallBackToValidSysfsValues() {
        val source = Source().apply {
            official["full"] = "-1"
            official["design"] = "0"
            sysfs["/sys/class/power_supply/battery/charge_full"] = "bad"
            sysfs["/sys/class/power_supply/battery/charge_full_design"] = "-1"
            sysfs["/sys/class/power_supply/bms/charge_full"] = "4900000\n"
            sysfs["/sys/class/power_supply/bms/charge_full_design"] = "5000000"
        }
        val info = BatteryInfoReader(source).read()
        assertEquals(4900000L, info.fullCapacity)
        assertEquals(5000000L, info.designCapacity)
        assertEquals(98, info.health)
        assertEquals(98, info.maxCapacity)
    }

    @Test fun deviceHealthCanDifferFromCapacityRatioAndZeroCyclesAreValid() {
        val source = Source().apply {
            official["full"] = "5100000"
            official["design"] = "5000000"
            miCharge["getBatterySoh"] = " 97 "
            miCharge["getBatteryCycleCount"] = "0"
            cycles = 100
        }
        val info = BatteryInfoReader(source).read()
        assertEquals(97, info.health)
        assertEquals(100, info.maxCapacity)
        assertEquals(0L, info.cycles)
    }

    @Test fun unavailableAndInvalidReadingsStayUnknown() {
        val source = Source().apply {
            official["full"] = Long.MIN_VALUE.toString()
            miCharge["getBatterySoh"] = "101"
            miCharge["getBatteryCycleCount"] = "-1"
            properties[10] = Long.MIN_VALUE
            cycles = -1
        }
        val info = BatteryInfoReader(source).read()
        assertNull(info.health)
        assertNull(info.cycles)
        assertNull(info.fullCapacity)
        assertNull(info.designCapacity)
        assertNull(info.maxCapacity)
        assertNull(info.productionDate)
        assertNull(info.firstUseDate)
    }

    @Test fun invalidHealthFallsBackToMtkSohAndCycles() {
        val source = Source().apply {
            miCharge["getBatterySoh"] = "0"
            properties[10] = 101
            sysfs["/sys/class/power_supply/mtk-gauge/soh"] = "95"
            sysfs["/sys/class/power_supply/mtk-gauge/cycle_count"] = "321"
        }
        val info = BatteryInfoReader(source).read()
        assertEquals(95, info.health)
        assertEquals(321L, info.cycles)
    }

    @Test fun invalidCalendarDatesFallBackToFrameworkOrSysfs() {
        val expected = LocalDate.of(2026, 1, 2)
        val source = Source().apply {
            official["production"] = "20260230"
            official["firstUse"] = "99999999"
            properties[7] = expected.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            properties[8] = 0
            sysfs["/sys/class/power_supply/battery/first_usage_date"] = "20260117"
        }
        val info = BatteryInfoReader(source).read()
        assertEquals(expected, info.productionDate)
        assertEquals(LocalDate.of(2026, 1, 17), info.firstUseDate)
    }
}
