package io.github.a13e300.myinjector.systemui

import kotlin.math.max
import kotlin.math.min

internal data class DetailBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

internal data class NotificationDetailPlacement(
    val left: Int, val top: Int, val width: Int, val height: Int, val above: Boolean,
)

/** 下方空间从原通知菜单之后算起，卡片高度最多占用所选侧的空白。 */
internal fun placeNotificationDetails(
    viewport: DetailBounds,
    notification: DetailBounds,
    menuBottom: Int,
    naturalHeight: Int,
    gap: Int,
): NotificationDetailPlacement? {
    val width = min(viewport.width, notification.width)
    if (width <= 0 || viewport.height <= 0 || naturalHeight <= 0) return null
    val spaceAbove = max(0, notification.top - gap - viewport.top)
    val belowTop = max(notification.bottom, menuBottom) + gap
    val spaceBelow = max(0, viewport.bottom - belowTop)
    val above = spaceAbove > spaceBelow
    val height = min(naturalHeight, if (above) spaceAbove else spaceBelow)
    if (height <= 0) return null
    val left = (notification.left + (notification.width - width) / 2)
        .coerceIn(viewport.left, viewport.right - width)
    val top = if (above) notification.top - gap - height else belowTop
    return NotificationDetailPlacement(left, top, width, height, above)
}
