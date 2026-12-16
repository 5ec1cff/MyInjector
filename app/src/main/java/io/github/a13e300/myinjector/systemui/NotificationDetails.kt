package io.github.a13e300.myinjector.systemui

internal enum class DetailIcon { CHANNEL, APP, PACKAGE, ID, PROCESS, TIME, COPY, COPY_ALL }

internal data class NotificationDetailField(
    val name: String,
    val value: String,
    val icon: DetailIcon,
    val lines: Int = 1,
)

internal data class NotificationDetails(
    val channelId: String?,
    val channelName: String?,
    val packageName: String,
    val realPackageName: String,
    val opPackage: String?,
    val id: Int,
    val initialPid: Int?,
    val postTime: Long,
) {
    fun fields(formatTime: (Long) -> String): List<NotificationDetailField> = buildList {
        add(NotificationDetailField("channelId", channelId ?: "null", DetailIcon.CHANNEL))
        channelName?.let { add(NotificationDetailField("channel", it, DetailIcon.CHANNEL)) }
        add(NotificationDetailField("pkg", packageName, DetailIcon.APP))
        if (realPackageName != packageName) {
            add(NotificationDetailField("realPkg", realPackageName, DetailIcon.PACKAGE))
        }
        if (opPackage != null && opPackage != packageName) {
            add(NotificationDetailField("opPkg", opPackage, DetailIcon.PACKAGE))
        }
        add(NotificationDetailField("id", id.toString(), DetailIcon.ID))
        add(NotificationDetailField("initialPid", initialPid?.toString() ?: "—", DetailIcon.PROCESS))
        add(NotificationDetailField("time", "$postTime\n${formatTime(postTime)}", DetailIcon.TIME, 2))
    }
}

internal fun copyAllNotificationDetails(fields: List<NotificationDetailField>) =
    fields.joinToString("\n") { "${it.name}: ${it.value}" }
