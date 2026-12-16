package io.github.a13e300.myinjector.systemui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import io.github.a13e300.myinjector.arch.*

/** 交给系统的材质绑定器处理模糊、玻璃和材质状态变化。 */
@SuppressLint("DiscouragedApi")
internal class NotificationDetailStyle(
    originalContext: Context,
    classLoader: ClassLoader,
    private val materialState: Any,
) {
    val context = if (materialState.call("isGlassMaterialType") == true) {
        classLoader.findClass(
            "com.android.systemui.statusbar.notification.style.domain.NotificationContextRepository\$Companion",
        ).callS("createDarkContext", originalContext) as Context
    } else originalContext

    private val dialogBinder = classLoader.findClass(
        "com.android.systemui.statusbar.notification.style.view.ModalDialogViewBinder",
    )
    private val menuBinder = classLoader.findClass(
        "com.android.systemui.statusbar.notification.style.view.NotificationMenuViewBinder",
    )
    private val menuItem = classLoader.findClass(
        "com.android.systemui.statusbar.notification.row.MiuiNotificationMenuRow\$MiuiNotificationMenuItem",
    )
    private val menuType = classLoader.findClass("com.miui.systemui.material.NotificationViewType")
        .getObjS("ModalMenu")!!

    fun bindBody(view: View) {
        val radius = context.resources.getDimension(resource("notification_item_bg_radius", "dimen"))
        // The glass effect clears the background, so its outline must not depend on that drawable.
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        view.clipToOutline = true
        dialogBinder.callS("bind", view, materialState)
    }

    fun createAction(): View {
        val item = menuItem.newInst(context, resource("miui_notification_menu_more_setting", "string"),
            null, resource("miui_notification_menu_ic_more_setting", "drawable"))
        menuBinder.callS("bind", item, menuType, materialState)
        return item.call("getMenuView") as View
    }

    private fun resource(name: String, type: String): Int =
        context.resources.getIdentifier(name, type, "com.android.systemui").also {
            check(it != 0) { "notification detail resource missing: $type/$name" }
        }
}
