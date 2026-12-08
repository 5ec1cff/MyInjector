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

/** 图文长按菜单中，在保存图片行下面添加保存配乐入口。 */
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
                    val row = newItem.invoke(null, album.context, getParams.invoke(param.thisObject)) as View
                    val title = row.call("getTitleTextView") as TextView
                    title.text = "保存音频"
                    row.contentDescription = title.text
                    val icon = requireNotNull(album.context.getDrawable(android.R.drawable.ic_media_play))
                        .mutate().apply { setTint(title.currentTextColor) }
                    row.javaClass.declaredMethods.single {
                        it.returnType == Void.TYPE &&
                            it.parameterTypes.contentEquals(arrayOf(Drawable::class.java, Boolean::class.javaPrimitiveType))
                    }.apply { isAccessible = true }.invoke(row, icon, false)
                    row.setOnClickListener {
                        if (!enabled()) return@setOnClickListener
                        runCatching {
                            val activity = album.context.findBaseActivityOrNull() ?: return@runCatching
                            if (DouyinAudioSave.save(activity, audio, reportError)) {
                                dismiss.invoke(param.thisObject)
                            }
                        }.onFailure(reportError)
                    }
                    fun insert() {
                        album.post {
                            if (!enabled() || !album.isAttachedToWindow || row.parent != null) return@post
                            runCatching {
                                val parent = album.parent as LinearLayout
                                check(parent.orientation == LinearLayout.VERTICAL) { "图文保存菜单不是纵向布局" }
                                parent.addView(row, parent.indexOfChild(album) + 1,
                                    LinearLayout.LayoutParams(album.layoutParams as LinearLayout.LayoutParams))
                            }.onFailure(reportError)
                        }
                    }
                    album.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(view: View) = insert()
                        override fun onViewDetachedFromWindow(view: View) {
                            // 等父布局结束移除遍历，再清理相邻的音频行。
                            main.post {
                                if (!album.isAttachedToWindow) (row.parent as? ViewGroup)?.removeView(row)
                            }
                        }
                    })
                    if (album.isAttachedToWindow) insert()
                }.onFailure(reportError)
            }
        }
    }
}
