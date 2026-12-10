package io.github.a13e300.myinjector.douyin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findBaseActivityOrNull
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookAfter
import org.luckypray.dexkit.wrap.DexMethod

internal data class DouyinAudioSource(val postId: String, val title: String?,
                                      val author: String?, val urls: List<String>)

/** 图文长按菜单中，在保存图片行下面添加配乐入口。 */
internal object DouyinPhotoAudio {
    private val main = Handler(Looper.getMainLooper())

    fun install(loader: ClassLoader, appInfo: ApplicationInfo, enabled: () -> Boolean,
                reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_photo_audio", 1, appInfo = appInfo).use { creator ->
            val found by lazy { locateDouyinAudioMenu(creator.bridge) }
            listOf("item", "dismiss").associateWith { key ->
                creator.create(key) { found.getValue(key) }
            }.also { creator.persist() }
        }
        val newItem = DexMethod(info.getValue("item").descriptor).getMethodInstance(loader)
        val dismiss = DexMethod(info.getValue("dismiss").descriptor).getMethodInstance(loader)
        val moduleBase = dismiss.declaringClass
        val paramsClass = newItem.parameterTypes[1]
        val getParams = moduleBase.declaredMethods.single {
            it.parameterCount == 0 && it.returnType == paramsClass
        }.apply { isAccessible = true }
        val awemeClass = loader.findClass("com.ss.android.ugc.aweme.feed.model.Aweme")
        val getPost = moduleBase.declaredMethods.single {
            it.parameterCount == 0 && it.returnType == awemeClass
        }.apply { isAccessible = true }
        val music = awemeClass.getDeclaredField("music").apply { isAccessible = true }
        val postId = awemeClass.getDeclaredField("aid").apply { isAccessible = true }
        val playUrl = music.type.getDeclaredField("playUrl").apply { isAccessible = true }
        val musicTitle = music.type.getDeclaredField("musicName").apply { isAccessible = true }
        val musicAuthor = music.type.getDeclaredField("authorName").apply { isAccessible = true }
        val urls = playUrl.type.getDeclaredField("urlList").apply { isAccessible = true }
        val musicId = music.type.getDeclaredField("mid").apply { isAccessible = true }
        val ownerId = music.type.getDeclaredField("ownerId").apply { isAccessible = true }
        val ownerSecUid = music.type.getDeclaredField("secUid").apply { isAccessible = true }
        val ownerName = music.type.getDeclaredField("ownerNickName").apply { isAccessible = true }
        val buildRoute = loader.findClass("com.bytedance.router.SmartRouter")
            .getMethod("buildRoute", Context::class.java, String::class.java)

        fun source(post: Any): DouyinAudioSource? {
            if (post.call("isLive") == true ||
                (post.call("isImage") != true && post.call("isMultiImage") != true)) return null
            val data = music.get(post) ?: return null
            val address = playUrl.get(data) ?: return null
            val candidates = (urls.get(address) as? List<*>)?.filterIsInstance<String>()
                ?.filter { Uri.parse(it).scheme in setOf("http", "https") }?.distinct().orEmpty()
            if (candidates.isEmpty()) return null
            return DouyinAudioSource(postId.get(post) as? String ?: return null,
                musicTitle.get(data) as? String, musicAuthor.get(data) as? String, candidates)
        }

        // 挂到原生视图的相邻位置，保留原行作为模块视图，避免改变原生 presenter 的类型判断。
        listOf("LppDownloadModule", "LPPSaveVideoModule").forEach { name ->
            val module = loader.findClass(
                "com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.$name")
            val createView = module.declaredMethods.single {
                it.returnType == View::class.java &&
                    it.parameterTypes.contentEquals(arrayOf(Context::class.java, ViewGroup::class.java))
            }
            createView.hookAfter { param ->
                if (param.throwable != null || !enabled()) return@hookAfter
                runCatching {
                    val post = getPost.invoke(param.thisObject) ?: return@runCatching
                    val audio = source(post) ?: return@runCatching
                    val album = param.result as? View ?: return@runCatching
                    fun menuItem(text: String, iconRes: Int, action: () -> Unit): View {
                        val row = newItem.invoke(null, album.context, getParams.invoke(param.thisObject)) as View
                        val title = row.call("getTitleTextView") as TextView
                        title.text = text
                        row.contentDescription = text
                        val icon = requireNotNull(album.context.getDrawable(iconRes))
                            .mutate().apply { setTint(title.currentTextColor) }
                        row.javaClass.declaredMethods.single {
                            it.returnType == Void.TYPE &&
                                it.parameterTypes.contentEquals(arrayOf(Drawable::class.java, Boolean::class.javaPrimitiveType))
                        }.apply { isAccessible = true }.invoke(row, icon, false)
                        row.setOnClickListener {
                            if (enabled()) runCatching(action).onFailure(reportError)
                        }
                        return row
                    }
                    fun openPage(url: String, params: Map<String, String> = emptyMap()) {
                        val activity = album.context.findBaseActivityOrNull() ?: return
                        val route = requireNotNull(buildRoute.invoke(null, activity, url))
                        params.forEach { (key, value) -> route.call("withParam", key, value) }
                        dismiss.invoke(param.thisObject)
                        route.call("open")
                    }
                    val rows = mutableListOf(menuItem("保存音频", android.R.drawable.ic_media_play) {
                        val activity = album.context.findBaseActivityOrNull()
                        if (activity != null && DouyinAudioSave.save(activity, audio, reportError)) {
                            dismiss.invoke(param.thisObject)
                        }
                    })
                    val data = requireNotNull(music.get(post))
                    val id = (musicId.get(data) as? String)?.takeIf { it.isNotBlank() && it != "0" }
                    if (id != null) {
                        val title = audio.title?.takeIf { it.isNotBlank() } ?: "未命名音乐"
                        rows += menuItem("查看音乐详情：$title", android.R.drawable.ic_menu_info_details) {
                            openPage(Uri.parse("aweme://music/detail").buildUpon().appendPath(id).build().toString())
                        }
                    }
                    val uid = (ownerId.get(data) as? String)?.takeIf { it.isNotBlank() && it != "0" }
                    val secUid = (ownerSecUid.get(data) as? String)?.takeIf { it.isNotBlank() }
                    if (uid != null || secUid != null) {
                        // 歌手署名不一定是所属账号的昵称，主页入口只使用账号信息。
                        val nickname = (ownerName.get(data) as? String)?.takeIf { it.isNotBlank() }
                            ?: uid ?: "未知昵称"
                        rows += menuItem("查看音频账号：$nickname", android.R.drawable.ic_menu_myplaces) {
                            openPage("aweme://user/profile/", buildMap {
                                if (uid != null) put("id", uid)
                                if (secUid != null) put("sec_user_id", secUid)
                            })
                        }
                    }
                    fun insert() {
                        album.post {
                            if (!enabled() || !album.isAttachedToWindow) return@post
                            runCatching {
                                val parent = album.parent as LinearLayout
                                check(parent.orientation == LinearLayout.VERTICAL) { "图文保存菜单不是纵向布局" }
                                rows.forEachIndexed { index, row ->
                                    if (row.parent == null) parent.addView(row, parent.indexOfChild(album) + index + 1,
                                        LinearLayout.LayoutParams(album.layoutParams as LinearLayout.LayoutParams))
                                }
                            }.onFailure(reportError)
                        }
                    }
                    album.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view: View) = insert()
                        override fun onViewDetachedFromWindow(view: View) {
                            // 等父布局结束移除遍历，再清理相邻的配乐行。
                            main.post {
                                if (!album.isAttachedToWindow) rows.forEach { row ->
                                    (row.parent as? ViewGroup)?.removeView(row)
                                }
                            }
                        }
                    })
                    if (album.isAttachedToWindow) insert()
                }.onFailure(reportError)
            }
        }
    }
}
