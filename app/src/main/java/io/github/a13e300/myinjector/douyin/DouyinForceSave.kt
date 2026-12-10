package io.github.a13e300.myinjector.douyin

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.call
import io.github.a13e300.myinjector.arch.extraField
import io.github.a13e300.myinjector.arch.findClass
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Modifier

/** 只在长按菜单的保存入口放行下载权限，并标出原本不可保存的项目。 */
internal object DouyinForceSave {
    private const val REQUEST_ID = "io.github.a13e300.myinjector.douyin.FORCE_SAVE_REQUEST"
    private class Scope(var awemeId: String? = null, var wasBlocked: Boolean = false)

    fun install(loader: ClassLoader, appInfo: ApplicationInfo,
                enabled: () -> Boolean, reportError: (Throwable) -> Unit) {
        val info = ObfsTableCreator("douyin_force_save", 1, appInfo = appInfo).use { creator ->
            val permission = creator.create("permission") { locateDouyinDownloadPermission(it) }
            val action = creator.create("action") { locateDouyinDownloadAction(it) }
            val download = creator.create("download") { locateDouyinRealDownload(it, action.className) }
            val status = creator.create("status") { locateDouyinDownloadStatusResult(it) }
            val own = creator.create("own") { locateDouyinOwnPost(it) }
            creator.persist()
            listOf(permission, action, download, status, own)
        }
        val permission = DexMethod(info[0].descriptor).getMethodInstance(loader)
        val execute = DexMethod(info[1].descriptor).getMethodInstance(loader)
        val download = DexMethod(info[2].descriptor).getMethodInstance(loader)
        val statusResult = DexMethod(info[3].descriptor).getMethodInstance(loader)
        val own = DexMethod(info[4].descriptor).getMethodInstance(loader)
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

        fun push(scope: Scope) {
            val stack = scopes.get() ?: ArrayDeque<Scope>().also { scopes.set(it) }
            stack.addLast(scope)
        }

        fun enter(instance: Any) {
            val scope = Scope()
            push(scope)
            runCatching {
                if (!enabled()) return@runCatching
                val post = getAweme.invoke(instance) ?: return@runCatching
                if (post.call("isLive") == true) return@runCatching
                val isPhoto = post.call("isImage") == true || post.call("isMultiImage") == true
                if (!isPhoto && post.call("getVideo") == null) return@runCatching
                scope.awemeId = (id.get(post) as? String)?.takeIf { it.isNotEmpty() }
            }.onFailure(reportError)
        }

        fun canSave(post: Any): Boolean {
            if (post.call("isLive") == true) return false
            return (id.get(post) as? String)?.isNotEmpty() == true &&
                (post.call("isImage") == true || post.call("isMultiImage") == true ||
                    post.call("getVideo") != null)
        }

        val checkVisibility = DouyinSaveMenu.install(loader, module, ::canSave,
            { post -> own.invoke(null, post) == true }, enabled, reportError)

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
            runCatching {
                if (enabled()) checkVisibility(param.thisObject)
            }.onFailure(reportError)
            enter(param.thisObject)
        }, after = { param ->
            val scope = leave() ?: return@hook
            if (scope.awemeId == null || (!scope.wasBlocked && !DouyinSaveMenu.wasForced(param.thisObject))) return@hook
            val view = param.result as? View ?: return@hook
            runCatching {
                val title = view.call("getTitleTextView") as TextView
                title.text = "${title.text}（强制）"
                view.contentDescription = title.text
            }.onFailure(reportError)
        })
        // 原生执行动作还会再次检查同一权限，点击期间也只放行当前作品。
        click.hook(before = { param -> enter(param.thisObject) }, after = { leave() })

        val actionPost = execute.declaringClass.declaredFields.single { it.type == awemeClass }
            .apply { isAccessible = true }
        execute.hookBefore { param ->
            val target = scopes.get()?.lastOrNull()?.awemeId ?: return@hookBefore
            runCatching {
                val post = actionPost.get(param.thisObject) ?: return@runCatching
                if (id.get(post) != target) return@runCatching
                var requestId by extraField<String?>(param.thisObject, REQUEST_ID, null)
                requestId = target
            }.onFailure(reportError)
        }

        // 存储授权可能异步返回，将请求标记随 DownloadAction 传到真正开始下载的过程。
        download.hook(before = { param ->
            val scope = Scope()
            push(scope)
            runCatching {
                if (!enabled()) return@runCatching
                val requestId by extraField<String?>(param.thisObject, REQUEST_ID, null)
                val post = actionPost.get(param.thisObject) ?: return@runCatching
                if (requestId != null && id.get(post) == requestId) scope.awemeId = requestId
            }.onFailure(reportError)
        }, after = { leave() })

        val resultConstructor = statusResult.declaringClass.declaredConstructors.single()
        val continuationClass = resultConstructor.parameterTypes[1]
        val continuation = statusResult.declaringClass.declaredFields.single {
            it.type.isAssignableFrom(continuationClass)
        }.apply { isAccessible = true }
        val statusPost = continuationClass.declaredFields.single { it.type == awemeClass }
            .apply { isAccessible = true }
        val resume = continuationClass.declaredMethods.single {
            it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
        }.apply { isAccessible = true }
        resultConstructor.hookAfter { param ->
            val target = scopes.get()?.lastOrNull()?.awemeId ?: return@hookAfter
            runCatching {
                val callback = continuation.get(param.thisObject)
                val post = statusPost.get(callback) ?: return@runCatching
                if (id.get(post) != target) return@runCatching
                var requestId by extraField<String?>(param.thisObject, REQUEST_ID, null)
                requestId = target
            }.onFailure(reportError)
        }

        val responseClass = loader.findClass(
            "com.ss.android.ugc.aweme.feed.share.video.SharePrivacyVideoApi\$PrivacyVideoResponse")
        val responseStatus = responseClass.getDeclaredField("status").apply { isAccessible = true }
        val responseMessage = responseClass.getDeclaredField("msg").apply { isAccessible = true }
        val getVideo = awemeClass.getDeclaredMethod("getVideo")
        val play = getVideo.returnType.declaredFields.single { field ->
            field.declaredAnnotations.any { annotation ->
                annotation.annotationClass.java.name == "com.google.gson.annotations.SerializedName" &&
                    annotation.annotationClass.java.getMethod("value").invoke(annotation) == "play_addr"
            }
        }.apply { isAccessible = true }
        statusResult.hookBefore { param ->
            if (!enabled()) return@hookBefore
            val target by extraField<String?>(param.thisObject, REQUEST_ID, null)
            if (target == null) return@hookBefore
            runCatching {
                val response = param.args[0] ?: return@runCatching
                if (responseStatus.getInt(response) == 0) return@runCatching
                val message = responseMessage.get(response) as? String ?: return@runCatching
                // 只放行作者关闭下载的提示，删除、私密等其他失败仍交给原生处理。
                if (!message.contains("作者已关闭下载功能")) return@runCatching
                val callback = continuation.get(param.thisObject)
                val post = statusPost.get(callback) ?: return@runCatching
                if (id.get(post) != target) return@runCatching
                val video = getVideo.invoke(post) ?: return@runCatching
                val source = play.get(video) ?: return@runCatching
                if ((source.call("getUrlList") as? List<*>).isNullOrEmpty()) return@runCatching
                // 继续原生下载分支，不修改接口响应或作品数据。
                resume.invoke(callback, true)
                param.result = null
            }.onFailure(reportError)
        }
    }
}
