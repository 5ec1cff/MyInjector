package io.github.a13e300.myinjector.bili

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsInfo
import org.luckypray.dexkit.wrap.DexField
import java.lang.ref.WeakReference

internal class BiliRestrictionDialog(
    private val loader: ClassLoader,
    private val store: BiliPlayRestrictionStore,
) {
    private val playDirector = loader.loadClass("tv.danmaku.biliplayerv2.PlayerContainerKt")
        .getMethod("getPlayDirector", loader.loadClass("tv.danmaku.biliplayerv2.IPlayerContainer"))
    private val currentParams = loader.loadClass("tv.danmaku.biliplayerv2.service.IPlayDirector")
        .getMethod("getCurrentPlayableParams")
    private val playable = loader.loadClass("com.bilibili.app.gemini.base.player.GeminiCommonPlayableParams")
    private val aid = playable.getMethod("getAvid")
    private val cid = playable.getMethod("getCid")

    fun toolbarTarget(toolbar: Any, container: ObfsInfo): BiliPlayTarget {
        val field = DexField(container.descriptor).getFieldInstance(loader).apply { isAccessible = true }
        val params = currentParams.invoke(playDirector.invoke(null, field.get(toolbar)))
        check(playable.isInstance(params)) { "无法读取当前视频的播放参数" }
        return BiliPlayTarget(aid.invoke(params) as Long, cid.invoke(params) as Long)
    }

    fun show(activity: Activity, target: BiliPlayTarget) {
        if (activity.isFinishing || activity.isDestroyed) return
        // 和字幕弹窗一样使用宿主的原生 View，不混用宿主 Context 和模块 Compose。
        val padding = (20 * activity.resources.displayMetrics.density).toInt()
        val message = TextView(activity).apply {
            textSize = 16f
            setPadding(padding, padding / 2, padding, padding)
            setTextIsSelectable(true)
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(activity).apply { addView(message) }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (activity.resources.displayMetrics.heightPixels * 0.55f).toInt()
            ))
        }
        val dialog = AlertDialog.Builder(activity).setTitle("原播放限制").setView(content)
            .setNegativeButton("关闭", null).create()
        val lifecycle = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(destroyed: Activity) { if (destroyed === activity) dialog.dismiss() }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        }
        val weakView = WeakReference(message)
        val main = Handler(Looper.getMainLooper())
        fun update() {
            weakView.get()?.text = store.text(target) +
                "\n\n以上为解除限制前的配置。场景限制仅适用于列出的场景，不代表普通点播受限。"
        }
        val unsubscribe = store.observe { changed ->
            if (changed.key == target.key) main.post { update() }
        }
        dialog.setOnDismissListener {
            unsubscribe()
            activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
        }
        activity.application.registerActivityLifecycleCallbacks(lifecycle)
        try {
            update()
            dialog.show()
        } catch (error: Throwable) {
            unsubscribe()
            activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
            throw error
        }
    }
}
