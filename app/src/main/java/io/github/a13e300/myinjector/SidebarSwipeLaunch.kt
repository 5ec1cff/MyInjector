package io.github.a13e300.myinjector

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import io.github.a13e300.myinjector.arch.*
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.config.HookConfigs
import io.github.a13e300.myinjector.config.RemoteConfig
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** 桌面保留物理触摸流，工具箱只接收本模块的手势命令。 */
class SidebarSwipeLaunch : IHook() {
    private companion object {
        const val TRANSACTION = 0x4d4901
        const val REPLY = 0x4d495347
        const val DESCRIPTOR = "com.miui.sidebar.ISidebarOverlay"
        const val PING = 0
        const val SHOW = 1
        const val MOVE = 2
        const val HIDE = 3
        const val UP = 4
        const val CANCEL = 5
    }

    private data class Frame(
        val pid: Int, val generation: Long, val action: Int,
        val x: Float, val y: Float, val right: Boolean,
    )
    private data class Target(val icon: View, val row: View, val holder: Any, val position: Int)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var enabled = false
    @Volatile private var peerUid = -1
    @Volatile private var peerPid = -1
    private var hook: Unhook? = null
    private val config = RemoteConfig("miuihome", HookConfigs::miuiHome) {
        enabled = it.sidebarSwipeLaunch
        if (!enabled) main.post { finish(hide = true) }
    }
    private var manager: Any? = null
    private var sessionPid = -1
    private var generation = 0L
    private var active = false
    private var shown = false
    private var right = false
    private var x = 0f
    private var y = 0f
    private var lastPacket = 0L
    private var lastTick = 0L
    private var scrollRemainder = 0f
    private var root: ViewGroup? = null
    private var list: ViewGroup? = null
    private var menu: ViewGroup? = null
    private var selected: View? = null
    private var hovered: Target? = null
    private var hoverStart = 0L
    private var hoverX = 0f
    private var hoverY = 0f
    private var menuAttempted = false
    private var iconId = 0
    private var callbackClass: Class<*>? = null
    private lateinit var cleanMenuAnimation: Method
    private var overlayRoot: View? = null
    private val highlight = GradientDrawable().apply {
        setColor(0x443b82f6)
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!active || !shown) return
            runCatching {
                val now = SystemClock.uptimeMillis()
                if (now - lastPacket > 1500) {
                    finish(hide = true)
                    return
                }
                refreshViews()
                val elapsed = if (lastTick == 0L) 0L else (now - lastTick).coerceAtMost(50)
                lastTick = now
                updateSelection(now, elapsed)
            }.onFailure {
                logE("sidebar gesture frame", it)
                finish(hide = true)
            }
            if (active && shown) main.postDelayed(this, 16)
        }
    }

    override fun onHook() {
        val stub = findClassOrNull("com.miui.sidebar.ISidebarOverlay\$Stub") ?: return
        findClassOrNull("com.miui.gamebooster.windowmanager.newbox.p0") ?: return
        callbackClass = findClassOrNull("w7.e\$c") ?: return
        val managerClass = findClass("ub.l0")
        managerClass.getDeclaredMethod("z2", Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE)
        managerClass.getDeclaredMethod("O0", java.lang.Boolean.TYPE)
        managerClass.getDeclaredMethod("P0", Integer.TYPE)
        managerClass.getDeclaredField("e")
        managerClass.getDeclaredField("m")
        val menuClass = findClass("com.miui.dock.drag.DockShortCutMenu")
        menuClass.getDeclaredField("d")
        menuClass.getDeclaredField("e")
        findClass("k9.e").getDeclaredMethod("G", List::class.java)
        cleanMenuAnimation = findClass("miuix.animation.Folme").getDeclaredMethod("clean", View::class.java)
        config.start()
        hook = stub.hookBefore(
            "onTransact", Integer.TYPE, Parcel::class.java, Parcel::class.java, Integer.TYPE,
        ) { param ->
            if (param.args[0] != TRANSACTION ||
                param.thisObject.javaClass.name !=
                "com.miui.gamebooster.service.DockWindowManagerService\$SidebarOverlayBinder") return@hookBefore
            val data = param.args[1] as Parcel
            val reply = param.args[2] as? Parcel
            val context = application() ?: return@hookBefore
            val uid = Binder.getCallingUid()
            val pid = Binder.getCallingPid()
            data.enforceInterface(DESCRIPTOR)
            val protocol = data.readInt()
            val senderPid = data.readInt()
            val action = data.readInt()
            val id = data.readLong()
            val px = data.readFloat()
            val py = data.readFloat()
            val right = data.readInt() != 0
            if (protocol != 2 || senderPid <= 0 || action !in PING..CANCEL || id <= 0 ||
                !px.isFinite() || !py.isFinite()) {
                param.result = false
                return@hookBefore
            }
            if (action == PING) {
                val launcher = context.packageManager.getPackagesForUid(uid)
                    ?.contains("com.miui.home") == true
                val owner = param.thisObject.getObj("a")?.getObj("d")
                val allowed = launcher && senderPid == pid && enabled && managerClass.isInstance(owner) && Settings.Global.getString(
                    context.contentResolver, "SideSlideHold",
                ) == "SecurityCenterGlobalDock"
                if (launcher) {
                    peerUid = uid
                    peerPid = pid
                }
                val metrics = context.resources.displayMetrics
                reply?.writeNoException()
                reply?.writeInt(REPLY)
                reply?.writeInt(if (allowed) 1 else 0)
                reply?.writeFloat(metrics.widthPixels.toFloat())
                reply?.writeFloat(metrics.density)
                param.result = true
            } else {
                param.result = true
                // 单向 Binder 的 getCallingPid() 为 0，PID 由前面的同步握手确认。
                if (!enabled || uid != peerUid || senderPid != peerPid ||
                    (pid != 0 && pid != senderPid)) return@hookBefore
                val owner = param.thisObject.getObj("a")?.getObj("d") ?: return@hookBefore
                val frame = Frame(senderPid, id, action, px, py, right)
                main.post {
                    runCatching { accept(owner, frame) }.onFailure {
                        logE("sidebar gesture command", it)
                        finish(hide = true)
                    }
                }
            }
        }
        logI("sidebar gesture receiver ready")
    }

    private fun accept(owner: Any, frame: Frame) {
        if (!enabled) return
        if (frame.action == SHOW &&
            (!active || generation != frame.generation || sessionPid != frame.pid)) {
            if (active) finish(hide = true)
            manager = owner
            generation = frame.generation
            sessionPid = frame.pid
            active = true
        }
        if (!active || generation != frame.generation || sessionPid != frame.pid) return
        x = frame.x
        y = frame.y
        lastPacket = SystemClock.uptimeMillis()
        when (frame.action) {
            SHOW -> {
                if (shown) return
                right = frame.right
                val context = context() ?: return
                val size = dp(48f, context).roundToInt()
                val left = if (frame.right) context.resources.displayMetrics.widthPixels - size else 0
                manager.call("z2", left, (y - size / 2).roundToInt().coerceAtLeast(0), size, size, size / 2)
                shown = true
                refreshViews()
                main.removeCallbacks(tick)
                lastTick = 0
                main.post(tick)
                logI("sidebar gesture $generation shown")
            }
            HIDE -> {
                clearSelection()
                main.removeCallbacks(tick)
                closeMenu()
                // 回划收起复用点击工具条外侧时的退场动画。
                manager.call("P0", 1)
                shown = false
                root = null
                list = null
                menu = null
            }
            UP -> {
                // 使用 UP 自身坐标重新命中，不能启动滚动前缓存的条目。
                refreshViews()
                val menuNow = visibleMenu()
                val menuItem = if (shown && menuNow != null) menuTarget(menuNow) else null
                val target = if (shown) {
                    menuItem ?: appTarget()?.icon
                } else null
                // 图标和菜单项都先结束菜单动画，避免原启动回调只关菜单、不收工具条。
                finish(hide = false)
                if (target != null && target.isAttachedToWindow && target.isEnabled) target.performClick()
            }
            CANCEL -> finish(hide = true)
        }
    }

    private fun refreshViews() {
        val wrapper = manager?.getObj("e") ?: return
        val turbo = wrapper.call("C") ?: return
        root = turbo as? ViewGroup
        val layout = turbo.call("getDockLayout") as? ViewGroup
        list = layout?.let { recycler(it) }
        menu = manager?.getObj("m") as? ViewGroup
        if (iconId == 0) {
            val context = root?.context ?: return
            iconId = context.resources.getIdentifier("iv_icon", "id", "com.miui.securitycenter")
        }
    }

    private fun recycler(view: ViewGroup): ViewGroup? {
        if (generateSequence(view.javaClass as Class<*>?) { it.superclass }
                .any { it.name == "androidx.recyclerview.widget.RecyclerView" }) return view
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (child is ViewGroup) recycler(child)?.let { return it }
        }
        return null
    }

    private fun bounds(view: View): Rect? = Rect().takeIf {
        view.isShown && view.alpha > 0.1f && view.getGlobalVisibleRect(it)
    }

    private fun contains(view: View): Boolean = bounds(view)?.contains(x.roundToInt(), y.roundToInt()) == true

    private fun appHitBounds(): Rect? {
        val rect = bounds(list ?: return null) ?: return null
        val extra = (rect.width() * 1.5f).roundToInt()
        if (right) rect.left -= extra else rect.right += extra
        return rect
    }

    private fun appTarget(): Target? {
        val rv = list ?: return null
        val area = appHitBounds() ?: return null
        if (iconId == 0 || !area.contains(x.roundToInt(), y.roundToInt())) return null
        for (i in 0 until rv.childCount) {
            val row = rv.getChildAt(i)
            val icon = row.findViewById<View>(iconId) ?: continue
            val iconBounds = bounds(icon) ?: continue
            if (!icon.isEnabled || y < iconBounds.top || y >= iconBounds.bottom) continue
            val holder = rv.call("getChildViewHolder", row) ?: continue
            val position = holder.call("getBindingAdapterPosition") as Int
            val adapter = rv.call("getAdapter") ?: continue
            val items = adapter.call("getData") as? List<*> ?: continue
            // 普通应用走小窗入口，分隔符、占位项和底部按钮不参与选择。
            if (position !in items.indices || items[position]?.javaClass?.name != "z7.c") continue
            return Target(icon, row, holder, position)
        }
        return null
    }

    private fun visibleMenu(): ViewGroup? = menu?.takeIf { bounds(it) != null }

    private fun menuTarget(view: View): View? {
        if (!view.isEnabled || !contains(view)) return null
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) menuTarget(view.getChildAt(i))?.let { return it }
        }
        return view.takeIf { it.isClickable }
    }

    private fun updateSelection(now: Long, elapsed: Long) {
        val rv = list ?: return
        val rect = appHitBounds() ?: return
        val margin = dp(12f, rv.context)
        val distance = when {
            y < rect.top -> y - rect.top
            y > rect.bottom -> y - rect.bottom
            else -> 0f
        }
        val direction = if (distance < 0) -1 else 1
        val scroll = x >= rect.left - margin && x <= rect.right + margin &&
            distance != 0f && rv.canScrollVertically(direction)
        val menuNow = visibleMenu()
        if (menuNow != null) {
            val target = menuTarget(menuNow)
            val app = appTarget()
            select(target ?: app?.icon)
            // 菜单出现后，实际按钮优先于同一高度的应用扩展命中区。
            if (target != null) return
            // 穿过图标与菜单之间的空隙时保留菜单，选到其他应用时再切换。
            // 进入列表上下的滚动区域时关闭菜单，让这次触摸继续滚动。
            if ((app != null && app.icon !== hovered?.icon) || (target == null && scroll)) {
                closeMenu()
                clearHover()
            } else return
        }
        if (scroll) {
            clearHover()
            select(null)
            val amount = min(abs(distance) / dp(96f, rv.context), 1f)
            val delta = direction * dp(900f, rv.context) * amount * amount * elapsed / 1000f
            if (scrollRemainder * direction < 0) scrollRemainder = 0f
            scrollRemainder += delta
            val pixels = scrollRemainder.toInt()
            if (pixels != 0) {
                rv.scrollBy(0, pixels)
                scrollRemainder -= pixels
            }
            return
        }
        scrollRemainder = 0f
        val target = appTarget()
        select(target?.icon)
        if (target == null) {
            clearHover()
            return
        }
        val slop = ViewConfiguration.get(target.icon.context).scaledTouchSlop
        if (hovered?.icon !== target.icon || hovered?.position != target.position ||
            abs(x - hoverX) > slop || abs(y - hoverY) > slop) {
            hovered = target
            hoverStart = now
            hoverX = x
            hoverY = y
            menuAttempted = false
        }
        if (!menuAttempted && now - hoverStart >= ViewConfiguration.getLongPressTimeout()) {
            menuAttempted = true
            showMenu(target)
        }
    }

    private fun showMenu(target: Target) {
        val rv = list ?: return
        val adapter = rv.call("getAdapter") ?: return
        val items = adapter.call("getData") as? List<*> ?: return
        if (target.position !in items.indices || !target.icon.isAttachedToWindow) return
        val model = items[target.position] ?: return
        val wrapper = manager?.getObj("e") ?: return
        // 直接复用长按菜单及其回调，不启动原长按中的系统 DragAndDrop 会话。
        val callback = callbackClass?.newInst(adapter, target.holder, model, target.position, 0, "app") ?: return
        manager.call("K2", wrapper, model, target.icon, callback, false)
        menu = manager?.getObj("m") as? ViewGroup
        if (right) {
            // 只改变这次菜单的模型顺序，下次原菜单会重新生成列表。
            // 让全屏按钮始终靠近工具条，不翻转文字和图标。
            val actions = menu?.getObj("e") as? List<*> ?: return
            val menuAdapter = menu?.getObj("d") ?: return
            menuAdapter.call("G", actions.reversed())
            menuAdapter.call("notifyDataSetChanged")
        }
        if (visibleMenu() != null) {
            target.icon.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            select(target.icon)
        }
    }

    private fun select(view: View?) {
        if (view !== selected) {
            selected = view
            if (view != null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        overlayRoot?.overlay?.remove(highlight)
        overlayRoot = null
        if (view == null) return
        val rect = bounds(view) ?: return
        val padding = dp(6f, view.context).roundToInt()
        rect.inset(-padding, -padding)
        val host = view.rootView
        val origin = IntArray(2)
        host.getLocationOnScreen(origin)
        rect.offset(-origin[0], -origin[1])
        highlight.cornerRadius = dp(16f, view.context)
        highlight.setStroke(dp(2f, view.context).roundToInt(), 0xff82b5ff.toInt())
        highlight.bounds = rect
        host.overlay.add(highlight)
        overlayRoot = host
    }

    private fun application(): Context? = currentApplication()
    private fun context(): Context? = root?.context ?: application()
    private fun dp(value: Float, context: Context) = value * context.resources.displayMetrics.density
    private fun clearHover() {
        hovered = null
        hoverStart = 0
        menuAttempted = false
    }
    private fun clearSelection() {
        select(null)
        clearHover()
    }
    private fun closeMenu() {
        val current = manager?.getObj("m") as? View ?: return
        // 退场动画的 AUTO_ALPHA 会再次显示菜单，导致原启动回调只关菜单、不收工具条。
        cleanMenuAnimation.invoke(null, current)
        current.visibility = View.GONE
    }
    private fun finish(hide: Boolean) {
        main.removeCallbacks(tick)
        clearSelection()
        if (manager != null) runCatching {
            closeMenu()
            if (hide && shown) manager.call("O0", false)
        }.onFailure { logE("sidebar gesture cleanup", it) }
        active = false
        scrollRemainder = 0f
        shown = false
        root = null
        list = null
        menu = null
        manager = null
    }

    override fun onUnhook(): Boolean {
        enabled = false
        config.close()
        hook?.unhook()
        main.post { finish(hide = true) }
        return true
    }
}
