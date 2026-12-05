package io.github.a13e300.myinjector.douyin

import android.content.pm.ApplicationInfo
import android.os.Handler
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** 原生下载器使用无水印资源，保留下载、重试和写入相册的流程。 */
internal object DouyinOriginalDownload {
    private const val ORIGINAL = "io.github.a13e300.myinjector.douyin.ORIGINAL_DOWNLOAD"
    private const val COMPLETED = "io.github.a13e300.myinjector.douyin.DOWNLOAD_COMPLETED"
    private class VideoScope(val post: Any, val video: Any)

    fun install(loader: ClassLoader, appInfo: ApplicationInfo,
                enabled: () -> Boolean, reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_original_download", 1, appInfo = appInfo).use { creator ->
            val found by lazy { locateDouyinOriginalDownload(creator.bridge) }
            val keys = listOf("videoSetup", "videoPlay", "videoProcess", "videoSuccess", "photoDownload",
                "watermark0", "watermark1", "watermark2")
            keys.associateWith { key -> creator.create(key) { found.getValue(key) } }
                .also { creator.persist() }
        }
        fun method(key: String) = DexMethod(info.getValue(key).descriptor).getMethodInstance(loader)
        val setup = method("videoSetup")
        val play = method("videoPlay")
        val process = method("videoProcess")
        val flags = (0..2).map { index ->
            DexField(info.getValue("watermark$index").descriptor).getFieldInstance(loader)
                .apply { isAccessible = true }
        }
        val galleryClass = flags.first().declaringClass
        val galleryHandler = galleryClass.declaredFields.single { it.type == Handler::class.java }
            .apply { isAccessible = true }
        val removeMessages = loader.findClass("com.bytedance.qmi.handler.base.QmiHandler")
            .getDeclaredMethod("removeMessages2", Handler::class.java, Int::class.javaPrimitiveType)
        fun clearTimeouts(gallery: Any) {
            val handler = galleryHandler.get(gallery)
            removeMessages.invoke(null, handler, 1)
            removeMessages.invoke(null, handler, 2)
        }
        val awemeClass = loader.findClass("com.ss.android.ugc.aweme.feed.model.Aweme")
        val getVideo = awemeClass.getDeclaredMethod("getVideo")
        val setupPost = setup.declaringClass.declaredFields.single { it.type == awemeClass }
            .apply { isAccessible = true }
        val setupGallery = setup.declaringClass.declaredFields.single { it.type == galleryClass }
            .apply { isAccessible = true }
        val processGallery = process.declaringClass.declaredFields.single { it.type == galleryClass }
            .apply { isAccessible = true }
        val videoClass = play.declaringClass
        val copyVideo = modelCopier(videoClass)
        val download = videoClass.serializedField("download_addr")
        val suffix = videoClass.serializedField("download_suffix_logo_addr")
        val hasSuffix = videoClass.serializedField("has_download_suffix_logo_addr")
        val hasWatermark = videoClass.serializedField("has_watermark")
        val misc = videoClass.serializedField("misc_download_addrs")
        val scope = ThreadLocal<VideoScope>()

        getVideo.hookBefore { param ->
            val current = scope.get() ?: return@hookBefore
            if (param.thisObject === current.post) param.result = current.video
        }
        setup.hook(before = { param ->
            runCatching {
                val gallery = requireNotNull(setupGallery.get(param.thisObject))
                var original by extraField(gallery, ORIGINAL, false)
                var completed by extraField(gallery, COMPLETED, false)
                original = false
                completed = false
                if (!enabled() || param.args[0] != true) return@runCatching
                val post = setupPost.get(param.thisObject) ?: return@runCatching
                val video = getVideo.invoke(post) ?: return@runCatching
                val origin = play.invoke(video) ?: return@runCatching
                val urls = origin.javaClass.getMethod("getUrlList").invoke(origin) as? List<*>
                if (urls.isNullOrEmpty()) return@runCatching
                val copy = copyVideo(video)
                download.set(copy, origin)
                suffix.set(copy, origin)
                hasSuffix.setBoolean(copy, false)
                hasWatermark.setBoolean(copy, false)
                misc.set(copy, null)
                // 只给本次异步下载的准备过程提供副本，不改播放页面持有的模型。
                original = true
                scope.set(VideoScope(post, copy))
            }.onFailure(reportError)
        }, after = { param ->
            scope.remove()
            runCatching {
                val gallery = requireNotNull(setupGallery.get(param.thisObject))
                val completed by extraField(gallery, COMPLETED, false)
                // 快速完成时，成功回调可能先于原生设置超时消息。
                if (completed) clearTimeouts(gallery)
            }.onFailure(reportError)
        })

        method("videoSuccess").hookAfter { param ->
            if (param.throwable != null) return@hookAfter
            runCatching {
                val gallery = param.thisObject
                val original by extraField(gallery, ORIGINAL, false)
                if (!original) return@runCatching
                var completed by extraField(gallery, COMPLETED, false)
                completed = true
                // 原生成功分支只清理消息 1，消息 2 会在 60 秒后误报失败。
                clearTimeouts(gallery)
            }.onFailure(reportError)
        }

        process.hookBefore { param ->
            runCatching {
                val gallery = requireNotNull(processGallery.get(param.thisObject))
                val original by extraField(gallery, ORIGINAL, false)
                if (!original) return@runCatching
                // 原生还有本地水印合成，这三个标记分别控制水印和片尾等处理。
                flags.forEach { it.setBoolean(gallery, false) }
            }.onFailure(reportError)
        }

        val imageClass = loader.findClass("com.ss.ugc.aweme.ImageUrlStruct")
        val copyImage = modelCopier(imageClass)
        val imageUrls = imageClass.getField("urlList")
        val imageDownload = imageClass.getField("downloadUrlList")
        val watermarkFree = imageClass.getField("watermarkFreeDownloadUrlList")
        method("photoDownload").hookBefore(cond = enabled) { param ->
            runCatching {
                val images = param.args[1] as List<*>
                param.args[1] = images.map { image ->
                    if (image == null) return@map null
                    val free = watermarkFree.get(image) as? List<*>
                    val urls = free?.takeIf { it.isNotEmpty() } ?: imageUrls.get(image) as? List<*>
                    if (urls.isNullOrEmpty()) return@map image
                    copyImage(image).also {
                        // 同时替换备用地址，避免下载重试时退回带水印的资源。
                        imageDownload.set(it, urls)
                        watermarkFree.set(it, urls)
                    }
                }
            }.onFailure(reportError)
        }
    }

    /** 下载副本保留原模型的其他字段，地址列表等未修改的数据可以共用。 */
    private fun modelCopier(type: Class<*>): (Any) -> Any {
        val constructor = type.getDeclaredConstructor().apply { isAccessible = true }
        val fields = type.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
            .onEach { it.isAccessible = true }
        return { source -> constructor.newInstance().also { copy ->
            fields.forEach { it.set(copy, it.get(source)) }
        } }
    }

    private fun Class<*>.serializedField(name: String): Field = declaredFields.single { field ->
        field.declaredAnnotations.any { annotation ->
            annotation.annotationClass.java.name == "com.google.gson.annotations.SerializedName" &&
                annotation.annotationClass.java.getMethod("value").invoke(annotation) == name
        }
    }.apply { isAccessible = true }
}
