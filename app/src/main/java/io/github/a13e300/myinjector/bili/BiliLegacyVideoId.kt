package io.github.a13e300.myinjector.bili

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.os.Bundle
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.deoptimize
import io.github.a13e300.myinjector.arch.findBaseActivity
import io.github.a13e300.myinjector.arch.hook
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.util.Collections
import java.util.WeakHashMap

internal data class BiliVideoIdText(val av: String, val bv: String) {
    val label: String get() = "$av / $bv"
}

internal class BiliLegacyVideoId(
    private val loader: ClassLoader,
    private val mode: () -> BiliVideoIdMode,
    private val onError: (String, Throwable) -> Unit,
) {
    private val scope = ThreadLocal.withInitial { mutableListOf<Any?>() }
    private val pairs = Collections.synchronizedMap(WeakHashMap<Any, BiliVideoIdText>())

    fun select(av: String?, bv: String?): String? {
        val callback = scope.get()?.lastOrNull() ?: return null
        if (av == null || !av.startsWith("AV") || (av.drop(2).toLongOrNull() ?: 0) <= 0 || bv.isNullOrBlank()) return null
        return BiliVideoIdText(av, bv).also { pairs[callback] = it }.label
    }

    fun install(creator: ObfsTableCreator, hooks: MutableList<Unhook>) {
        val found by lazy { locateBiliLegacyVideoId(creator.bridge) }
        fun info(key: String) = creator.create("videoId.legacy.$key") { found.getValue(key) }
        fun field(key: String) = DexField(info(key).descriptor).getFieldInstance(loader).apply { isAccessible = true }
        val update = DexMethod(info("update").descriptor).getMethodInstance(loader)
        val helper = field("helper")
        val copy = DexMethod(info("copy").descriptor).getMethodInstance(loader)
        val service = field("service")
        val context = field("context")
        update.deoptimize()
        creator.bridge.getMethodData(info("copy").descriptor)!!.callers.forEach {
            DexMethod(it.descriptor).getMethodInstance(loader).deoptimize()
        }
        hooks += update.hook(before = { param ->
            val frames = scope.get()!!
            frames.add(null)
            runCatching {
                val component = param.args[1] ?: return@runCatching
                val callback = helper.get(component)!!
                pairs.remove(callback)
                if (mode() == BiliVideoIdMode.BOTH) frames[frames.lastIndex] = callback
            }.onFailure { onError("读取旧版视频编号", it) }
        }, after = {
            scope.get()?.let { frames ->
                frames.removeAt(frames.lastIndex)
                if (frames.isEmpty()) scope.remove()
            }
        })
        hooks += copy.hookBefore { param ->
            val pair = pairs[param.thisObject]?.takeIf { it.label == param.args[0] } ?: return@hookBefore
            // 编号折叠进简介后仍会走这个回调，不能把两个编号一起写入剪贴板。
            param.result = null
            runCatching {
                val callback = param.thisObject
                val activity = (context.get(service.get(callback)) as Context).findBaseActivity()
                if (activity.isFinishing || activity.isDestroyed) return@runCatching
                val dialog = AlertDialog.Builder(activity).setTitle("复制视频编号")
                    .setItems(arrayOf(pair.av, pair.bv)) { _, index ->
                        runCatching { copy.invoke(callback, if (index == 0) pair.av else pair.bv, true) }
                            .onFailure { onError("复制视频编号", it) }
                    }.setNegativeButton("取消", null).create()
                val lifecycle = object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityDestroyed(destroyed: Activity) { if (destroyed === activity) dialog.dismiss() }
                    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
                    override fun onActivityStarted(activity: Activity) {}
                    override fun onActivityResumed(activity: Activity) {}
                    override fun onActivityPaused(activity: Activity) {}
                    override fun onActivityStopped(activity: Activity) {}
                    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
                }
                dialog.setOnDismissListener { activity.application.unregisterActivityLifecycleCallbacks(lifecycle) }
                activity.application.registerActivityLifecycleCallbacks(lifecycle)
                try { dialog.show() } catch (error: Throwable) {
                    activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
                    throw error
                }
            }.onFailure { onError("选择要复制的视频编号", it) }
        }
    }
}
