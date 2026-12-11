package io.github.a13e300.myinjector.telegram

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

internal fun useProfileListStyle(pulledDown: Boolean, expandProgress: Float): Boolean =
    pulledDown || expandProgress > 0f

internal fun syncProfileGalleryPadding(gallery: View, actionsHeight: Int) {
    if (gallery.paddingBottom != actionsHeight) {
        gallery.setPadding(gallery.paddingLeft, gallery.paddingTop, gallery.paddingRight, actionsHeight)
    }
}

internal inline fun <T> withProfileCardPaint(paint: Paint, color: Int, draw: () -> T): T {
    val previous = Paint(paint)
    paint.shader = null
    paint.color = color
    return try { draw() } finally { paint.set(previous) }
}

internal fun drawProfileListBackground(
    canvas: Canvas, paint: Paint, color: Int, width: Int, height: Int, actionsTop: Float, headerBottom: Float
) {
    val top = actionsTop.coerceAtLeast(0f)
    val bottom = headerBottom.coerceAtMost(height.toFloat())
    if (top >= bottom) return
    paint.color = color
    canvas.drawRect(0f, top, width.toFloat(), bottom, paint)
}
