package io.github.a13e300.myinjector.douyin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Modifier

/** 只在长按菜单的保存入口放行下载权限，并标出原本不可保存的项目。 */
internal object DouyinForceSave {
    private class Scope(var awemeId: String? = null, var wasBlocked: Boolean = false)

    fun install(loader: ClassLoader, appInfo: ApplicationInfo,
                enabled: () -> Boolean, reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_force_save", 1, appInfo = appInfo).use { creator ->
            creator.create("permission") { locateDouyinDownloadPermission(it) }.also { creator.persist() }
        }
        val permission = DexMethod(info.descriptor).getMethodInstance(loader)
        val resultClass = permission.returnType
        val state = resultClass.declaredFields.single { it.type.isEnum }.apply { isAccessible = true }
        val normal = requireNotNull(state.type.enumConstants).single { (it as Enum<*>).name == "NORMAL" }
        val reason = resultClass.declaredFields.single {
            !Modifier.isStatic(it.modifiers) && it != state
        }.apply { isAccessible = true }
        val awemeClass = permission.parameterTypes.single()
        val id = awemeClass.getDeclaredField("aid").apply { isAccessible = true }
        val module = loader.findClass(
            "com.ss.android.ugc.aweme.feed.long_press_panel.modules.business.homepage.LppDownloadModule")
        val getAweme = requireNotNull(module.superclass).declaredMethods.single {
            it.parameterCount == 0 && it.returnType == awemeClass
        }.apply { isAccessible = true }
        val createView = module.declaredMethods.single {
            it.returnType == View::class.java &&
                it.parameterTypes.contentEquals(arrayOf(Context::class.java, ViewGroup::class.java))
        }
        val click = module.declaredMethods.single {
            it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(View::class.java))
        }
        val scopes = ThreadLocal<ArrayDeque<Scope>>()

        fun enter(instance: Any) {
            val scope = Scope()
            val stack = scopes.get() ?: ArrayDeque<Scope>().also { scopes.set(it) }
            stack.addLast(scope)
            runCatching {
                if (!enabled()) return@runCatching
                val post = getAweme.invoke(instance) ?: return@runCatching
                if (post.call("isLive") == true) return@runCatching
                val isPhoto = post.call("isImage") == true || post.call("isMultiImage") == true
                if (!isPhoto && post.call("getVideo") == null) return@runCatching
                scope.awemeId = (id.get(post) as? String)?.takeIf { it.isNotEmpty() }
            }.onFailure(reportError)
        }

        fun leave(): Scope? {
            val stack = scopes.get() ?: return null
            val scope = stack.removeLast()
            if (stack.isEmpty()) scopes.remove()
            return scope
        }

        permission.hookAfter { param ->
            val scope = scopes.get()?.lastOrNull() ?: return@hookAfter
            val target = scope.awemeId ?: return@hookAfter
            runCatching {
                if (id.get(param.args[0]) != target) return@runCatching
                val result = param.result ?: return@runCatching
                if ((state.get(result) as Enum<*>).name == "NORMAL") return@runCatching
                scope.wasBlocked = true
                // 原生每次检查都创建新结果，41.4 的构造函数已被内联。
                state.set(result, normal)
                reason.set(result, null)
            }.onFailure(reportError)
        }

        createView.hook(before = { param ->
            enter(param.thisObject)
        }, after = { param ->
            val scope = leave() ?: return@hook
            if (!scope.wasBlocked) return@hook
            val view = param.result as? View ?: return@hook
            runCatching {
                val title = view.call("getTitleTextView") as TextView
                title.text = "${title.text}（强制）"
                view.contentDescription = title.text
            }.onFailure(reportError)
        })
        // 原生执行动作还会再次检查同一权限，点击期间也只放行当前作品。
        click.hook(before = { param -> enter(param.thisObject) }, after = { leave() })
    }
}
