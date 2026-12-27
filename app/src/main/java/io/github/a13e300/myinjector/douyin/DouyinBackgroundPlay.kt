package io.github.a13e300.myinjector.douyin

import android.content.pm.ApplicationInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.hookAfter
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Method

/** 放行视频作品的后台播放资格，继续使用原生开关和播放流程。 */
internal object DouyinBackgroundPlay {
    private val readingOriginal = ThreadLocal<Boolean>()

    fun originalAllowed(method: Method, post: Any): Boolean {
        val previous = readingOriginal.get()
        readingOriginal.set(true)
        return try {
            method.invoke(null, post) as Boolean
        } finally {
            if (previous == null) readingOriginal.remove() else readingOriginal.set(previous)
        }
    }

    fun install(loader: ClassLoader, appInfo: ApplicationInfo, enabled: () -> Boolean,
                reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_background_play", 1, appInfo = appInfo).use { creator ->
            val found by lazy { locateDouyinBackgroundPlay(creator.bridge) }
            listOf("enable", "copyright", "video").map { key ->
                creator.create(key) { found.getValue(key) }
            }.also { creator.persist() }
        }
        info.map { DexMethod(it.descriptor).getMethodInstance(loader) }.forEach { method ->
            method.hookAfter { param ->
                if (readingOriginal.get() == true || !enabled() ||
                    param.throwable != null || param.result != false) return@hookAfter
                runCatching {
                    val post = param.args[0] ?: return@runCatching
                    if (post.call("isLive") == true || post.call("isImage") == true ||
                        post.call("isMultiImage") == true || post.call("getVideo") == null) return@runCatching
                    // 多处播放预检查共用这些方法，只改变本次判断，不修改作品状态。
                    param.result = true
                }.onFailure(reportError)
            }
        }
    }
}
