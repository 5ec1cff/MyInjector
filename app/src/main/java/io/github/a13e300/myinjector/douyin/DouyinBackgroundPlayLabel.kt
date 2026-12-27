package io.github.a13e300.myinjector.douyin

import android.content.pm.ApplicationInfo
import android.text.SpannableStringBuilder
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import org.luckypray.dexkit.wrap.DexMethod

/** 在原生作者声明栏显示原始后台播放资格，保留声明内容和点击行为。 */
internal object DouyinBackgroundPlayLabel {
    private const val ORIGINAL_TEXT = "io.github.a13e300.myinjector.douyin.BG_PLAY_ORIGINAL_TEXT"

    fun install(loader: ClassLoader, appInfo: ApplicationInfo, enabled: () -> Boolean,
                reportError: (Throwable) -> Unit) {
        val check = ObfsTableCreator("douyin_background_play", 1, appInfo = appInfo).use { creator ->
            creator.create("enable") { locateDouyinBackgroundPlay(it).getValue("enable") }
                .also { creator.persist() }
        }.let { DexMethod(it.descriptor).getMethodInstance(loader) }
        val info = ObfsTableCreator("douyin_background_play_label", 1, appInfo = appInfo).use { creator ->
            val found by lazy { locateDouyinBackgroundPlayLabel(creator.bridge) }
            listOf("presenter", "component", "finish", "reset", "visible").associateWith { key ->
                creator.create(key) { found.getValue(key) }
            }.also { creator.persist() }
        }.mapValues { (_, value) -> DexMethod(value.descriptor).getMethodInstance(loader) }
        val bindingDepth = ThreadLocal<Int>()

        fun isVideo(post: Any): Boolean = post.call("isLive") != true &&
            post.call("isImage") != true && post.call("isMultiImage") != true && post.call("getVideo") != null

        listOf("presenter", "component").forEach { key ->
            info.getValue(key).hook(before = {
                bindingDepth.set((bindingDepth.get() ?: 0) + 1)
            }, after = {
                val depth = (bindingDepth.get() ?: 1) - 1
                if (depth == 0) bindingDepth.remove() else bindingDepth.set(depth)
            })
        }

        // 只恢复组件的显示资格，绑定期间保留原生判断，避免覆盖原声明或隐藏原因。
        info.getValue("visible").hookAfter { param ->
            if (!enabled() || bindingDepth.get() != null || param.throwable != null || param.result != false) return@hookAfter
            runCatching {
                val post = param.args[0]?.call("getAweme") ?: return@runCatching
                if (isVideo(post)) param.result = true
            }.onFailure(reportError)
        }

        info.getValue("reset").hookAfter { param ->
            if (param.throwable != null) return@hookAfter
            runCatching {
                val row = param.args[0] as LinearLayout
                var original by extraField<CharSequence?>(row, ORIGINAL_TEXT, null)
                if (original != null) {
                    requireNotNull(findText(row)) { "作者声明栏缺少文本视图" }.text = original
                    original = null
                }
                if (enabled() && bindingDepth.get() != null) {
                    // 没有声明的作品不会重新设置文本，先清理上一条视频复用的内容。
                    requireNotNull(findText(row)) { "作者声明栏缺少文本视图" }.text = ""
                }
            }.onFailure(reportError)
        }

        info.getValue("finish").hookAfter { param ->
            if (!enabled() || bindingDepth.get() == null || param.throwable != null) return@hookAfter
            runCatching {
                val post = param.args[0] ?: return@runCatching
                if (!isVideo(post)) return@runCatching
                val row = param.args[2] as LinearLayout
                val text = requireNotNull(findText(row)) { "作者声明栏缺少文本视图" }
                var original by extraField<CharSequence?>(row, ORIGINAL_TEXT, null)
                val declaration = original ?: text.text
                val status = if (DouyinBackgroundPlay.originalAllowed(check, post)) "可后台播放" else "不可后台播放"
                original = declaration
                val nativeMaxLines = text.maxLines.coerceAtLeast(1)
                text.text = SpannableStringBuilder(status).apply {
                    if (!declaration.isNullOrEmpty()) append('\n').append(declaration)
                }
                text.setSingleLine(false)
                text.maxLines = if (nativeMaxLines == Int.MAX_VALUE) nativeMaxLines else nativeMaxLines + 1
                row.visibility = View.VISIBLE
            }.onFailure(reportError)
        }
    }

    private fun findText(view: View): TextView? {
        if (view is TextView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findText(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
