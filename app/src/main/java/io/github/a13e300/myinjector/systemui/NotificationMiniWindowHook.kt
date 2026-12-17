package io.github.a13e300.myinjector.systemui

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import io.github.a13e300.myinjector.arch.*
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.bridge.Xposed
import io.github.a13e300.myinjector.logD
import io.github.a13e300.myinjector.logE

/** 放开应用相关的准入限制，横条显示场景、手势和小窗启动仍使用系统实现。 */
internal class NotificationMiniWindowHook(private val enabled: () -> Boolean) : IHook() {
    private var hook: Unhook? = null

    override fun onHook() {
        val manager = findClass("com.android.systemui.statusbar.notification.policy.AppMiniWindowManagerImpl")
        val configs = findClass("com.miui.utils.configs.MiuiConfigs")
        val multiWindow = findClass("android.util.MiuiMultiWindowUtils")
        val windowConfiguration = findClass("android.app.WindowConfiguration")
        listOf("context", "mHasMiniWindowFeature", "isDeskModeOn", "miuiTopActivityObserver").forEach {
            Xposed.findField(manager, it)
        }
        val canSlide = Xposed.findMethodExact(manager, "canNotificationSlide", arrayOf(
            String::class.java, PendingIntent::class.java,
        ))
        hook = canSlide.hookBefore { param ->
            if (!enabled()) return@hookBefore
            val targetPackage = param.args[0] as? String
            val intent = param.args[1] as? PendingIntent
            if (targetPackage.isNullOrEmpty() || intent == null || !intent.isActivity) {
                param.result = false
                return@hookBefore
            }
            runCatching {
                val instance = param.thisObject
                val context = instance.getObjAs<Context>("context")
                // Keep device and window mode limits. Package and existing-window checks are omitted.
                if (instance.getObj("mHasMiniWindowFeature") != true ||
                    instance.getObj("isDeskModeOn") == true ||
                    configs.callS("isTinyScreen", context, true) == true) return@runCatching false
                if (multiWindow.callS("multiFreeFormSupported", context) != true) {
                    val mode = context.resources.configuration.getObj("windowConfiguration")
                        .call("getWindowingMode")
                    if (windowConfiguration.callS("inMultiWindowMode", mode) == true) return@runCatching false
                }
                if (ActivityManager::class.java.callS("isInSplitScreenWindowingMode") == true) {
                    val splitPackages = instance.getObj("miuiTopActivityObserver")
                        .getObj("mTopSplitPkgs") as? Collection<*>
                    if (splitPackages?.contains(targetPackage) == true) return@runCatching false
                }
                true
            }.onSuccess { param.result = it }
                .onFailure { logE("notification mini window eligibility", it) }
        }
        logD("notification mini window hooks ready")
    }

    override fun onUnhook(): Boolean {
        hook?.unhook()
        hook = null
        return true
    }
}
