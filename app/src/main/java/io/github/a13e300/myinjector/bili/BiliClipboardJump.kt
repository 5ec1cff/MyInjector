package io.github.a13e300.myinjector.bili

import android.content.Context
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.arch.toObfsInfo
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.logD
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal fun locateBiliClipboardJump(bridge: DexKitBridge): Map<String, ObfsInfo> {
    val show = bridge.findMethod { matcher {
        usingEqStrings("PAGE_POP_MODE jump failed, message=")
        paramTypes(); returnType("void")
    } }.single()
    val context = show.usingFields.filter {
        it.usingType == FieldUsingType.Read && it.field.className == show.className &&
            it.field.typeName == "android.app.Application"
    }.map { it.field }.distinctBy { it.descriptor }.single()
    val finish = show.invokes.distinctBy { it.descriptor }.single {
        it.className == "com.bilibili.app.dialogmanager.MainDialogManager" &&
            it.methodName == "showNextDialog" &&
            it.paramTypeNames == listOf("java.lang.String", "boolean", "android.content.Context")
    }
    val setting = bridge.findMethod { matcher {
        name("getClipAutoJump"); paramTypes("boolean"); returnType("boolean")
    } }.single { it.className.startsWith("com.bilibili.app.preferences.settings2.") }
    val factory = bridge.findMethod { matcher {
        paramTypes("android.content.Context"); returnType(setting.className)
    } }.single { Modifier.isStatic(it.modifiers) }
    return mapOf("show" to show.toObfsInfo(), "context" to context.toObfsInfo(),
        "finish" to finish.toObfsInfo(), "setting" to setting.toObfsInfo(), "factory" to factory.toObfsInfo())
}

/** 新规则的自动打开分支也必须遵守宿主的剪贴板自动跳转开关。 */
internal class BiliClipboardJump(
    private val loader: ClassLoader,
    private val enabled: () -> Boolean,
    private val onError: (String, Throwable) -> Unit,
) {
    fun install(creator: ObfsTableCreator, hooks: MutableList<Unhook>) {
        runCatching {
            val found by lazy { locateBiliClipboardJump(creator.bridge) }
            fun info(key: String) = creator.create("clipboardJump.$key") { found.getValue(key) }
            fun method(key: String) = DexMethod(info(key).descriptor).getMethodInstance(loader)
            val show = method("show")
            val context = DexField(info("context").descriptor).getFieldInstance(loader).apply { isAccessible = true }
            val finish = method("finish")
            val setting = method("setting")
            val factory = method("factory")
            hooks += show.hookBefore { param ->
                if (!enabled()) return@hookBefore
                runCatching {
                    val app = context.get(param.thisObject) as Context
                    val preferences = factory.invoke(null, app)
                    if (setting.invoke(preferences, true) == true) return@runCatching
                    param.result = null
                    // 沿用宿主拒绝显示时的收尾流程，避免当前条目堵住后续弹窗。
                    finish.invoke(null, "clipboard", false, app)
                    logD("bili clipboard auto jump blocked by app setting")
                }.onFailure { onError("检查剪贴板自动跳转设置", it) }
            }
            logD("bili clipboard jump setting guard installed: $show")
        }.onFailure { onError("安装剪贴板自动跳转修复", it) }
    }
}
