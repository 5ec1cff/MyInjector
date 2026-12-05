package io.github.a13e300.myinjector.douyin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookAfter
import org.luckypray.dexkit.wrap.DexMethod

/** 显示实际保存的无水印播放源大小，不额外请求资源服务器。 */
internal object DouyinVideoSize {
    fun install(loader: ClassLoader, appInfo: ApplicationInfo, enabled: () -> Boolean,
                originalEnabled: () -> Boolean, reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_video_size", 1, appInfo = appInfo).use { creator ->
            creator.create("action") { locateDouyinDownloadAction(it) }.also { creator.persist() }
        }
        val actionClass = DexMethod(info.descriptor).getMethodInstance(loader).declaringClass
        val awemeClass = loader.findClass("com.ss.android.ugc.aweme.feed.model.Aweme")
        val actionPost = actionClass.declaredFields.single { it.type == awemeClass }
            .apply { isAccessible = true }
        val getVideo = awemeClass.getDeclaredMethod("getVideo")
        val play = getVideo.returnType.declaredFields.single { field ->
            field.declaredAnnotations.any { annotation ->
                annotation.annotationClass.java.name == "com.google.gson.annotations.SerializedName" &&
                    annotation.annotationClass.java.getMethod("value").invoke(annotation) == "play_addr"
            }
        }.apply { isAccessible = true }
        val urlClass = loader.findClass("com.ss.android.ugc.aweme.base.model.UrlModel")
        val size = urlClass.getDeclaredField("size").apply { isAccessible = true }
        val urls = urlClass.getDeclaredField("urlList").apply { isAccessible = true }

        fun sizeText(post: Any?, context: Context): String? {
            if (!enabled() || !originalEnabled() || post == null) return null
            if (post.call("isLive") == true || post.call("isImage") == true ||
                post.call("isMultiImage") == true) return null
            val video = getVideo.invoke(post) ?: return null
            // 无水印保存取 play_addr，不能拿 download_addr 的水印版大小代替。
            val source = play.get(video) ?: return null
            if ((urls.get(source) as? List<*>).isNullOrEmpty()) return null
            val bytes = size.getLong(source)
            return if (bytes > 0) Formatter.formatShortFileSize(context, bytes) else null
        }

        // 普通分享菜单通过 setLabel 绑定标题。
        actionClass.getDeclaredMethod("setLabel", TextView::class.java).hookAfter { param ->
            if (param.throwable != null) return@hookAfter
            runCatching {
                val title = param.args[0] as TextView
                val text = sizeText(actionPost.get(param.thisObject), title.context) ?: return@runCatching
                title.setSingleLine(false)
                title.maxLines = maxOf(title.maxLines, 2)
                title.text = "${title.text}\n$text"
                title.contentDescription = title.text
            }.onFailure(reportError)
        }

        // 新分享面板从 labelText 取标题，不经过 TextView 绑定。
        val actionContext = actionClass.declaredFields.single { Context::class.java.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
        val labelId = actionClass.getDeclaredMethod("labelId")
        actionClass.getDeclaredMethod("labelText").hookAfter { param ->
            if (param.throwable != null) return@hookAfter
            runCatching {
                val context = actionContext.get(param.thisObject) as Context
                val text = sizeText(actionPost.get(param.thisObject), context) ?: return@runCatching
                val label = (param.result as? String)?.takeIf { it.isNotEmpty() }
                    ?: context.getString(labelId.invoke(param.thisObject) as Int)
                param.result = "$label\n$text"
            }.onFailure(reportError)
        }

        // 他人作品和自己的作品使用不同的长按菜单模块。
        listOf("LppDownloadModule", "LPPSaveVideoModule").forEach { name ->
            val module = loader.findClass(
                "com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.$name")
            val getPost = requireNotNull(module.superclass).declaredMethods.single {
                it.parameterCount == 0 && it.returnType == awemeClass
            }.apply { isAccessible = true }
            val createView = module.declaredMethods.single {
                it.returnType == View::class.java &&
                    it.parameterTypes.contentEquals(arrayOf(Context::class.java, ViewGroup::class.java))
            }
            createView.hookAfter { param ->
                if (param.throwable != null) return@hookAfter
                runCatching {
                    val view = param.result as? View ?: return@runCatching
                    val text = sizeText(getPost.invoke(param.thisObject), view.context) ?: return@runCatching
                    val title = view.call("getTitleTextView") as TextView
                    // 在原标题上追加，保留强制保存的标记。
                    title.text = "${title.text}（$text）"
                    view.contentDescription = title.text
                }.onFailure(reportError)
            }
        }
    }
}
