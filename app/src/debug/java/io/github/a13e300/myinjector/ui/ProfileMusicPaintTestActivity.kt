package io.github.a13e300.myinjector.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.TextView
import io.github.a13e300.myinjector.telegram.withProfileMusicBackground
import io.github.a13e300.myinjector.telegram.drawProfileListBackground
import io.github.a13e300.myinjector.telegram.withProfileCardPaint
import io.github.a13e300.myinjector.telegram.useProfileListStyle
import io.github.a13e300.myinjector.telegram.syncProfileGalleryPadding

/** 用真实 Android Paint/Canvas 验证背景像素与临时状态恢复，仅存在于 debug。 */
class ProfileMusicPaintTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = checkProfilePaint() + "\n" + checkProfileGalleryPadding(this)
        Log.i("ProfileMusicPaintTest", result)
        setContentView(TextView(this).apply { text = result })
    }
}

internal fun checkProfileGalleryPadding(context: Context): String {
    val gallery = object : View(context) {
        var layouts = 0
        override fun requestLayout() { layouts++; super.requestLayout() }
    }
    gallery.setPadding(1, 2, 3, 74)
    val layouts = gallery.layouts
    syncProfileGalleryPadding(gallery, 74)
    check(gallery.layouts == layouts)
    syncProfileGalleryPadding(gallery, 99) // User info adds a pill after opening the profile.
    check(gallery.paddingBottom == 99 && gallery.layouts > layouts)
    check(gallery.paddingLeft == 1 && gallery.paddingTop == 2 && gallery.paddingRight == 3)
    val updated = gallery.layouts
    syncProfileGalleryPadding(gallery, 99)
    check(gallery.layouts == updated)
    syncProfileGalleryPadding(gallery, 74)
    check(gallery.paddingBottom == 74)
    return "PASS: 胶囊数据晚到时更新头像留白，同一高度不重复请求布局"
}

internal fun checkProfilePaint(): String {
    // The pulled flag clears before the closing animation finishes.
    check(!useProfileListStyle(false, 0f))
    check(useProfileListStyle(true, 0f))
    check(useProfileListStyle(true, 1f))
    check(useProfileListStyle(false, 0.9f))
    check(useProfileListStyle(false, 0.1f))
    check(!useProfileListStyle(false, 0f))
    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint().apply { color = Color.WHITE }
    fun pixel(expanded: Float): Int {
        bitmap.eraseColor(Color.TRANSPARENT)
        withProfileMusicBackground(paint, expanded) { canvas.drawRect(0f, 0f, 8f, 8f, paint) }
        return bitmap.getPixel(4, 4)
    }
    check(pixel(0f) == Color.WHITE)
    check(pixel(0.79f) == Color.WHITE)
    check(pixel(0.8f) == 0x66000000)
    check(pixel(1f) == 0x66000000)
    check(paint.color == Color.WHITE)
    check(pixel(0f) == Color.WHITE) // 展开再收起，白色主题恢复。
    paint.color = Color.rgb(30, 50, 90)
    val dark = paint.color
    check(pixel(1f) == dark)
    paint.color = Color.WHITE // 切换主题后不使用旧的颜色缓存。
    val shader = LinearGradient(0f, 0f, 8f, 8f, Color.WHITE, Color.WHITE, Shader.TileMode.CLAMP)
    paint.shader = shader
    check(pixel(1f) == 0x66000000)
    check(paint.color == Color.WHITE && paint.shader === shader)
    val failure = IllegalStateException("测试绘制异常")
    try {
        withProfileMusicBackground(paint, 1f) { throw failure }
    } catch (actual: IllegalStateException) {
        check(actual === failure)
    }
    check(paint.color == Color.WHITE && paint.shader === shader)
    paint.alpha = 88
    withProfileCardPaint(paint, Color.WHITE) {
        check(paint.color == Color.WHITE && paint.alpha == 255 && paint.shader == null)
        bitmap.eraseColor(Color.TRANSPARENT)
        canvas.drawRect(0f, 0f, 8f, 8f, paint)
        check(bitmap.getPixel(4, 4) == Color.WHITE)
        withProfileCardPaint(paint, Color.DKGRAY) { check(paint.color == Color.DKGRAY) }
        check(paint.color == Color.WHITE)
    }
    check(paint.alpha == 88 && paint.shader === shader)
    try {
        withProfileCardPaint(paint, Color.WHITE) { throw failure }
    } catch (actual: IllegalStateException) { check(actual === failure) }
    check(paint.alpha == 88 && paint.shader === shader)
    withProfileMusicBackground(paint, 1f) {
        withProfileMusicBackground(paint, 1f) { check(paint.color == 0x66000000) }
        check(paint.color == 0x66000000)
    }
    check(paint.alpha == 88 && paint.shader === shader)
    paint.shader = null
    for (color in listOf(Color.rgb(240, 240, 240), Color.rgb(20, 25, 30))) {
        bitmap.eraseColor(Color.BLUE)
        drawProfileListBackground(canvas, paint, color, 8, 8, 3f, 6f)
        check(bitmap.getPixel(4, 2) == Color.BLUE) // 头像区域。
        check(bitmap.getPixel(4, 3) == color)
        check(bitmap.getPixel(4, 5) == color)
        check(bitmap.getPixel(4, 6) == Color.BLUE) // 列表单元格。
    }
    bitmap.eraseColor(Color.BLUE)
    drawProfileListBackground(canvas, paint, Color.RED, 8, 8, -2f, 20f)
    check(bitmap.getPixel(0, 0) == Color.RED && bitmap.getPixel(7, 7) == Color.RED)
    drawProfileListBackground(canvas, paint, Color.GREEN, 8, 8, 7f, 2f)
    check(bitmap.getPixel(4, 4) == Color.RED)
    bitmap.recycle()
    val result = "PASS: 展开／收起过渡、默认卡片覆盖个性配色、画笔与渐变恢复；浅色／深色背景、边界与裁剪"
    return result
}
