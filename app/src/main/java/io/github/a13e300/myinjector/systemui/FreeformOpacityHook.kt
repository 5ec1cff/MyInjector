package io.github.a13e300.myinjector.systemui

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.IBinder
import android.view.Gravity
import android.view.SurfaceControl
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import io.github.a13e300.myinjector.arch.*
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.bridge.Xposed
import io.github.a13e300.myinjector.logD
import io.github.a13e300.myinjector.logE
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** 保留系统动画，只对当前任务的内容图层叠加不透明度。 */
internal class FreeformOpacityHook(private val enabled: () -> Boolean) : IHook() {
    private class Window(
        val taskId: Int,
        val token: Any,
        @Volatile var info: Any,
        @Volatile var surface: SurfaceControl,
        var layer: Int,
        val opacity: FreeformOpacity = FreeformOpacity(),
    ) {
        @Volatile var alpha = 1f
    }

    private class Finishing(val previous: Finishing?) {
        val windows = linkedSetOf<Window>()
    }

    private val windows = ConcurrentHashMap<Int, Window>()
    private val layers = ConcurrentHashMap<Int, Window>()
    private val menus = ConcurrentHashMap<Any, WeakReference<View>>()
    private val hooks = mutableListOf<Unhook>()
    private val rawAlpha = ThreadLocal<Boolean>()
    private val finishing = ThreadLocal<Finishing>()
    private lateinit var layerId: Method
    private lateinit var surfaceStroke: Method
    @Volatile private var installed = false

    override fun onHook() {
        val base = "com.android.wm.shell.multitasking."
        val decor = base + "miuimultiwinswitch.miuiwindowdecor."
        val dot = findClassOrNull(decor + "decoration.MiuiDecorationDot") ?: return
        val container = findClass(decor + "handlemenu.MiuiCaptionContainerView")
        val repository = findClass(base + "common.taskmanager.MultiTaskingTaskRepository")
        val freeform = findClass(base + "common.taskmanager.MiuiFreeformModeTaskInfo")
        val modes = findClass(base + "miuifreeform.MiuiFreeformModeTaskRepository")
        val intType = Int::class.javaPrimitiveType!!
        val floatType = Float::class.javaPrimitiveType!!
        val boolType = Boolean::class.javaPrimitiveType!!
        layerId = SurfaceControl::class.java.getDeclaredMethod("getLayerId").apply { isAccessible = true }
        surfaceStroke = SurfaceControl.Transaction::class.java.getDeclaredMethod(
            "setSurfaceStroke", SurfaceControl::class.java, FloatArray::class.java, floatType, floatType,
        ).apply { isAccessible = true }
        val addWindow = Xposed.findMethodExact(dot, "addWindow", arrayOf(
            View::class.java, intType, intType, intType, intType, intType, intType, boolType,
        ))
        val transitions = findClass("com.android.wm.shell.transition.Transitions")
        Xposed.findField(transitions, "mKnownTransitions")
        val finish = Xposed.findMethodExact(transitions, "onFinish", arrayOf(
            IBinder::class.java, findClass("android.window.WindowContainerTransaction"),
        ))
        Xposed.findMethodExact(container, "setCaptionButtonBlurOrBg", arrayOf(View::class.java, boolType))
        Xposed.findMethodExact(repository, "getMiuiFreeformTaskInfo", arrayOf(intType))
        listOf("mRunningTaskInfo", "mMultiTaskingTaskRepository").forEach { Xposed.findField(dot, it) }
        Xposed.findField(freeform, "mMode")

        try {
            hooks += addWindow.hook(
                before = { param ->
                    if (enabled()) safely {
                        val task = param.thisObject.getObj("mRunningTaskInfo")!!
                        if (task.call("getWindowingMode") != 5) return@safely
                        val id = task.getObjAs<Int>("taskId")
                        val repo = param.thisObject.getObj("mMultiTaskingTaskRepository")!!
                        val info = repo.call("getMiuiFreeformTaskInfo", id) ?: return@safely
                        val menu = param.args[0] as LinearLayout
                        val height = param.args[4] as Int
                        val window = window(id, info)
                        val wrapper = slider(menu, param.args[3] as Int, height, window)
                        param.args[0] = wrapper
                        param.args[4] = height + dp(menu, 56)
                        menus[param.thisObject] = WeakReference(wrapper)
                    }
                },
                after = { param ->
                    if (menus[param.thisObject]?.get() !== param.args[0]) return@hook
                    safely {
                        val surface = param.result?.call("getWindowSurface") as? SurfaceControl ?: return@safely
                        // 两张卡片各自裁圆角，父图层保留中间的透明间隔。
                        SurfaceControl.Transaction().use { transaction ->
                            transaction.call("setCornerRadius", surface, 0f)
                            surfaceStroke.invoke(transaction, surface, floatArrayOf(0f, 0f, 0f), 0f, 0f)
                            transaction.apply()
                        }
                    }
                },
            )
            hooks += dot.hookAfter("releaseHandleMenu") { menus.remove(it.thisObject) }
            hooks += SurfaceControl.Transaction::class.java.hookBefore(
                "setAlpha", SurfaceControl::class.java, floatType,
            ) { param ->
                if (!enabled() || layers.isEmpty() || rawAlpha.get() == true) return@hookBefore
                val surface = param.args[0] as SurfaceControl
                if (!surface.isValid) return@hookBefore
                val window = layers[layer(surface)] ?: return@hookBefore
                val alpha = param.args[1] as Float
                window.alpha = alpha
                param.args[1] = window.opacity.apply(alpha)
            }
            hooks += freeform.hookAfter("setMode", intType) { param ->
                safely { modeChanged(param.thisObject, param.args[0] as Int) }
            }
            // 进入贴边时的通知早于 setMode，先恢复父图层，保留图标自己的透明度。
            hooks += modes.hookBefore("onTaskModeChanged", freeform, intType, intType, boolType) { param ->
                safely { modeChanged(param.args[0]!!, param.args[2] as Int) }
            }
            hooks += finish.hook(
                before = { param ->
                    val scope = Finishing(finishing.get())
                    finishing.set(scope)
                    if (enabled() && windows.isNotEmpty()) safely {
                        val known = param.thisObject.getObjAs<Map<*, *>>("mKnownTransitions")
                        known[param.args[0]]?.let { collectFinishingWindows(it, scope) }
                    }
                },
                after = {
                    val scope = finishing.get() ?: return@hook
                    try {
                        if (enabled()) scope.windows.forEach { window ->
                            if (windows[window.taskId] === window) safely {
                                // 结束事务可能含有贴边时预先写入的 alpha=1，收尾后再恢复。
                                window.opacity.mode = window.info.getObjAs("mMode")
                                apply(window)
                            }
                        }
                    } finally {
                        if (scope.previous == null) finishing.remove() else finishing.set(scope.previous)
                    }
                },
            )
            hooks += repository.hookAllAfter("onTaskInfoChanged") { param ->
                safely {
                    val task = param.args[0]!!
                    val id = task.getObjAs<Int>("taskId")
                    val window = windows[id] ?: return@safely
                    if (!window.opacity.onWindowingMode(task.call("getWindowingMode") as Int)) {
                        forget(id)
                    } else {
                        param.thisObject.call("getMiuiFreeformTaskInfo", id)?.let { window(id, it) }
                    }
                }
            }
            hooks += repository.hookAllBefore("onTaskVanished") { param ->
                safely { forget(param.args[0].getObjAs("taskId")) }
            }
            val transition = findClass(base + "miuimultiwinswitch.MulWinSwitchTransition")
            for (name in listOf("startFreeformToFull", "startFreeformToSplit")) {
                hooks += transition.hookAllBefore(name) { param ->
                    safely { forget(param.args[0]!!.call("getTaskId") as Int) }
                }
            }
            // 这些调用点可能把简单 setter 内联。
            val pin = findClass(base + "miuifreeform.MiuiFreeformModePinHandler")
            pin.deoptimize("preparePinAnimationParam")
            pin.deoptimize("prepareUnPinAnimationParam")
            findClass(base + "common.animation.MultiTaskingFolmeAnimExecutor\$1").deoptimize("onUpdate")
            findClass(base + "common.linkage.MultiTaskingLinkageAnimation").deoptimize("applyCurrentFolmeStateToTransaction")
            installed = true
            logD("freeform opacity hooks ready")
        } catch (error: Throwable) {
            hooks.forEach { it.unhook() }
            hooks.clear()
            throw error
        }
    }

    private fun layer(surface: SurfaceControl) = layerId.invoke(surface) as Int

    private fun window(id: Int, info: Any): Window {
        val task = info.call("getTaskInfo")!!
        val token = task.getObj("token")!!
        var window = windows[id]
        if (window != null && window.token != token) {
            forget(id)
            window = null
        }
        val surface = info.call("getLeash") as SurfaceControl
        val layer = layer(surface)
        check(surface.isValid && layer >= 0)
        if (window == null) {
            window = Window(id, token, info, surface, layer)
            window.alpha = info.call("getFolmeControl")!!.call("getFolmeAlpha") as Float
            windows[id] = window
        } else {
            if (window.layer != layer) {
                layers.remove(window.layer, window)
                apply(window, restore = true)
            }
            window.surface = surface
            window.info = info
            window.layer = layer
        }
        window.opacity.mode = info.getObjAs("mMode")
        layers[layer] = window
        apply(window)
        return window
    }

    private fun collectFinishingWindows(transition: Any, scope: Finishing) {
        val info = transition.getObj("mInfo")
        val changes = info?.call("getChanges") as? List<*> ?: emptyList<Any>()
        for (change in changes) {
            val task = change.call("getTaskInfo") ?: continue
            if (task.call("getWindowingMode") != 5) continue
            val window = windows[task.getObjAs<Int>("taskId")] ?: continue
            if (window.token == task.getObj("token")) scope.windows += window
        }
        // 合并进来的还原过渡也会把结束事务一并提交。
        (transition.getObj("mMerged") as? List<*>)?.forEach { merged ->
            if (merged != null) collectFinishingWindows(merged, scope)
        }
    }

    private fun modeChanged(info: Any, mode: Int) {
        val id = info.call("getTaskId") as Int
        val window = windows[id] ?: return
        if (window.token != info.call("getTaskInfo").getObj("token")) return
        if (mode < 0) {
            forget(id)
        } else {
            window.opacity.mode = mode
            apply(window)
        }
    }

    private fun apply(window: Window, restore: Boolean = false) {
        val surface = window.surface
        if (!surface.isValid) return
        rawAlpha.set(true)
        try {
            SurfaceControl.Transaction().use { transaction ->
                transaction.setAlpha(surface, if (restore || !enabled()) window.alpha else window.opacity.apply(window.alpha))
                transaction.apply()
            }
        } finally {
            rawAlpha.remove()
        }
    }

    private fun forget(id: Int) {
        val window = windows.remove(id) ?: return
        layers.remove(window.layer, window)
        window.opacity.onWindowingMode(0)
        apply(window, restore = true)
    }

    @SuppressLint("SetTextI18n")
    private fun slider(menu: LinearLayout, width: Int, height: Int, window: Window): LinearLayout {
        val context = menu.context
        val resources = context.resources
        val blueId = resources.getIdentifier("caption_selected_color", "color", "com.android.wm.shell")
        val blue = resources.getColor(blueId, context.theme) or Color.BLACK
        val night = resources.configuration.isNightModeActive
        val wrapper = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val card = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(menu, 12), 0, dp(menu, 12), 0)
        }
        menu.call("setCaptionButtonBlurOrBg", card, false)
        val label = TextView(context).apply {
            text = "${window.opacity.percent}%"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(if (night) Color.WHITE else Color.BLACK)
        }
        val bar = SeekBar(context).apply {
            min = 10
            max = 100
            progress = window.opacity.percent
            splitTrack = false
            progressTintList = ColorStateList.valueOf(blue)
            progressBackgroundTintList = ColorStateList.valueOf((blue and 0x00ffffff) or 0x33000000)
            thumbTintList = ColorStateList.valueOf(blue)
            contentDescription = "小窗不透明度"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser || !enabled() || windows[window.taskId] !== window) return
                    window.opacity.percent = progress
                    label.text = "${window.opacity.percent}%"
                    safely { apply(window) }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            })
        }
        card.addView(bar, LinearLayout.LayoutParams(0, dp(menu, 48), 1f))
        card.addView(label, LinearLayout.LayoutParams(dp(menu, 42), dp(menu, 48)))
        wrapper.addView(menu, LinearLayout.LayoutParams(width, height))
        wrapper.addView(card, LinearLayout.LayoutParams(minOf(width, dp(menu, 240)), dp(menu, 48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(menu, 8)
        })
        return wrapper
    }

    private fun dp(view: View, value: Int) = (view.resources.displayMetrics.density * value).roundToInt()

    fun onConfigChanged() {
        if (!installed || enabled()) return
        reset()
    }

    private fun reset() {
        menus.forEach { (dot, reference) ->
            reference.get()?.post { safely { dot.call("closeHandleMenu", false) } }
        }
        windows.keys.toList().forEach { id -> safely { forget(id) } }
    }

    override fun onUnhook(): Boolean {
        if (!installed) return true
        reset()
        hooks.forEach { it.unhook() }
        hooks.clear()
        installed = false
        return true
    }

    private inline fun safely(action: () -> Unit) {
        runCatching(action).onFailure { logE("freeform opacity", it) }
    }
}
