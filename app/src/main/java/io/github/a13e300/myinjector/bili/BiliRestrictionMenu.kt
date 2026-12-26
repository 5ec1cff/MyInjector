package io.github.a13e300.myinjector.bili

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.a13e300.myinjector.arch.ObfsInfo
import io.github.a13e300.myinjector.arch.ObfsTableCreator
import io.github.a13e300.myinjector.arch.findBaseActivity
import io.github.a13e300.myinjector.arch.hookAfter
import io.github.a13e300.myinjector.arch.hookBefore
import io.github.a13e300.myinjector.bridge.Unhook
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/** Theseus2 的普通视频和番剧分别持有分享回调，番剧部分方法继承接口默认实现。 */
internal class BiliRestrictionMenu(
    private val loader: ClassLoader,
    private val members: Map<String, ObfsInfo>,
    private val dialog: BiliRestrictionDialog,
    private val enabled: () -> Boolean,
    private val onError: (String, Throwable) -> Unit,
) {
    private fun field(info: ObfsInfo) = DexField(info.descriptor).getFieldInstance(loader).apply { isAccessible = true }
    private fun method(key: String) = DexMethod(members.getValue(key).descriptor).getMethodInstance(loader)
    private val target = field(members.getValue("target"))
    private val channelItems = field(members.getValue("channelItems"))
    private val constructor = DexMethod(members.getValue("itemConstructor").descriptor).getConstructorInstance(loader)
    private val imageBitmap = loader.loadClass("androidx.compose.ui.graphics.AndroidImageBitmap_androidKt")
        .getMethod("asImageBitmap", Bitmap::class.java)
    private val localContext = loader.loadClass("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt")
        .getMethod("getLocalContext").invoke(null)
    private val getLocal = loader.loadClass("kntr.common.trio.vertex.VertexContext").methods.single {
        it.name == "getCompositionLocal"
    }
    private val flowValue = loader.loadClass("kotlinx.coroutines.flow.StateFlow").getMethod("getValue")
    private data class Menu(val activity: WeakReference<Activity>, val target: BiliPlayTarget)

    fun install(creator: ObfsTableCreator, hooks: MutableList<Unhook>) {
        val found by lazy { locateBiliRestrictionMenu(creator.bridge) }
        fun member(key: String) = field(creator.create("restrictionMenu.$key") { found.getValue(key) })
        val aid = member("aid")
        val cid = member("cid")
        for (kind in listOf("ugc", "ogv")) runCatching {
            val owner = member("$kind.owner")
            val archive = member("$kind.archive")
            val context = member("$kind.context")
            val callback = owner.declaringClass
            val menuMethod = callback.getMethod(method("menu").name, List::class.java)
            val clickMethod = callback.getMethod(method("click").name, target.declaringClass)
            val dismissMethod = callback.getMethod(method("dismiss").name)
            val menus = Collections.synchronizedMap(WeakHashMap<Any, Menu>())
            val pending = Collections.synchronizedMap(WeakHashMap<Any, Menu>())
            hooks += menuMethod.hookAfter { param ->
                if (!enabled() || !callback.isInstance(param.thisObject) || param.throwable != null) return@hookAfter
                runCatching {
                    val page = owner.get(param.thisObject)!!
                    val activity = (getLocal.invoke(context.get(page), localContext) as Context).findBaseActivity()
                    val video = archive.get(page)!!
                    val snapshot = Menu(WeakReference(activity), BiliPlayTarget(
                        flowValue.invoke(aid.get(video)) as Long, flowValue.invoke(cid.get(video)) as Long))
                    val args = arrayOfNulls<Any>(constructor.parameterCount).apply {
                        this[0] = TARGET
                        this[1] = "查看播放限制"
                        this[2] = icon(activity)
                    }
                    val item = constructor.newInstance(*args)
                    @Suppress("UNCHECKED_CAST")
                    val rows = (param.result as List<List<Any>>).map { row ->
                        row.filterNot { target.get(it) == TARGET }
                    }.toMutableList()
                    while (rows.size < 2) rows.add(emptyList())
                    // 保留字幕等已有按钮的相对顺序，把入口放在操作区首部。
                    rows[1] = listOf(item) + rows[1]
                    menus[param.thisObject] = snapshot
                    param.result = rows
                }.onFailure { onError("插入播放限制按钮/$kind", it) }
            }
            hooks += clickMethod.hookBefore { param ->
                if (!callback.isInstance(param.thisObject)) return@hookBefore
                runCatching {
                    if (target.get(param.args[0]) != TARGET) return@runCatching
                    param.result = true
                    menus[param.thisObject]?.let { pending[param.thisObject] = it }
                }.onFailure { onError("点击播放限制按钮/$kind", it) }
            }
            hooks += dismissMethod.hookAfter { param ->
                if (!callback.isInstance(param.thisObject)) return@hookAfter
                val snapshot = pending.remove(param.thisObject) ?: return@hookAfter
                snapshot.activity.get()?.let { activity -> activity.window.decorView.post {
                    runCatching { dialog.show(activity, snapshot.target) }
                        .onFailure { onError("显示播放限制/$kind", it) }
                } }
            }
        }.onFailure { onError("安装播放限制菜单/$kind", it) }
        hooks += method("filter").hookBefore { param ->
            runCatching {
                @Suppress("UNCHECKED_CAST")
                val rows = channelItems.get(param.args[0]) as List<List<Any>>
                if (rows.flatten().any { target.get(it) == TARGET }) {
                    param.args[1] = ((param.args[1] as List<*>) + TARGET).distinct()
                }
            }.onFailure { onError("保留播放限制渠道", it) }
        }
    }

    private fun icon(activity: Activity): Any {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES) Color.WHITE else Color.rgb(45, 45, 45)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        Canvas(bitmap).apply {
            drawCircle(48f, 48f, 28f, paint)
            paint.style = Paint.Style.FILL
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 42f
            paint.isFakeBoldText = true
            drawText("i", 48f, 63f, paint)
        }
        return imageBitmap.invoke(null, bitmap)!!
    }

    companion object {
        private const val TARGET = "MYINJECTOR_VIEW_PLAY_RESTRICTIONS"
    }
}
