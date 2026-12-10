package io.github.a13e300.myinjector.douyin

import android.view.View
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import java.lang.reflect.Modifier

/** 在原生菜单生成期间补齐下载项，交给原生框架绑定和处理点击。 */
internal object DouyinSaveMenu {
    private const val FORCED = "io.github.a13e300.myinjector.douyin.FORCED_SAVE_MENU"

    fun wasForced(instance: Any): Boolean {
        val forced by extraField(instance, FORCED, false)
        return forced
    }

    private fun markForced(instance: Any) {
        var forced by extraField(instance, FORCED, false)
        forced = true
    }

    fun install(loader: ClassLoader, download: Class<*>, canSave: (Any) -> Boolean,
                isOwn: (Any) -> Boolean, enabled: () -> Boolean,
                reportError: (Throwable) -> Unit): (Any) -> Unit {
        val base = requireNotNull(download.superclass)
        val paramsClass = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.model.LongPressPanelParams")
        val awemeClass = loader.findClass("com.ss.android.ugc.aweme.feed.model.Aweme")
        val post = paramsClass.declaredFields.single { it.type == awemeClass }.apply { isAccessible = true }
        val getParams = base.declaredMethods.single { it.parameterCount == 0 && it.returnType == paramsClass }
        val children = base.declaredMethods.single {
            !Modifier.isFinal(it.modifiers) && it.parameterCount == 0 && it.returnType == List::class.java
        }
        val itemClass = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.panelconfig.api.LPPModuleItemStruct")
        val item = base.declaredFields.single { it.type == itemClass }.apply { isAccessible = true }
        val visibility = base.declaredMethods.single { it.name == "visibility" }

        visibility.hookAfter { param ->
            if (!enabled() || param.throwable != null || !download.isInstance(param.thisObject)) return@hookAfter
            runCatching {
                val data = post.get(getParams.invoke(param.thisObject)) ?: return@runCatching
                if (!canSave(data)) return@runCatching
                if (param.result != View.VISIBLE || item.get(param.thisObject)?.let(::wasForced) == true) {
                    markForced(param.thisObject)
                }
                param.result = View.VISIBLE
            }.onFailure(reportError)
        }

        // 本地菜单只包含保存自己作品的模块，搜索等场景也会走这条路径。
        val ownSave = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.LPPSaveVideoModule")
        val newDownload = download.getDeclaredConstructor()
        listOf("business.LongPressPanelFeedbackControlModule",
            "business.preview_card.LPPPreviewFeedbackControlModule").forEach { name ->
            val group = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.$name")
            group.getDeclaredMethod(children.name).hookAfter { param ->
                if (!enabled() || param.throwable != null) return@hookAfter
                runCatching {
                    val data = post.get(getParams.invoke(param.thisObject)) ?: return@runCatching
                    if (!canSave(data) || isOwn(data)) return@runCatching
                    val modules = (param.result as? List<*>)?.toMutableList() ?: return@runCatching
                    if (modules.any { download.isInstance(it) }) return@runCatching
                    val added = newDownload.newInstance().also(::markForced)
                    val index = modules.indexOfFirst { ownSave.isInstance(it) }
                    if (index >= 0) modules[index] = added else modules.add(0, added)
                    // 原生随后通过菜单上下文递归绑定作品、环境和面板，不复制已初始化模块。
                    param.result = modules
                }.onFailure(reportError)
            }
        }

        // 配置菜单复制当前组后补入下载项，不改写服务端配置或其他菜单的数据。
        val groupClass = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.panelconfig.api.LPPModuleStruct")
        val groupId = groupClass.getDeclaredField("moduleId").apply { isAccessible = true }
        val groupType = groupClass.getDeclaredField("moduleType").apply { isAccessible = true }
        val groupItems = groupClass.getDeclaredField("moduleItems").apply { isAccessible = true }
        val itemId = itemClass.getDeclaredField("itemId").apply { isAccessible = true }
        val copyGroup = groupClass.declaredMethods.single {
            Modifier.isStatic(it.modifiers) && it.returnType == groupClass &&
                it.parameterTypes.contentEquals(arrayOf(groupClass))
        }
        val homepage = loader.findClass("com.ss.android.ugc.aweme.feed.long_press_panel.modules.LongPressPanelConfigHomepageModule")
        homepage.declaredConstructors.single {
            it.parameterCount == 4 && it.parameterTypes[2] == paramsClass &&
                it.parameterTypes[3] == List::class.java
        }.hookBefore { param ->
            if (!enabled()) return@hookBefore
            runCatching {
                val data = post.get(param.args[2]) ?: return@runCatching
                if (!canSave(data) || isOwn(data)) return@runCatching
                val groups = (param.args[3] as List<*>).toMutableList()
                if (groups.any { group ->
                    (groupItems.get(group) as? List<*>)?.any { itemId.get(it) == "download" } == true &&
                        groupType.get(group) in listOf("normal", "debug")
                }) return@runCatching
                val added = itemClass.getDeclaredConstructor().newInstance().also {
                    itemId.set(it, "download")
                    markForced(it)
                }
                val index = groups.indexOfFirst {
                    groupId.get(it) != "interactive" && groupType.get(it) in listOf("normal", "debug")
                }
                if (index >= 0) {
                    val original = groups[index]
                    val copy = copyGroup.invoke(null, original)
                    groupItems.set(copy, (groupItems.get(original) as? List<*>).orEmpty() + added)
                    groups[index] = copy
                } else {
                    val group = groupClass.getDeclaredConstructor().newInstance()
                    groupId.set(group, "feedback_control")
                    groupType.set(group, "normal")
                    groupItems.set(group, listOf(added))
                    groups.add(group)
                }
                param.args[3] = groups
            }.onFailure(reportError)
        }
        // 创建标题前检查可见性，避免框架先创建视图、后检查隐藏状态时漏掉强制标记。
        return { instance ->
            visibility.invoke(instance, getParams.invoke(instance))
            Unit
        }
    }
}
