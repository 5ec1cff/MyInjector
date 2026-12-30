package io.github.a13e300.myinjector.douyin

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

/** 在当前 Activity 上预览表情，避免切换页面触发视频暂停。 */
internal class DouyinEmojiPreview(loader: ClassLoader, appInfo: ApplicationInfo,
                                  private val reportError: (Throwable) -> Unit) {
    private val info = ObfsTableCreator("douyin_emoji_preview", 1, appInfo = appInfo).use { creator ->
        val found by lazy { locateDouyinEmojiImageLoader(creator.bridge) }
        listOf("load", "animate").associateWith { key ->
            creator.create(key) { found.getValue(key) }
        }.also { creator.persist() }
    }
    private val load = DexMethod(info.getValue("load").descriptor).getMethodInstance(loader)
    private val animate = DexField(info.getValue("animate").descriptor).getFieldInstance(loader)
        .apply { isAccessible = true }
    private val requestClass = load.parameterTypes.single()
    private val url = requestClass.declaredFields.single {
        it.type.name == "com.ss.android.ugc.aweme.base.model.UrlModel"
    }.apply { isAccessible = true }
    private val target = requestClass.declaredFields.single {
        it.type.name == "com.facebook.drawee.view.SimpleDraweeView"
    }.apply { isAccessible = true }
    private val newImage = loader.findClass("com.ss.android.ugc.aweme.base.ui.RemoteImageView")
        .getConstructor(Context::class.java)
    private val fitCenter = loader.findClass("com.facebook.drawee.drawable.ScalingUtils\$ScaleType")
        .getField("FIT_CENTER").get(null)
    private val imageSource = DouyinImageSource()

    fun show(activity: Activity, source: Any, saveUrls: List<String>) {
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.setOwnerActivity(activity)
        val content = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }
        val image = newImage.newInstance(activity) as View
        image.call("getHierarchy").call("setActualImageScaleType", fitCenter)
        content.addView(image, FrameLayout.LayoutParams(-1, -1))
        image.setOnClickListener { dialog.dismiss() }
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val save = TextView(activity).apply {
            text = "保存图片"
            contentDescription = text
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = GradientDrawable().apply {
                setColor(0xCC333333.toInt())
                cornerRadius = dp(24).toFloat()
            }
            setOnClickListener {
                runCatching { DouyinImageSave.save(activity, this, saveUrls, imageSource) }
                    .onFailure(reportError)
            }
        }
        content.addView(save, FrameLayout.LayoutParams(-2, -2,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(48) })
        content.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            (save.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = dp(24) + insets.systemWindowInsetBottom
            }.also { save.layoutParams = it }
            insets
        }
        // 宿主销毁时关闭弹窗，正常退后台继续由宿主自己的生命周期处理视频。
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(host: Activity) { if (host === activity) dialog.dismiss() }
            override fun onActivityCreated(host: Activity, state: Bundle?) {}
            override fun onActivityStarted(host: Activity) {}
            override fun onActivityResumed(host: Activity) {}
            override fun onActivityPaused(host: Activity) {}
            override fun onActivityStopped(host: Activity) {}
            override fun onActivitySaveInstanceState(host: Activity, state: Bundle) {}
        }
        dialog.setContentView(content)
        dialog.setOnDismissListener { activity.application.unregisterActivityLifecycleCallbacks(callbacks) }
        val request = requestClass.getDeclaredConstructor().newInstance()
        url.set(request, source)
        target.set(request, image)
        animate.setBoolean(request, true)
        load.invoke(null, request)
        try {
            dialog.show()
            activity.application.registerActivityLifecycleCallbacks(callbacks)
            requireNotNull(dialog.window).apply {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                setBackgroundDrawableResource(android.R.color.black)
            }
            content.requestApplyInsets()
        } catch (error: Throwable) {
            dialog.dismiss()
            throw error
        }
    }
}
