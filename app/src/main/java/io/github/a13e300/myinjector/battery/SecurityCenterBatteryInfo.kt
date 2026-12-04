/*
 * Adapted from HyperCeiler MoreBatteryInfoNew.kt and BatteryHealth.kt.
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.a13e300.myinjector.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import io.github.a13e300.myinjector.arch.IHook
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.newInst
import io.github.a13e300.myinjector.logE
import java.io.File
import java.lang.reflect.Method
import java.text.NumberFormat
import org.luckypray.dexkit.wrap.DexMethod

/** 在充电保护页加入独立分组，保留系统原有条目和充电策略。 */
class SecurityCenterBatteryInfo : IHook() {
    private val officialMethods: Map<String, Method> by lazy {
        ObfsTableCreator("security_battery_info", 1, appInfo = loadPackageParam.appInfo).use { creator ->
            batteryInfoStrings.keys.mapNotNull { key ->
                runCatching {
                    val info = creator.create(key) { locateBatteryInfoMethod(it, key) }
                    if (info.descriptor.isEmpty()) null else {
                        key to DexMethod(info.descriptor).getMethodInstance(classLoader)
                            .apply { isAccessible = true }
                    }
                }.onFailure { logE("find battery interface $key failed", it) }.getOrNull()
            }.toMap().also { creator.persist() }
        }
    }

    private val miCharge: Any? by lazy {
        runCatching {
            findClassOrNull("miui.util.IMiCharge")?.getMethod("getInstance")?.invoke(null)
        }.getOrNull()
    }

    override fun onHook() {
        if (loadPackageParam.processName != loadPackageParam.packageName) return
        val fragment = findClassOrNull("com.miui.powercenter.nightcharge.ChargeProtectFragment")
            ?: return
        fragment.hookAfter("onCreatePreferences", Bundle::class.java, String::class.java) { param ->
            runCatching { bind(param.thisObject) }
                .onFailure { logE("add battery details failed", it) }
        }
        // 生命周期方法可能由父类实现，限定实例类型后再处理。
        val base = findClass("androidx.fragment.app.Fragment")
        base.hookAfter("onResume") { param ->
            if (!fragment.isInstance(param.thisObject)) return@hookAfter
            val state by extraField<State?>(param.thisObject, STATE_KEY, null)
            runCatching {
                // 返回栈可只重建视图，不会再次调用 onCreatePreferences。
                if (state == null) bind(param.thisObject)
                state?.start()
            }
                .onFailure { logE("start battery details failed", it) }
        }
        base.hookAfter("onPause") { param ->
            if (!fragment.isInstance(param.thisObject)) return@hookAfter
            val state by extraField<State?>(param.thisObject, STATE_KEY, null)
            state?.stop()
        }
        base.hookAfter("onDestroyView") { param ->
            if (!fragment.isInstance(param.thisObject)) return@hookAfter
            var state by extraField<State?>(param.thisObject, STATE_KEY, null)
            state?.stop()
            state = null
        }
    }

    private fun bind(fragment: Any) {
        var state by extraField<State?>(fragment, STATE_KEY, null)
        state?.stop()
        state = null
        val context = fragment.call("getContext") as? Context ?: return
        val screen = fragment.call("getPreferenceScreen") ?: return
        val category = screen.call("findPreference", CATEGORY_KEY)
            ?: findClass("miuix.preference.PreferenceCategory").newInst(context, null).also {
                it.call("setKey", CATEGORY_KEY)
                it.call("setTitle", "电池详细信息")
                it.call("setOrder", Int.MAX_VALUE - 1)
                screen.call("addPreference", it)
            }
        val textClass = findClass("miuix.preference.TextPreference")
        val rows = ROWS.associate { (key, title) ->
            key to (screen.call("findPreference", "${CATEGORY_KEY}_$key")
                ?: textClass.newInst(context).also {
                    it.call("setKey", "${CATEGORY_KEY}_$key")
                    it.call("setTitle", title)
                    it.call("setSelectable", false)
                    category.call("addPreference", it)
                })
        }
        state = State(context, rows).also { it.refresh() }
    }

    private inner class State(val context: Context, val rows: Map<String, Any>) {
        private val manager = context.getSystemService(BatteryManager::class.java)
        private var intent: Intent? = null
        private var registered = false
        private val source = object : BatteryInfoReader.Source {
            override fun official(key: String): String? = runCatching {
                officialMethods[key]?.invoke(null)?.toString()
            }.getOrNull()

            override fun miCharge(method: String): String? = runCatching {
                miCharge?.call(method)?.toString()
            }.getOrNull()

            override fun sysfs(path: String): String? = readFile(path)

            override fun property(id: Int): Long? = batteryProperty(id)

            override fun broadcastCycles(): Int? =
                intExtra("android.os.extra.CYCLE_COUNT")?.takeIf { it >= 0 }
                    ?: intExtra("cycle_count")?.takeIf { it >= 0 }
        }
        private val reader = BatteryInfoReader(source)
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
                this@State.intent = intent
                update()
            }
        }

        fun start() {
            if (registered) return
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            intent = if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
            registered = true
            update()
        }

        fun stop() {
            if (!registered) return
            runCatching { context.unregisterReceiver(receiver) }
                .onFailure { logE("stop battery details failed", it) }
            registered = false
        }

        fun refresh() {
            intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            update()
        }

        private fun update() = runCatching {
            val info = reader.read()
            text("health", info.health?.let { "$it%" })
            text("design", info.designCapacity?.let { "${it / 1000} mAh" })
            text("full", info.fullCapacity?.let { "${it / 1000} mAh" })
            text("max", info.maxCapacity?.let { "$it%" })
            text("cycles", info.cycles?.toString())
            text("production", info.productionDate?.toString())
            text("firstUse", info.firstUseDate?.toString())

            val voltage = intExtra(BatteryManager.EXTRA_VOLTAGE)?.toLong()?.takeIf { it > 0 }
                ?: node("voltage_now")?.takeIf { it > 0 }?.div(1000)
            text("voltage", voltage?.let { "$it mV" })
            // BatteryManager 和 current_now 均使用 µA，低电流也需要换算。
            val current = batteryProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                ?: node("current_now")
            text("current", current?.let { decimal(it / 1000.0, "mA") })
            val temperature = intExtra(BatteryManager.EXTRA_TEMPERATURE)?.toLong() ?: node("temp")
            text("temperature", temperature?.let { decimal(it / 10.0, "℃") })
            text("technology", intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
                ?.takeIf { it.isNotBlank() } ?: nodeText("technology"))
            text("status", when (intExtra(BatteryManager.EXTRA_STATUS)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
                BatteryManager.BATTERY_STATUS_FULL -> "已充满"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
                else -> null
            })
            text("condition", when (intExtra(BatteryManager.EXTRA_HEALTH)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "正常"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
                BatteryManager.BATTERY_HEALTH_DEAD -> "损坏"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "故障"
                BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
                else -> null
            })
            val remaining = if (Build.VERSION.SDK_INT >= 28) {
                runCatching { manager?.computeChargeTimeRemaining() }.getOrNull()
                    ?.takeIf { it >= 0 }
            } else null
            text("remaining", remaining?.let { "${it / 60000} 分钟" })
        }.onFailure { logE("update battery details failed", it) }

        private fun text(key: String, value: String?) {
            rows.getValue(key).call("setText", value ?: "未知")
        }

        private fun intExtra(key: String): Int? =
            intent?.takeIf { it.hasExtra(key) }?.getIntExtra(key, -1)

        private fun batteryProperty(id: Int): Long? = runCatching {
            manager?.getLongProperty(id)?.takeUnless { it == Long.MIN_VALUE || it == Int.MIN_VALUE.toLong() }
        }.getOrNull()

        private fun nodeText(node: String): String? = BatteryInfoReader.SYSFS_DIRECTORIES
            .firstNotNullOfOrNull { readFile("$it/$node")?.trim()?.takeIf(String::isNotEmpty) }

        private fun node(node: String): Long? = BatteryInfoReader.SYSFS_DIRECTORIES
            .firstNotNullOfOrNull { readFile("$it/$node")?.trim()?.toLongOrNull() }
    }

    companion object {
        private const val STATE_KEY = "myinjector_battery_info_state"
        private const val CATEGORY_KEY = "myinjector_battery_info"
        private val ROWS = listOf(
            "health" to "电池健康度",
            "design" to "设计容量",
            "full" to "实际满充容量",
            "max" to "最大容量比例",
            "cycles" to "循环次数",
            "production" to "生产日期",
            "firstUse" to "首次使用日期",
            "temperature" to "电池温度",
            "voltage" to "电池电压",
            "current" to "实时电流",
            "technology" to "电池技术",
            "status" to "充电状态",
            "condition" to "电池状态",
            "remaining" to "预计充满时间",
        )

        private fun readFile(path: String): String? = runCatching {
            File(path).bufferedReader().use { it.readLine() }
        }.getOrNull()

        private fun decimal(value: Double, unit: String): String =
            NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value) + " $unit"
    }
}
