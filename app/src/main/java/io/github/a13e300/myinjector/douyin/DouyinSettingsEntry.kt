package io.github.a13e300.myinjector.douyin

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.util.Xml
import android.view.View
import android.widget.LinearLayout
import io.github.a13e300.myinjector.DouyinHandler
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookAfter
import org.xmlpull.v1.XmlPullParser

/** 复用原生通用设置行的样式，在同一个分类的首位插入入口。 */
internal object DouyinSettingsEntry {
    private const val ENTRY_TAG = "myinjector_settings"

    fun install(loader: ClassLoader, handler: DouyinHandler) {
        val activityClass = loader.findClass("com.ss.android.ugc.aweme.setting.ui.DouYinSettingNewVersionActivity")
        activityClass.hookAfter("onCreate", Bundle::class.java) { param ->
            runCatching {
                val activity = param.thisObject as Activity
                val root = activity.window.decorView
                if (root.findViewWithTag<View>(ENTRY_TAG) != null) return@runCatching
                val template = requireNotNull(root.findViewWithTag<View>("common_protocol")) {
                    "找不到抖音设置的通用分类"
                }
                val parent = template.parent as LinearLayout
                val layout = activity.call("getLayout") as Int
                val entry = activity.resources.getLayout(layout).use { parser ->
                    // 用原布局的 AttributeSet 保留宿主样式，不固定资源 ID。
                    while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                        if (parser.eventType == XmlPullParser.START_TAG &&
                            (0 until parser.attributeCount).any { index ->
                                // 抖音清空了属性名和命名空间，数字属性 ID 仍然有效。
                                parser.getAttributeNameResource(index) == android.R.attr.id &&
                                    parser.getAttributeResourceValue(index, 0) == template.id
                            }) {
                            return@use template.javaClass.getConstructor(Context::class.java, AttributeSet::class.java)
                                .newInstance(activity, Xml.asAttributeSet(parser)) as View
                        }
                        parser.next()
                    }
                    error("找不到抖音通用设置行的布局属性")
                }
                entry.id = View.generateViewId()
                entry.tag = ENTRY_TAG
                entry.contentDescription = "MyInjector 设置"
                entry.call("setLeftText", "MyInjector 设置")
                entry.setOnClickListener {
                    runCatching { DouyinSettingsDialog(activity, handler).show() }
                        .onFailure { handler.reportError("settings", it) }
                }
                parent.addView(entry, 0, LinearLayout.LayoutParams(template.layoutParams as LinearLayout.LayoutParams))
            }.onFailure { handler.reportError("settings", it) }
        }
    }
}
