package io.github.a13e300.myinjector.douyin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.text.TextUtils
import android.util.SparseArray
import android.widget.Toast
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal fun douyinCommentUrl(postId: String, commentId: String, isPhoto: Boolean): String {
    require(postId.matches(Regex("[1-9][0-9]*"))) { "无效的抖音作品 ID" }
    require(commentId.matches(Regex("[1-9][0-9]*"))) { "无效的抖音评论 ID" }
    return "https://www.douyin.com/share/${if (isPhoto) "note" else "video"}/$postId?cid=$commentId"
}

internal fun douyinCommentBody(content: String, hasAudio: Boolean, asrText: String?): String {
    if (!hasAudio) return content
    val marker = "🎤[语音]"
    if (asrText.isNullOrBlank()) return content + marker
    return listOfNotNull(content.takeIf { it.isNotEmpty() }, "$marker （$asrText）").joinToString("\n")
}

internal fun douyinCommentCopyText(author: String?, content: String, url: String,
                                 platformPrefix: Boolean = true): DouyinShareText {
    val title = (if (platformPrefix) "[抖音] " else "") +
        (author?.takeIf { it.isNotEmpty() }?.let { "@$it 的评论" } ?: "评论")
    val body = TextUtils.htmlEncode(content).replace("\r\n", "\n")
        .replace("\r", "\n").replace("\n", "<br>")
    return DouyinShareText(
        "$title\n$content\n$url",
        "<a href=\"${TextUtils.htmlEncode(url)}\">${TextUtils.htmlEncode(title)}</a><br><blockquote>$body</blockquote>",
    )
}

internal fun douyinPostCommentCopyText(post: DouyinShareText, author: String?, content: String,
                                      url: String): DouyinShareText {
    val comment = douyinCommentCopyText(author, content, url, platformPrefix = false)
    return DouyinShareText("${post.text}\n\n${comment.text}", "${post.html}<br><br>${comment.html}")
}

/** 复用原生复制菜单项的视图和图标，仅替换新增实例的标题与复制操作。 */
internal object DouyinCommentLink {
    private const val ENTRY = "myinjector.douyin.commentLink"
    private const val COPY_LINK = "复制链接"
    private const val COPY_CONTENT_LINK = "复制该评论+链接"
    private const val COPY_POST_COMMENT_LINK = "复制作品+评论+链接"
    private data class Entry(val title: String, val tag: String, val clip: DouyinShareText)
    private data class MenuGroup(val container: SparseArray<Any?>, val index: Int, val items: List<*>)

    private fun entry(instance: Any): Entry? {
        val value by extraField<Entry?>(instance, ENTRY, null)
        return value
    }

    fun install(loader: ClassLoader, appInfo: ApplicationInfo, enabled: () -> Boolean,
                reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_comment_link", 2, appInfo = appInfo).use { creator ->
            val found by lazy { locateDouyinCommentMenu(creator.bridge) }
            val menu = listOf("provider", "click", "aweme", "style", "items").associateWith { key ->
                creator.create(key) { found.getValue(key) }
            }
            val route = creator.create("route") { locateDouyinCommentRoute(it) }
            (menu + ("route" to route)).also { creator.persist() }
        }
        fun method(key: String) = DexMethod(info.getValue(key).descriptor)
            .getMethodInstance(loader).apply { isAccessible = true }
        val provider = method("provider")
        val click = method("click")
        val getAweme = method("aweme")
        val postShare = DouyinPostShare(loader, appInfo)
        val style = DexField(info.getValue("style").descriptor).getFieldInstance(loader)
            .apply { isAccessible = true }
        val panelItems = DexField(info.getValue("items").descriptor).getFieldInstance(loader)
            .apply { isAccessible = true }
        val copyClass = click.declaringClass
        val favoriteClass = loader.findClass(
            "com.ss.android.ugc.aweme.comment.manager.longclickaction.actions.FavoriteActionItem")
        val modelClass = copyClass.superclass!!
        val constructor = copyClass.getDeclaredConstructor(*provider.parameterTypes)
            .apply { isAccessible = true }
        val contextClass = provider.parameterTypes[0]
        val contextField = modelClass.declaredFields.single { it.type == contextClass }
            .apply { isAccessible = true }
        val commentClass = loader.findClass("com.ss.android.ugc.aweme.comment.model.Comment")
        val commentField = contextClass.declaredFields.single { it.type == commentClass }
            .apply { isAccessible = true }
        val activityField = contextClass.declaredFields.single { Context::class.java.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
        val groupField = contextClass.declaredFields.single { it.type == getAweme.parameterTypes.single() }
            .apply { isAccessible = true }
        val dialogField = contextClass.superclass!!.declaredFields.single {
            it.type.name == "androidx.fragment.app.DialogFragment"
        }.apply { isAccessible = true }
        val fragmentField = modelClass.superclass!!.declaredFields.single {
            it.type.name == "androidx.fragment.app.Fragment"
        }.apply { isAccessible = true }
        val cid = commentClass.getDeclaredField("cid").apply { isAccessible = true }
        val text = commentClass.getDeclaredField("text").apply { isAccessible = true }
        val user = commentClass.getDeclaredField("user").apply { isAccessible = true }
        val nickname = user.type.getDeclaredField("nickname").apply { isAccessible = true }
        val audio = commentClass.declaredFields.single {
            it.type.name == "com.ss.android.ugc.aweme.comment.model.CommentAudioStruct"
        }.apply { isAccessible = true }
        val asrText = audio.type.declaredFields.single { field ->
            field.declaredAnnotations.any { annotation ->
                annotation.annotationClass.java.name == "com.google.gson.annotations.SerializedName" &&
                    annotation.annotationClass.java.getMethod("value").invoke(annotation) == "asr_text"
            }
        }.apply { isAccessible = true }

        method("route").hookBefore(cond = enabled) { param ->
            runCatching {
                restoreCommentTarget(param.args[1] as Intent)
            }.onFailure(reportError)
        }

        copyClass.getDeclaredMethod("getTitle").hookBefore { param ->
            entry(param.thisObject)?.let { param.result = it.title }
        }
        copyClass.getDeclaredMethod("getTag").hookBefore { param ->
            entry(param.thisObject)?.let { param.result = it.tag }
        }
        click.hookBefore { param ->
            val item = entry(param.thisObject) ?: return@hookBefore
            // 已打开菜单的回调使用创建时的快照，不再进入原生复制及分享流程。
            param.result = null
            runCatching {
                val data = contextField.get(param.thisObject)
                val context = activityField.get(data) as Context
                val clip = ClipData(item.title, arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN,
                    ClipDescription.MIMETYPE_TEXT_HTML), ClipData.Item(item.clip.text, item.clip.html))
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                dialogField.get(data)?.call("dismissAllowingStateLoss")
                val message = when (item.title) {
                    COPY_LINK -> "已复制评论链接"
                    COPY_POST_COMMENT_LINK -> "已复制作品、评论和链接"
                    else -> "已复制评论和链接"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }.onFailure(reportError)
        }

        provider.hookAfter { param ->
            if (param.throwable != null || !enabled()) return@hookAfter
            runCatching {
                val panels = param.result as? List<*> ?: return@runCatching
                // 返回值是面板模型，菜单项位于各面板的 SparseArray 中。
                @Suppress("UNCHECKED_CAST")
                val candidates = panels.flatMap { panel ->
                    val groups = panelItems.get(panel) as SparseArray<Any?>
                    (0 until groups.size()).map { index ->
                        MenuGroup(groups, index, groups.valueAt(index) as List<*>)
                    }
                }
                if (candidates.any { group -> group.items.any { it != null && entry(it) != null } })
                    return@runCatching
                // 图片、语音评论可能没有复制项，依次选择复制、收藏、首个评论操作分组。
                val target = candidates.firstOrNull { group -> group.items.any { copyClass.isInstance(it) } }
                    ?: candidates.firstOrNull { group -> group.items.any { favoriteClass.isInstance(it) } }
                    ?: candidates.firstOrNull { group -> group.items.any { modelClass.isInstance(it) } }
                    ?: candidates.firstOrNull() ?: return@runCatching
                val (groups, index, group) = target
                val copyIndex = group.indexOfFirst { copyClass.isInstance(it) }
                val favoriteIndex = group.indexOfFirst { favoriteClass.isInstance(it) }
                val insertIndex = when {
                    copyIndex >= 0 -> copyIndex + 1
                    favoriteIndex >= 0 -> favoriteIndex
                    else -> group.size
                }
                val original = group.getOrNull(copyIndex) ?: group.getOrNull(favoriteIndex)
                    ?: group.firstOrNull { modelClass.isInstance(it) }
                val data = param.args[0]!!
                val comment = commentField.get(data) ?: return@runCatching
                val post = getAweme.invoke(null, groupField.get(data)) ?: return@runCatching
                if (post.call("isLive") == true) return@runCatching
                val isPhoto = post.call("isImage") == true || post.call("isMultiImage") == true
                val url = douyinCommentUrl(post.call("getAid") as String, cid.get(comment) as String, isPhoto)
                val author = user.get(comment)?.let { nickname.get(it) as? String }
                val voice = audio.get(comment)
                // 只读取当前评论已有的识别文字，不请求识别，也不改动语音展开状态。
                val body = douyinCommentBody(text.get(comment) as? String ?: "", voice != null,
                    voice?.let { asrText.get(it) as? String })
                val link = DouyinShareText(url, "<a href=\"${TextUtils.htmlEncode(url)}\">${TextUtils.htmlEncode(url)}</a>")
                fun newItem(title: String, tag: String, clip: DouyinShareText): Any {
                    val instance = constructor.newInstance(*param.args)
                    fragmentField.set(instance, if (original != null) fragmentField.get(original)
                        else dialogField.get(data))
                    // 原生纵向菜单使用类型 2，空分组没有可继承的操作项。
                    style.setInt(instance, if (original != null) style.getInt(original) else 2)
                    var value by extraField<Entry?>(instance, ENTRY, null)
                    value = Entry(title, tag, clip)
                    return instance
                }
                val items = listOf(newItem(COPY_LINK, "myinjector_comment_link", link),
                    newItem(COPY_CONTENT_LINK, "myinjector_comment_content_link",
                        douyinCommentCopyText(author, body, url)),
                    newItem(COPY_POST_COMMENT_LINK, "myinjector_post_comment_link",
                        douyinPostCommentCopyText(postShare.format(post, includeTextUrl = false), author, body, url)))
                // 原生追加方法按 ArrayList 读取，保持列表类型，只替换当前面板的目标分组。
                val updated = ArrayList<Any?>(group.size + items.size).apply {
                    addAll(group.take(insertIndex))
                    addAll(items)
                    addAll(group.drop(insertIndex))
                }
                groups.setValueAt(index, updated)
            }.onFailure(reportError)
        }
    }

    private fun restoreCommentTarget(intent: Intent) {
        // 原生详情路由已传入 cid 时保留原值。
        if (!intent.getStringExtra("cid").isNullOrEmpty()) return
        val source = intent.getStringExtra("uri_string") ?: intent.dataString ?: return
        val uri = Uri.parse(source)
        if (!uri.isHierarchical) return
        val postId = when {
            uri.scheme == "snssdk1128" && uri.host == "detail" -> uri.getQueryParameter("id")
            uri.scheme == "https" && uri.host == "www.douyin.com" -> {
                val parts = uri.pathSegments
                if (parts.size != 3 || parts[0] != "share" ||
                    parts[1] !in setOf("video", "note")) return
                parts[2]
            }
            else -> return
        } ?: return
        if (!postId.matches(Regex("[1-9][0-9]*"))) return
        val currentId = intent.getStringExtra("id")
        if (!currentId.isNullOrEmpty() && currentId != postId) return
        val commentId = uri.getQueryParameter("commentId")?.takeIf { it.isNotEmpty() }
            ?: uri.getQueryParameter("cid") ?: return
        if (!commentId.matches(Regex("[1-9][0-9]*"))) return
        // HTTPS 转换为 detail?id 后，评论 ID 只留在 URI 中，FeedParam 仅从 extra 读取。
        intent.putExtra("cid", commentId)
    }
}
