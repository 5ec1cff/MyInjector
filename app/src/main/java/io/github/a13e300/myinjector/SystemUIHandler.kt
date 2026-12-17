package io.github.a13e300.myinjector

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import io.github.a13e300.myinjector.arch.IHook
import io.github.a13e300.myinjector.arch.findClassOf
import io.github.a13e300.myinjector.arch.getObjAs
import io.github.a13e300.myinjector.arch.getObjAsN
import io.github.a13e300.myinjector.arch.hookAllAfter
import io.github.a13e300.myinjector.arch.hookAllBefore
import io.github.a13e300.myinjector.arch.hookAllNopIf
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.arch.setObj
import io.github.a13e300.myinjector.bridge.Unhook
import java.lang.reflect.Modifier

class SystemUIHandler : IHook() {
    @Volatile private var config = SystemUIConfig.getDefaultInstance()
    private val remoteConfig = io.github.a13e300.myinjector.config.RemoteConfig(
        "systemui", io.github.a13e300.myinjector.config.HookConfigs::systemUI, {
            config = it
            freeformOpacity.onConfigChanged()
            notificationDetails.onConfigChanged()
        },
    )
    private val pluginInitializeLock = Any()
    private var pluginHooked = false
    private val pluginInitializeHooks = mutableSetOf<Unhook>()
    private val shadeLoop = io.github.a13e300.myinjector.systemui.ShadeLoopHook {
        config.loopNotificationControlCenter
    }
    private val shadeTopPull = io.github.a13e300.myinjector.systemui.ShadeTopPullHook {
        config.topPullSwitchNotificationControlCenter
    }
    private val freeformOpacity = io.github.a13e300.myinjector.systemui.FreeformOpacityHook {
        config.freeformOpacity
    }

    private val notificationDetails = io.github.a13e300.myinjector.systemui.NotificationDetailHook {
        config.showNotificationDetail
    }
    private val notificationMiniWindow = io.github.a13e300.myinjector.systemui.NotificationMiniWindowHook {
        config.allowAllNotificationMiniWindow
    }

    private fun doHookDndToast(cl: ClassLoader) {
        synchronized(pluginInitializeLock) {
            runCatching {
                // hook to not show status bar notification when silence mode changed
                // to debug: cmd notification set_dnd on/off
                cl.findClassOf(
                    "com.android.systemui.miui.volume.VolumePanelViewController\$SilenceModeObserver",
                    "com.android.systemui.miui.volume.MiuiVolumeDialogImpl\$SilenceModeObserver"
                ).hookAllNopIf("showToastOrStatusBar") {
                    config.noDndNotification
                }
            }.onFailure {
                logE("hook showToast", it)
            }
            pluginHooked = true
            logD("hooked dnd toast")
            runCatching {
                pluginInitializeHooks.forEach {
                    it.unhook()
                }
            }.onFailure {
                logE("unhook plugin initialize hooks", it)
            }
            pluginInitializeHooks.clear()
        }
    }

    private fun hookPlugin() = runCatching {
        val pluginInstanceClass =
            findClassOrNull("com.android.systemui.shared.plugins.PluginInstance")
                ?: return@runCatching
        pluginInitializeHooks.addAll(pluginInstanceClass.hookAllAfter("loadPlugin") { param ->
            val ctx = param.thisObject.getObjAs<Context>("mPluginContext")
            val name = param.thisObject.getObjAs<ComponentName>("mComponentName")
            logD("hookPlugin: ctx=$ctx name=$name ctx.pkg=${ctx.packageName} ctx.cl=${ctx.classLoader}")
            if (name.packageName == "miui.systemui.plugin") {
                doHookDndToast(ctx.classLoader)
            }
        })
        var field =
            pluginInstanceClass.fields.firstOrNull { Modifier.isStatic(it.modifiers) && it.name == "sClassLoaders" }
        if (field == null) {
            val injector = findClass("com.miui.systemui.plugin.PluginInstanceInjector")
            field =
                injector.fields.first { Modifier.isStatic(it.modifiers) && it.name == "sClassLoaders" }
        }
        field.isAccessible = true
        val classLoaders = field.get(null) as Map<String, ClassLoader>
        classLoaders.get("miui.systemui.plugin")?.let {
            doHookDndToast(it)
        }
    }.onFailure { logE("hookCreatePkgContext: ", it) }

    @SuppressLint("SetTextI18n")
    override fun onHook() {
        if (loadPackageParam.packageName != "com.android.systemui") return
        remoteConfig.start()
        subHook(shadeLoop)
        subHook(shadeTopPull)
        subHook(freeformOpacity)
        hookPlugin()
        subHook(notificationDetails)
        subHook(notificationMiniWindow)
        hookExpandNotification()
        hookSplashScreen()
    }

    override fun onUnhook(): Boolean {
        if (!shadeLoop.close()) return false
        if (!shadeTopPull.close()) return false
        freeformOpacity.onUnhook()
        remoteConfig.close()
        notificationDetails.onUnhook()
        notificationMiniWindow.onUnhook()
        return true
    }

    private fun hookExpandNotification() = runCatching {
        val clz =
            findClass("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow")
        val rootViewClz = findClass("com.android.systemui.shade.NotificationShadeWindowView")
        // 新版 R8 将 isExpanded 改名为 isExpanded$1，先确认实际入口再安装。
        val expanded = clz.declaredMethods.filter { method ->
            (method.name == "isExpanded" || method.name.startsWith("isExpanded\$")) &&
                method.returnType == Boolean::class.javaPrimitiveType &&
                method.parameterCount <= 1 &&
                method.parameterTypes.all { it == Boolean::class.javaPrimitiveType }
        }
        check(expanded.isNotEmpty()) { "notification expansion method missing" }
        val expandable = clz.declaredMethods.single { method ->
            (method.name == "isExpandable" || method.name.startsWith("isExpandable\$")) &&
                method.returnType == Boolean::class.javaPrimitiveType && method.parameterCount == 0
        }.apply { isAccessible = true }
        expanded.forEach { method ->
            method.hookBefore { param ->
                if (config.alwaysExpandNotification && rootViewClz.isInstance((param.thisObject as View).rootView)) {
                    param.result = expandable.invoke(param.thisObject)
                }
            }
        }
        logD("notification expansion hooks installed: ${expanded.joinToString { it.name }}")
    }.onFailure {
        logE("hookExpandNotification", it)
    }

    companion object {
        private val sBlackDrawable = ColorDrawable(Color.BLACK)

        private fun fixDrawable(d: Drawable): Drawable {
            if (d is ColorDrawable) {
                if (d.color == Color.WHITE) {
                    logD("replace white color drawable with black")
                    return sBlackDrawable
                }
            } else if (d is LayerDrawable) {
                val dup = d.mutate() as LayerDrawable
                val len = dup.numberOfLayers
                for (i in 0 until len) {
                    val old = dup.getDrawable(i)
                    val newDrawable = fixDrawable(old)
                    if (newDrawable !== old) {
                        logD("replace layer $i")
                    }
                    dup.setDrawable(i, newDrawable)
                }
                return dup
            }

            logD("nothing to fix")
            return d
        }
    }

    private fun hookSplashScreen() = runCatching {
        findClass("android.window.SplashScreenView\$Builder").hookAllBefore("build") { param ->
            if (!config.fixWhiteSplash) return@hookAllBefore
            val context = param.thisObject.getObjAs<Context>("mContext")
            val uiModeNight =
                context.resources.configuration.uiMode.and(Configuration.UI_MODE_NIGHT_MASK)
            logD("uiModeNight: $uiModeNight")
            if (uiModeNight == Configuration.UI_MODE_NIGHT_YES) {
                // This is intended to fix bilibili's white splash screen
                // TODO: fix more

                // https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/window/SplashScreenView.java;l=248;drc=b46cbdac287350ce7d4f5bd1b5f656922c1a2186
                // https://cs.android.com/android/platform/superproject/+/android-latest-release:frameworks/base/libs/WindowManager/Shell/src/com/android/wm/shell/startingsurface/SplashscreenContentDrawer.java;l=506-524;drc=80c4470f99351053b43bdfd778d087a691b508bb
                val overlayDrawable =
                    param.thisObject.getObjAsN<Drawable>("mOverlayDrawable") ?: return@hookAllBefore
                param.thisObject.setObj("mOverlayDrawable", fixDrawable(overlayDrawable))
            }
        }
    }.onFailure {
        logE("hookSplashScreen", it)
    }

}
