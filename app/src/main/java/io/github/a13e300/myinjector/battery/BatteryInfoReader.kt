/*
 * Adapted from HyperCeiler BatteryHealth.kt and MoreBatteryInfoNew.kt.
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.a13e300.myinjector.battery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** 容量保留 µAh，显示时才换算为 mAh。 */
internal data class BatteryInfo(
    val designCapacity: Long?,
    val fullCapacity: Long?,
    val health: Int?,
    val maxCapacity: Int?,
    val cycles: Long?,
    val productionDate: LocalDate?,
    val firstUseDate: LocalDate?,
)

internal class BatteryInfoReader(private val source: Source) {
    interface Source {
        fun official(key: String): String?
        fun miCharge(method: String): String?
        fun sysfs(path: String): String?
        fun property(id: Int): Long?
        fun broadcastCycles(): Int?
    }

    fun read(): BatteryInfo {
        val design = capacity("design", "charge_full_design")
        val full = capacity("full", "charge_full")
        val ratio = if (design != null && full != null) {
            (full.toDouble() / design * 100).coerceAtMost(100.0).roundToInt().takeIf { it > 0 }
        } else null
        val health = percent(source.miCharge("getBatterySoh"))
            ?: source.property(STATE_OF_HEALTH)?.toString()?.let(::percent)
            ?: sysfsNumber("soh") { it in 1..100 }?.toInt()
            ?: ratio
        // 属性 10 是健康度，循环次数只从明确的循环计数接口读取。
        val cycles = number(source.miCharge("getBatteryCycleCount")) { it >= 0 }
            ?: source.broadcastCycles()?.toLong()?.takeIf { it >= 0 }
            ?: sysfsNumber("cycle_count", "battery_cycle", "cycles") { it >= 0 }
        return BatteryInfo(
            design, full, health, ratio, cycles,
            date("production", "manufacturing_date", 7),
            date("firstUse", "first_usage_date", 8),
        )
    }

    private fun capacity(key: String, node: String): Long? =
        number(source.official(key)) { it > 0 }
            ?: sysfsNumber(node) { it > 0 }

    private fun date(key: String, node: String, property: Int): LocalDate? {
        parseDate(source.official(key))?.let { return it }
        source.property(property)?.takeIf { it > 0 }?.let { seconds ->
            runCatching {
                Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
            }.getOrNull()?.let { return it }
        }
        for (directory in SYSFS_DIRECTORIES) {
            parseDate(source.sysfs("$directory/$node"))?.let { return it }
        }
        return null
    }

    private fun sysfsNumber(vararg nodes: String, valid: (Long) -> Boolean): Long? {
        for (node in nodes) {
            for (directory in SYSFS_DIRECTORIES) {
                number(source.sysfs("$directory/$node"), valid)?.let { return it }
            }
        }
        return null
    }

    companion object {
        const val STATE_OF_HEALTH = 10
        val SYSFS_DIRECTORIES = listOf(
            "/sys/class/power_supply/battery",
            "/sys/class/power_supply/bms",
            "/sys/class/power_supply/mtk-gauge",
        )

        private fun number(raw: String?, valid: (Long) -> Boolean): Long? =
            raw?.trim()?.toLongOrNull()?.takeIf { it != Long.MIN_VALUE && valid(it) }

        private fun percent(raw: String?): Int? = number(raw) { it in 1..100 }?.toInt()

        private fun parseDate(raw: String?): LocalDate? = runCatching {
            val value = raw?.trim() ?: return null
            if (value.length != 8 || value == "00000000" || value == "99999999") return null
            LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE)
        }.getOrNull()
    }
}
