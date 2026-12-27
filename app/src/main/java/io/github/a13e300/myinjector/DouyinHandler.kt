package io.github.a13e300.myinjector

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import io.github.a13e300.myinjector.arch.DynHookManager
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.findBaseActivityOrNull
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookAllBefore
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.douyin.DouyinImageSave
import io.github.a13e300.myinjector.douyin.DouyinImageSource
import io.github.a13e300.myinjector.douyin.DouyinForceSave
import io.github.a13e300.myinjector.douyin.DouyinOriginalDownload
import io.github.a13e300.myinjector.douyin.DouyinShare
import io.github.a13e300.myinjector.douyin.DouyinVideoSize
import io.github.a13e300.myinjector.douyin.DouyinPhotoAudio
import io.github.a13e300.myinjector.douyin.DouyinBackgroundPlay
import io.github.a13e300.myinjector.douyin.DouyinBackgroundPlayLabel
import io.github.a13e300.myinjector.douyin.DouyinFeature
import io.github.a13e300.myinjector.douyin.DouyinHookConfig
import io.github.a13e300.myinjector.douyin.DouyinSettingsDialog
import io.github.a13e300.myinjector.douyin.DouyinSettingsEntry
import io.github.a13e300.myinjector.douyin.locateDouyinEmojiDetail
import io.github.a13e300.myinjector.douyin.locateDouyinImageDownload
import java.io.Serializable
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.luckypray.dexkit.wrap.DexMethod

/** 评论图片保存与表情预览，视频链接在本地生成并增强复制内容。 */
internal class DouyinHandler : DynHookManager<DouyinHookConfig>() {
    val hookErrors = ConcurrentHashMap<String, String>()
    @Volatile private var currentSettings = DouyinHookConfig()

    override fun onHook() {
        if (loadPackageParam.processName != loadPackageParam.packageName) return
        // 同一进程可能重复通知包就绪，不能重复注册设置入口和功能回调。
        if (!installed.compareAndSet(false, true)) return
        super.onHook()
        currentSettings = settings
        addSettingsIntentInterceptor { activity ->
            runCatching { DouyinSettingsDialog(activity, this).show() }
                .onFailure { reportError("settings", it) }
        }.onFailure { reportError("settings", it) }
        runCatching { DouyinSettingsEntry.install(classLoader, this) }
            .onFailure { reportError("settings", it) }

        install(DouyinFeature.COMMENT_EMOJI) { _, _ -> installCommentEmoji() }
        install(DouyinFeature.COMMENT_ORIGINAL) { _, _ -> installCommentOriginal() }
        install(DouyinFeature.BETTER_SHARE) { enabled, report ->
            DouyinShare.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
        install(DouyinFeature.FORCE_SAVE) { enabled, report ->
            DouyinForceSave.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
        install(DouyinFeature.ORIGINAL_DOWNLOAD) { enabled, report ->
            DouyinOriginalDownload.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
        install(DouyinFeature.VIDEO_SAVE_SIZE) { enabled, report ->
            DouyinVideoSize.install(classLoader, loadPackageParam.appInfo, enabled, {
                currentSettings.isEnabled(DouyinFeature.ORIGINAL_DOWNLOAD) &&
                    !hookErrors.containsKey(DouyinFeature.ORIGINAL_DOWNLOAD.key)
            }, report)
        }
        install(DouyinFeature.PHOTO_AUDIO) { enabled, report ->
            DouyinPhotoAudio.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
        install(DouyinFeature.BACKGROUND_PLAY) { enabled, report ->
            DouyinBackgroundPlay.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
        install(DouyinFeature.BACKGROUND_PLAY_LABEL) { enabled, report ->
            DouyinBackgroundPlayLabel.install(classLoader, loadPackageParam.appInfo, enabled, report)
        }
    }

    private fun install(feature: DouyinFeature, action: (() -> Boolean, (Throwable) -> Unit) -> Unit) {
        runCatching { action({ currentSettings.isEnabled(feature) }, { reportError(feature.key, it) }) }
            .onFailure { reportError(feature.key, it) }
    }

    fun reportError(key: String, error: Throwable) {
        logE("Douyin hook failed: $key", error)
        hookErrors[key] = Log.getStackTraceString(error)
    }

    // Hook 只安装一次，入口读取当前配置，成对回调和进行中的下载仍可正常收尾。
    override fun onChanged() { currentSettings = settings }
    override fun defaultSettings() = DouyinHookConfig()
    override fun onReadSettings(input: InputStream) = runCatching {
        DouyinHookConfig.fromJson(JSONObject(input.readBytes().decodeToString()))
    }.onFailure { reportError("settings", it) }.getOrThrow()
    override fun onWriteSettings(output: OutputStream, setting: DouyinHookConfig) {
        runCatching { output.write(setting.toJson().toString().toByteArray()) }
            .onFailure { reportError("settings", it) }.getOrThrow()
    }

    private fun installCommentEmoji() {
        val emojiClass = findClass("com.ss.android.ugc.aweme.emoji.model.Emoji")
        val imageClass = findClass("com.ss.android.ugc.aweme.comment.model.CommentImageStruct")
        val urlClass = findClass("com.ss.android.ugc.aweme.base.model.UrlModel")
        val activityClass = findClass("com.ss.android.ugc.aweme.comment.ui.ImageDetailActivity")
        val imageSource = DouyinImageSource()
        val commentDetail = ObfsTableCreator("douyin_emoji", 1,
            appInfo = loadPackageParam.appInfo).use { creator ->
            creator.create("detail") { locateDouyinEmojiDetail(it) }.also { creator.persist() }
        }
        val detailMethod = DexMethod(commentDetail.descriptor).getMethodInstance(classLoader)
        val detailParams = detailMethod.parameterTypes.single()
        val scene = detailParams.declaredFields.single { it.type.isEnum }.accessible()
        val emoji = detailParams.declaredFields.single { it.type == emojiClass }.accessible()
        val context = detailParams.declaredFields.single { it.type == Context::class.java }.accessible()
        val animateUrl = emojiClass.serializedField("animate_url")
        val staticUrl = emojiClass.serializedField("static_url")
        val imageUrls = listOf("origin_url", "crop_url", "medium_url", "thumb_url", "download_url")
            .map { imageClass.serializedField(it) }
        val urlFields = urlClass.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
            .onEach { it.isAccessible = true }
        val urls = urlClass.getDeclaredField("urlList").accessible()
        val downloadUrls = urlClass.getDeclaredField("downUrlList").accessible()
        val resourceUri = urlClass.getDeclaredField("uri").accessible()
        val width = urlClass.getDeclaredField("width").accessible()
        val height = urlClass.getDeclaredField("height").accessible()
        val emojiWidth = emojiClass.serializedField("width")
        val emojiHeight = emojiClass.serializedField("height")

        fun open(context: Context?, value: Any?): Boolean {
            if (!emojiClass.isInstance(value)) return false
            val activity = context?.findBaseActivityOrNull() ?: return false
            if (activity.isFinishing || activity.isDestroyed) return false
            val source = sequenceOf(animateUrl.get(value), staticUrl.get(value)).filterNotNull()
                .firstOrNull { !(urls.get(it) as? List<*>).isNullOrEmpty() } ?: return false
            val downloads = (downloadUrls.get(source) as? List<*>)
                ?.filterIsInstance<String>()?.filter { it.isNotBlank() }.orEmpty()
            val original = (resourceUri.get(source) as? String)?.takeIf {
                Uri.parse(it).scheme in setOf("http", "https")
            }
            val saveUrls = downloads.ifEmpty {
                if (original != null) listOf(original)
                else (urls.get(source) as? List<*>)?.filterIsInstance<String>().orEmpty()
            }
            // 只在同一资源的 CDN 地址间重试，不降级到另一种格式或尺寸。
            val path = saveUrls.firstOrNull()?.let { Uri.parse(it).encodedPath }
            val candidates = saveUrls.filter { Uri.parse(it).encodedPath == path }.distinct()
            // 复制 URL 模型，尺寸补全不能改动评论列表正在使用的对象。
            val url = urlClass.getDeclaredConstructor().newInstance()
            urlFields.forEach { it.set(url, it.get(source)) }
            if (width.getInt(url) <= 0) width.setInt(url, emojiWidth.getInt(value))
            if (height.getInt(url) <= 0) height.setInt(url, emojiHeight.getInt(value))
            val image = imageClass.getDeclaredConstructor().newInstance()
            imageUrls.forEach { it.set(image, url) }
            val intent = Intent(activity, activityClass)
                .putExtra("key_image", image as Serializable)
                .putExtra("key_enter_from", "comment")
                .putExtra(PREVIEW, true)
                .putStringArrayListExtra(SAVE_URLS, ArrayList(candidates))
            activity.startActivity(intent)
            return true
        }

        // 半屏表情详情入口，按场景限定到评论，聊天和搜索的表情详情保持原样。
        detailMethod.hookBefore(cond = { currentSettings.isEnabled(DouyinFeature.COMMENT_EMOJI) }) { param ->
            runCatching {
                val data = param.args[0] ?: return@runCatching false
                if ((scene.get(data) as? Enum<*>)?.name != "COMMENT") return@runCatching false
                open(context.get(data) as? Context, emoji.get(data))
            }.onSuccess { if (it) param.result = null }
                .onFailure { reportError(DouyinFeature.COMMENT_EMOJI.key, it) }
        }

        // 旧组件和旧列表通过 SmartRoute 打开表情 Activity。
        val routeClass = findClass("com.bytedance.router.SmartRoute")
        val routePath = routeClass.declaredFields.single { it.type == String::class.java }.accessible()
        val routeIntent = routeClass.declaredFields.single { it.type == Intent::class.java }.accessible()
        val routeContext = routeClass.declaredFields.single { it.type == Context::class.java }.accessible()
        routeClass.hookAllBefore("open", cond = { currentSettings.isEnabled(DouyinFeature.COMMENT_EMOJI) }) { param ->
            runCatching {
                val route = param.thisObject
                if (routePath.get(route) != "//gif_emoji") return@runCatching false
                val intent = routeIntent.get(route) as? Intent ?: return@runCatching false
                if (!intent.hasExtra("commentMobParameters")) return@runCatching false
                @Suppress("DEPRECATION")
                val value = intent.getSerializableExtra("gif_emoji")
                open(routeContext.get(route) as? Context, value)
            }.onSuccess { if (it) param.result = null }
                .onFailure { reportError(DouyinFeature.COMMENT_EMOJI.key, it) }
        }

        activityClass.hookAfter("onCreate", Bundle::class.java) { param ->
            runCatching {
                val activity = param.thisObject as Activity
                if (!activity.intent.getBooleanExtra(PREVIEW, false)) return@runCatching
                val candidates = activity.intent.getStringArrayListExtra(SAVE_URLS).orEmpty()
                val content = activity.findViewById<FrameLayout>(android.R.id.content)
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
                        runCatching { DouyinImageSave.save(activity, this, candidates, imageSource) }
                            .onFailure { reportError(DouyinFeature.COMMENT_EMOJI.key, it) }
                    }
                    setOnApplyWindowInsetsListener { view, insets ->
                        @Suppress("DEPRECATION")
                        (view.layoutParams as FrameLayout.LayoutParams).apply {
                            bottomMargin = dp(24) + insets.systemWindowInsetBottom
                        }.also { view.layoutParams = it }
                        insets
                    }
                }
                content.addView(save, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply { bottomMargin = dp(48) })
                save.requestApplyInsets()
            }.onFailure { reportError(DouyinFeature.COMMENT_EMOJI.key, it) }
        }
    }

    private fun installCommentOriginal() {
        val imageClass = findClass("com.ss.android.ugc.aweme.comment.model.CommentImageStruct")
        val origin = imageClass.serializedField("origin_url")
        val download = imageClass.serializedField("download_url")
        val imageDownload = ObfsTableCreator("douyin_image_save", 1,
            appInfo = loadPackageParam.appInfo).use { creator ->
            creator.create("download") { locateDouyinImageDownload(it, download.name) }
                .also { creator.persist() }
        }
        // 原生保存只通过此方法读取下载地址，改用无水印原图，不修改评论模型。
        DexMethod(imageDownload.descriptor).getMethodInstance(classLoader).hookBefore(
            cond = { currentSettings.isEnabled(DouyinFeature.COMMENT_ORIGINAL) }
        ) { param ->
            runCatching { param.result = origin.get(param.thisObject) }
                .onFailure { reportError(DouyinFeature.COMMENT_ORIGINAL.key, it) }
        }
    }

    private fun Field.accessible() = apply { isAccessible = true }

    private fun Class<*>.serializedField(name: String): Field = declaredFields.single { field ->
        field.declaredAnnotations.any { annotation ->
            annotation.annotationClass.java.name == "com.google.gson.annotations.SerializedName" &&
                annotation.annotationClass.java.getMethod("value").invoke(annotation) == name
        }
    }.accessible()

    private companion object {
        val installed = AtomicBoolean(false)
        const val PREVIEW = "io.github.a13e300.myinjector.douyin.EMOJI_PREVIEW"
        const val SAVE_URLS = "io.github.a13e300.myinjector.douyin.SAVE_URLS"
    }
}
