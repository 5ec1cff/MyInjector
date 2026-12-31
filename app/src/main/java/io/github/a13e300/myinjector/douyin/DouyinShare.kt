package io.github.a13e300.myinjector.douyin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.text.TextUtils
import android.widget.Toast
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookBefore
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal data class DouyinShareText(val text: String, val html: String)

internal fun formatDouyinShare(author: String?, description: String?, id: String,
                               isPhoto: Boolean = false, photoTitle: String? = null): DouyinShareText {
    require(id.matches(Regex("[1-9][0-9]*"))) { "无效的抖音作品 ID" }
    // 从 ID 生成原始地址，不使用短链接或分享接口返回的追踪参数。
    val url = "https://www.douyin.com/share/${if (isPhoto) "note" else "video"}/$id"
    val name = author?.takeIf { it.isNotEmpty() }?.let { "@$it" }
    val title = when {
        isPhoto && !photoTitle.isNullOrBlank() -> listOfNotNull(name, photoTitle).joinToString("：")
        name != null -> "$name 的${if (isPhoto) "图文" else ""}作品"
        else -> null
    }
    val text = listOfNotNull(title,
        description?.takeIf { it.isNotEmpty() }, url).joinToString("\n")
    val html = buildList {
        if (title != null) add("<b><a href=\"$url\">${TextUtils.htmlEncode(title)}</a></b>")
        if (!description.isNullOrEmpty()) {
            val body = TextUtils.htmlEncode(description).replace("\r\n", "\n")
                .replace("\r", "\n").replace("\n", "<br>")
            add("<blockquote>$body</blockquote>")
        }
    }.joinToString("<br>")
    return DouyinShareText(text, html)
}

/** 在链接复制入口直接写剪贴板，跳过分享服务和短链接生成。 */
internal object DouyinShare {
    fun install(loader: ClassLoader, appInfo: ApplicationInfo,
                enabled: () -> Boolean, reportError: (Throwable) -> Unit) {
        val (copyInfo, awemeInfo, photoTitleInfo, photoBodyInfo) =
            ObfsTableCreator("douyin_share", 1, appInfo = appInfo).use { creator ->
                val copy = creator.create("copy") { locateDouyinCopyLink(it) }
                val aweme = creator.create("aweme") { locateDouyinShareAweme(it) }
                val caption by lazy { locateDouyinPhotoCaption(creator.bridge) }
                val title = creator.create("photoTitle") { caption.getValue("title") }
                val body = creator.create("photoBody") { caption.getValue("body") }
                creator.persist()
                listOf(copy, aweme, title, body)
            }
        val copy = DexMethod(copyInfo.descriptor).getMethodInstance(loader)
        val aweme = DexField(awemeInfo.descriptor).getFieldInstance(loader).apply { isAccessible = true }
        val photoTitle = DexMethod(photoTitleInfo.descriptor).getMethodInstance(loader)
        val photoBody = DexMethod(photoBodyInfo.descriptor).getMethodInstance(loader)
        val awemeClass = loader.findClass("com.ss.android.ugc.aweme.feed.model.Aweme")
        val id = awemeClass.getDeclaredField("aid").apply { isAccessible = true }
        val desc = awemeClass.getDeclaredField("desc").apply { isAccessible = true }
        val author = awemeClass.getDeclaredField("author").apply { isAccessible = true }
        val nickname = author.type.getDeclaredField("nickname").apply { isAccessible = true }

        copy.hookBefore(cond = enabled) { param ->
            runCatching {
                val sharePackage = param.args[1]
                if (!aweme.declaringClass.isInstance(sharePackage)) return@runCatching
                val post = aweme.get(sharePackage) ?: return@runCatching
                if (post.call("isLive") == true) return@runCatching
                val isPhoto = post.call("isImage") == true || post.call("isMultiImage") == true
                if (!isPhoto && post.call("getVideo") == null) return@runCatching
                val context = param.args[0] as Context
                // 识别为视频或图文后，即使复制失败也不回退到联网生成短链接。
                param.result = null
                val name = author.get(post)?.let { nickname.get(it) as? String }
                // 图文标题是 desc 中标记的一段文字，原生方法同时处理标题后的分隔符。
                val title = if (isPhoto) photoTitle.invoke(null, post) as? String else null
                val body = if (isPhoto) photoBody.invoke(null, post) as? String else desc.get(post) as? String
                val content = formatDouyinShare(name, body,
                    id.get(post) as? String ?: error("作品 ID 为空"), isPhoto, title)
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newHtmlText("抖音作品", content.text, content.html))
                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
            }.onFailure {
                reportError(it)
                Toast.makeText(param.args[0] as Context, "复制失败", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
