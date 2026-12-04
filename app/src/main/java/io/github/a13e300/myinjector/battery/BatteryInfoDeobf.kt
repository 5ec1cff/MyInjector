/*
 * Adapted from HyperCeiler MoreBatteryInfoNew.kt.
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.a13e300.myinjector.battery

import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.toObfsInfo
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Modifier

internal val batteryInfoStrings = mapOf(
    "full" to "getBatteryChargeFull",
    "design" to "charge_full_design",
    "production" to "manufacturing_date",
    "firstUse" to "first_usage_date",
)

/** 不要求所有接口同时存在，缺失的项目仍可读取 sysfs。 */
internal fun locateBatteryInfoMethod(bridge: DexKitBridge, key: String): ObfsInfo =
    bridge.findMethod {
        matcher {
            usingStrings(batteryInfoStrings.getValue(key))
            paramCount = 0
            modifiers = Modifier.PUBLIC or Modifier.STATIC
        }
    }.singleOrNull()?.toObfsInfo() ?: ObfsInfo("", "")
