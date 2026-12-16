package io.github.a13e300.myinjector.systemui

import android.app.INotificationManager
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ServiceManager
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import io.github.a13e300.myinjector.arch.*
import io.github.a13e300.myinjector.bridge.Unhook
import io.github.a13e300.myinjector.bridge.Xposed
import io.github.a13e300.myinjector.logD
import io.github.a13e300.myinjector.logE
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class NotificationDetailHook(private val enabled: () -> Boolean) : IHook() {
    private val main = Handler(Looper.getMainLooper())
    private val hooks = mutableListOf<Unhook>()
    private var session: Session? = null
    private var generation = 0L
    private val notificationManager by lazy {
        INotificationManager.Stub.asInterface(ServiceManager.getService("notification"))
    }
    private val packageField = runCatching {
        StatusBarNotification::class.java.getDeclaredField("pkg").apply { isAccessible = true }
    }.getOrNull()

    override fun onHook() {
        val modal = findClass("com.android.systemui.statusbar.notification.modal.ModalWindowView")
        listOf("mModalRow", "mMenuView", "mEntry", "mShowMenu", "mIsExitAnimating").forEach {
            Xposed.findField(modal, it)
        }
        try {
            hooks += modal.hookAllAfter("addRow") { param ->
                val view = param.thisObject as FrameLayout
                val entry = param.args[0] ?: return@hookAllAfter
                val id = ++generation
                view.post {
                    if (id != generation || !enabled() || view.getObj("mEntry") !== entry ||
                        view.getObj("mShowMenu") != true || view.getObj("mIsExitAnimating") == true) return@post
                    runCatching { show(view, entry) }.onFailure { logE("notification detail", it) }
                }
            }
            for (name in listOf("removeRow", "exitModal")) {
                hooks += modal.hookAllBefore(name) { param ->
                    ++generation
                    if (session?.modal === param.thisObject) close()
                }
            }
            logD("notification detail card hooks ready")
        } catch (error: Throwable) {
            hooks.forEach { it.unhook() }
            hooks.clear()
            throw error
        }
    }

    private fun show(modal: FrameLayout, entry: Any) {
        close()
        val parent = modal.parent as? FrameLayout ?: return
        val sbn = entry.getObj("mSbn") as? StatusBarNotification ?: return
        // MIUI will fake Sbn.getPackageName, so we should get the real package name from the original field
        val realPackage = packageField?.get(sbn) as? String ?: sbn.packageName
        val userId = sbn.getObj("user").call("getIdentifier") as Int
        val channelName = runCatching {
            notificationManager.getNotificationChannel("com.android.systemui", userId,
                realPackage, sbn.notification.channelId)?.name?.toString()
        }.onFailure { logE("getNotificationChannel", it) }.getOrNull()
        val details = NotificationDetails(sbn.notification.channelId, channelName, sbn.packageName,
            realPackage, sbn.opPkg, sbn.id, sbn.getObj("initialPid") as? Int, sbn.postTime)
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        val materialState = modal.getObj("mModalController").getObj("materialInteractor")!!
        val style = NotificationDetailStyle(modal.context, classLoader, materialState)
        val card = NotificationDetailCard(style, details.fields { formatter.format(Date(it)) }) {
            openChannel(modal, sbn, realPackage)
        }
        card.visibility = View.INVISIBLE
        parent.addView(card, FrameLayout.LayoutParams(1, 1).apply {
            gravity = Gravity.TOP or Gravity.LEFT
        })
        session = Session(modal, parent, card).also { it.attach() }
    }

    private fun openChannel(modal: FrameLayout, sbn: StatusBarNotification, realPackage: String) {
        runCatching {
            val controller = modal.getObj("mModalController")!!
            controller.call("animExitModal", 50L, true, "MORE", false)
            controller.getObj("commandQueue").call("animateCollapsePanels", 0, false)
        }.onFailure { logE("exit notification modal", it) }
        runCatching {
            // https://cs.android.com/android/platform/superproject/main/+/main:packages/apps/Settings/src/com/android/settings/notification/app/NotificationSettings.java;l=121;drc=d5137445c0d4067406cb3e38aade5507ff2fcd16
            modal.context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, realPackage)
                .putExtra(Settings.EXTRA_CHANNEL_ID, sbn.notification.channelId)
                .putExtra("app_uid", sbn.getObjAs<Int>("uid"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
        }.onFailure { logE("open notification channel", it) }
    }

    private inner class Session(
        val modal: FrameLayout,
        val parent: FrameLayout,
        val card: NotificationDetailCard,
    ) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private val parentLocation = IntArray(2)
        private val location = IntArray(2)
        private val visibleFrame = Rect()
        private var measuredWidth = 0
        private var naturalHeight = 0

        fun attach() {
            parent.viewTreeObserver.addOnPreDrawListener(this)
            modal.addOnAttachStateChangeListener(this)
        }

        fun detach() {
            if (parent.viewTreeObserver.isAlive) parent.viewTreeObserver.removeOnPreDrawListener(this)
            modal.removeOnAttachStateChangeListener(this)
            card.visibility = View.INVISIBLE
            // removeRow can run while the parent is sending configuration changes to its children.
            // Wait until that loop ends before removing this sibling view.
            main.post { parent.removeView(card) }
        }

        override fun onPreDraw(): Boolean {
            runCatching { position() }.onFailure {
                logE("position notification detail", it)
                close()
            }
            return true
        }

        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { close() }

        private fun position() {
            val row = modal.getObj("mModalRow") as? View
            if (!enabled() || !modal.isShown || row == null || !row.isAttachedToWindow || row.width == 0 ||
                modal.getObj("mIsExitAnimating") == true || modal.getObj("mModalDialog") != null ||
                modal.getObj("mContentView") != null) {
                card.visibility = View.INVISIBLE
                return
            }
            parent.getLocationOnScreen(parentLocation)
            parent.getWindowVisibleDisplayFrame(visibleFrame)
            val margin = dp(12)
            var left = max(0, visibleFrame.left - parentLocation[0])
            var top = max(0, visibleFrame.top - parentLocation[1])
            var right = min(parent.width, visibleFrame.right - parentLocation[0])
            var bottom = min(parent.height, visibleFrame.bottom - parentLocation[1])
            if (Build.VERSION.SDK_INT >= 30) {
                parent.rootWindowInsets?.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )?.let {
                    left = max(left, it.left)
                    top = max(top, it.top)
                    right = min(right, parent.width - it.right)
                    bottom = min(bottom, parent.height - it.bottom)
                }
            }
            val viewport = DetailBounds(left + margin, top + margin, right - margin, bottom - margin)
            val height = row.call("getActualHeight") as Int
            val notification = bounds(row, height)
            val menu = modal.getObj("mMenuView") as? View
            val menuBottom = if (menu?.isShown == true) bounds(menu, menu.height).bottom else notification.bottom
            val width = min(viewport.width, notification.width)
            if (width <= 0) return
            if (width != measuredWidth) {
                measuredWidth = width
                naturalHeight = card.naturalHeight(width)
            }
            val placement = placeNotificationDetails(viewport, notification, menuBottom, naturalHeight, margin)
            if (placement == null) {
                card.visibility = View.INVISIBLE
                return
            }
            val params = card.layoutParams as FrameLayout.LayoutParams
            if (params.width != placement.width || params.height != placement.height) {
                params.width = placement.width
                params.height = placement.height
                card.layoutParams = params
            }
            card.x = placement.left.toFloat()
            card.y = placement.top.toFloat()
            card.alpha = row.alpha
            card.visibility = View.VISIBLE
        }

        private fun bounds(view: View, height: Int): DetailBounds {
            view.getLocationOnScreen(location)
            val left = location[0] - parentLocation[0]
            val top = location[1] - parentLocation[1]
            return DetailBounds(left, top, left + (view.width * view.scaleX).roundToInt(),
                top + (height * view.scaleY).roundToInt())
        }

        private fun dp(value: Int) = (parent.resources.displayMetrics.density * value).roundToInt()
    }

    private fun close() {
        val previous = session
        session = null
        previous?.detach()
    }

    fun onConfigChanged() {
        if (!enabled()) main.post { ++generation; close() }
    }

    override fun onUnhook(): Boolean {
        hooks.forEach { it.unhook() }
        hooks.clear()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ++generation
            close()
        } else main.post { ++generation; close() }
        return true
    }
}
