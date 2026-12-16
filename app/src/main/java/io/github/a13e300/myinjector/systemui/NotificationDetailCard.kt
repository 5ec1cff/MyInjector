package io.github.a13e300.myinjector.systemui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** 复用 WLAN 详情行和通知菜单按钮，列表单独滚动，底部操作保持可见。 */
@SuppressLint("DiscouragedApi")
internal class NotificationDetailCard(
    private val style: NotificationDetailStyle,
    fields: List<NotificationDetailField>,
    openChannel: () -> Unit,
) : LinearLayout(style.context) {
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val actions = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    private val headerHeight = dp(48)
    private val contentColor = context.getColor(resource("qs_detail_title_text_color", "color"))

    init {
        orientation = VERTICAL
        body.setBackgroundResource(resource("qs_detail_bg", "drawable"))
        body.clipToOutline = true
        body.isClickable = true
        val title = TextView(context).apply {
            text = "通知详情"
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), 0, dp(22), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_PX,
                resources.getDimension(resource("qs_detail_header_text_size", "dimen")))
            setTextColor(contentColor)
            isAccessibilityHeading = true
        }
        body.addView(title, LayoutParams(LayoutParams.MATCH_PARENT, headerHeight))
        rows.setPadding(0, 0, 0, dp(8))
        fields.forEach { field -> rows.addView(fieldRow(field)) }
        val scroll = ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            clipToPadding = false
            addView(rows, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        body.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        actions.addView(action("复制全部", DetailIcon.COPY_ALL) {
            copy("通知详情", copyAllNotificationDetails(fields))
        }, LayoutParams(dp(100), LayoutParams.WRAP_CONTENT))
        actions.addView(action("通知渠道", null, openChannel), LayoutParams(dp(100), LayoutParams.WRAP_CONTENT))
        addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        style.bindBody(body)
    }

    fun naturalHeight(width: Int): Int {
        val widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val freeHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        rows.measure(widthSpec, freeHeight)
        actions.measure(widthSpec, freeHeight)
        return headerHeight + rows.measuredHeight + dp(12) + actions.measuredHeight
    }

    private fun fieldRow(field: NotificationDetailField): View {
        val row = LayoutInflater.from(context).inflate(resource("qs_detail_item_selectable", "layout"), rows, false)
        val title = row.findViewById<TextView>(android.R.id.title)
        val value = row.findViewById<TextView>(android.R.id.summary)
        val textContainer = title.parent as ViewGroup
        for (i in 0 until textContainer.childCount) {
            val child = textContainer.getChildAt(i)
            if (child !== title && child !== value) child.visibility = GONE
        }
        row.isClickable = false
        row.isFocusable = false
        title.text = field.name
        title.setTextColor(contentColor)
        value.text = field.value
        value.setTextColor(contentColor)
        value.visibility = VISIBLE
        value.setSingleLine(field.lines == 1)
        value.maxLines = field.lines
        value.ellipsize = TextUtils.TruncateAt.END
        row.findViewById<ImageView>(android.R.id.icon).apply {
            imageTintList = null
            setImageDrawable(DetailIconDrawable(field.icon, contentColor, dp(24)))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.findViewById<ImageView>(android.R.id.icon2).apply {
            layoutParams = layoutParams.apply { width = dp(44); height = dp(44) }
            setPadding(dp(11), dp(11), dp(11), dp(11))
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            setImageDrawable(DetailIconDrawable(DetailIcon.COPY, contentColor, dp(22)))
            background = RippleDrawable(ColorStateList.valueOf(0x22808080), null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
            contentDescription = "复制 ${field.name}"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            setOnClickListener { copy(field.name, field.value) }
        }
        return row
    }

    private fun action(title: String, icon: DetailIcon?, click: () -> Unit): View {
        val view = style.createAction()
        val label = view.findViewById<TextView>(resource("modal_menu_title", "id"))
        label.text = title
        val image = view.findViewById<ImageView>(resource("modal_menu_icon", "id"))
        if (icon != null) {
            image.setImageDrawable(DetailIconDrawable(icon, label.currentTextColor, dp(24)))
        }
        image.contentDescription = title
        image.isFocusable = true
        image.setOnClickListener { click() }
        return view
    }

    private fun copy(name: String, value: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(name, value))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun resource(name: String, type: String): Int =
        resources.getIdentifier(name, type, "com.android.systemui").also {
            check(it != 0) { "notification detail resource missing: $type/$name" }
        }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
}

private class DetailIconDrawable(
    private val icon: DetailIcon,
    color: Int,
    private val size: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        when (icon) {
            DetailIcon.CHANNEL -> {
                canvas.drawRoundRect(3f, 4f, 21f, 18f, 3f, 3f, paint)
                line(canvas, 7f, 9f, 17f, 9f)
                line(canvas, 7f, 13f, 14f, 13f)
                path(canvas, 7f to 18f, 7f to 21f, 11f to 18f)
            }
            DetailIcon.APP -> {
                for (x in listOf(3f, 14f)) for (y in listOf(3f, 14f)) {
                    canvas.drawRoundRect(x, y, x + 7f, y + 7f, 1.5f, 1.5f, paint)
                }
            }
            DetailIcon.PACKAGE -> {
                path(canvas, 3f to 7f, 12f to 3f, 21f to 7f, 21f to 17f, 12f to 21f, 3f to 17f, 3f to 7f, 12f to 11f, 21f to 7f)
                line(canvas, 12f, 11f, 12f, 21f)
                line(canvas, 7.5f, 5f, 16.5f, 9f)
            }
            DetailIcon.ID -> {
                line(canvas, 9f, 3f, 6f, 21f)
                line(canvas, 18f, 3f, 15f, 21f)
                line(canvas, 3f, 9f, 22f, 9f)
                line(canvas, 2f, 16f, 21f, 16f)
            }
            DetailIcon.PROCESS -> {
                canvas.drawRoundRect(6f, 6f, 18f, 18f, 2f, 2f, paint)
                canvas.drawRect(10f, 10f, 14f, 14f, paint)
                for (p in listOf(9f, 15f)) {
                    line(canvas, p, 3f, p, 6f); line(canvas, p, 18f, p, 21f)
                    line(canvas, 3f, p, 6f, p); line(canvas, 18f, p, 21f, p)
                }
            }
            DetailIcon.TIME -> {
                canvas.drawCircle(12f, 12f, 9f, paint)
                path(canvas, 12f to 6f, 12f to 12f, 16f to 14f)
            }
            DetailIcon.COPY -> {
                canvas.drawRoundRect(8f, 8f, 21f, 21f, 2f, 2f, paint)
                path(canvas, 16f to 4f, 4f to 4f, 4f to 16f)
            }
            DetailIcon.COPY_ALL -> {
                canvas.drawRoundRect(5f, 5f, 20f, 22f, 2f, 2f, paint)
                canvas.drawRoundRect(9f, 2f, 16f, 7f, 1.5f, 1.5f, paint)
                line(canvas, 9f, 12f, 16f, 12f)
                line(canvas, 9f, 17f, 16f, 17f)
            }
        }
        canvas.restore()
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) =
        canvas.drawLine(x1, y1, x2, y2, paint)

    private fun path(canvas: Canvas, vararg points: Pair<Float, Float>) {
        val path = Path()
        points.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(point.first, point.second) else path.lineTo(point.first, point.second)
        }
        canvas.drawPath(path, paint)
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
