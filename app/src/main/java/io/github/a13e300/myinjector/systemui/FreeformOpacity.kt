package io.github.a13e300.myinjector.systemui

/** 数值只属于本次窗口。贴边保留数值，离开小窗模式则丢弃。 */
internal class FreeformOpacity {
    @Volatile var percent: Int = 100
        set(value) { field = value.coerceIn(10, 100) }
    @Volatile var mode: Int = 0

    fun apply(alpha: Float): Float = if (mode == 0 || mode == 1) alpha * percent / 100f else alpha

    fun onWindowingMode(windowingMode: Int): Boolean {
        if (windowingMode == 5) return true
        percent = 100
        return false
    }
}
