package tv.lobbycard

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import androidx.annotation.FontRes
import androidx.core.content.res.ResourcesCompat
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.sin
import kotlin.math.cos

internal fun Context.bundledFont(@FontRes id: Int) = requireNotNull(ResourcesCompat.getFont(this, id))

private const val VALUE_TEXT_SCALE = .84f

/** Inline values follow the row's focus state and aren't separate D-pad targets. */
private class ValueBox : ReplacementSpan() {
    private val ink = Paint()
    private fun prepare(paint: Paint) {
        ink.set(paint)
        ink.textSize = paint.textSize * VALUE_TEXT_SCALE
    }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int,
                         fm: Paint.FontMetricsInt?): Int {
        prepare(paint)
        paint.getFontMetricsInt(fm)
        return kotlin.math.ceil(ink.measureText(text, start, end) + paint.textSize).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int,
                      x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val width = getSize(paint, text, start, end, null)
        val unit = paint.textSize
        val mid = y + (paint.ascent() + paint.descent()) / 2
        val radius = unit * .34f
        val active = paint.color == Cinema.charcoal
        ink.color = if (active) 0x29000000 else 0x24ffffff
        canvas.drawRoundRect(x, mid - unit * .77f, x + width, mid + unit * .77f, radius, radius, ink)
        ink.color = if (active) Cinema.charcoal else Cinema.valueText
        canvas.drawText(text, start, end, x + unit / 2, mid - (ink.ascent() + ink.descent()) / 2, ink)
    }
}

internal fun boxed(label: String, vararg values: String) = SpannableStringBuilder(label).apply {
    for (value in values) {
        if (isNotEmpty()) append("  ")
        append(value, ValueBox(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** Slow, overlapping pools of colour. Only the background view redraws. */
internal class Ambient(context: Context) : View(context) {
    private val lights = listOf(0xff34323a, 0xff3b2f48, 0xff2f3448).map {
        Paint(Paint.DITHER_FLAG).apply {
            shader = RadialGradient(0f, 0f, 1f, it.toInt(), it.toInt() and 0xffffff, Shader.TileMode.CLAMP)
        }
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xff0b0b10.toInt())
        val animate = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && ValueAnimator.areAnimatorsEnabled()
        val t = if (animate) android.os.SystemClock.uptimeMillis() / 12500.0 else 0.0
        fun light(index: Int, x: Double, y: Double, radius: Float) {
            canvas.save()
            canvas.translate(width * x.toFloat(), height * y.toFloat())
            canvas.scale(width * radius, width * radius)
            canvas.drawRect(-1f, -1f, 1f, 1f, lights[index])
            canvas.restore()
        }
        light(0, .06 + .17 * sin(t), .04 + .16 * cos(t), .43f)
        light(1, .9 + .14 * cos(t), .98 + .19 * sin(t), .49f)
        light(2, .65 + .21 * sin(t * .7), -.12 + .1 * cos(t), .37f)
        if (isShown && animate) postInvalidateDelayed(80)
    }
}

internal object Cinema {
    val accent = Color.rgb(226, 226, 230)
    val charcoal = Color.rgb(17, 17, 20)
    val muted = Color.rgb(166, 164, 162)
    val white = Color.rgb(250, 247, 240)
    val edge = Color.rgb(56, 56, 63)
    val graphite = Color.rgb(42, 42, 47)
    val sidebarFill = 0xCC15151A.toInt()
    val panelFill = 0xB91A191F.toInt()
    val panelStroke = 0x26FFFFFF
    val groupFill = Color.rgb(31, 30, 37)
    val groupStroke = 0x14FFFFFF
    val separator = 0x1FFFFFFF
    val valueText = Color.rgb(174, 171, 167)
    val iconText = Color.rgb(227, 223, 217)
    val settingsRail = Color.rgb(32, 32, 33)
    private val fieldFill = Color.rgb(24, 24, 28)
    const val RADIUS = 9f
    private val pressed = intArrayOf(android.R.attr.state_pressed)
    private val focused = intArrayOf(android.R.attr.state_focused)
    private val idle = intArrayOf()

    private fun View.surface(fill: Int, border: Int? = null, stroke: Int = 1) =
        GradientDrawable().apply {
            val density = resources.displayMetrics.density
            cornerRadius = RADIUS * density
            setColor(fill)
            if (border != null) setStroke((stroke * density).toInt().coerceAtLeast(1), border)
        }

    fun button(view: Button, navigation: Boolean = false) = with(view) {
        elevation = 0f
        stateListAnimator = null
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(pressed, view.surface(0xffb8b8b8.toInt()))
            addState(focused, view.surface(0xffd0d0d0.toInt()))
            addState(idle, view.surface(if (navigation) Color.TRANSPARENT else graphite))
        }
        setTextColor(ColorStateList(arrayOf(pressed, focused, idle), intArrayOf(charcoal, charcoal, white)))
    }

    fun settingsPill(view: Button) {
        button(view)
        val pill = StateListDrawable().apply {
            addState(pressed, view.surface(0xffb8b8b8.toInt()).apply { cornerRadius *= 3 })
            addState(focused, view.surface(0xffd0d0d0.toInt()).apply { cornerRadius *= 3 })
            addState(idle, view.surface(settingsRail).apply { cornerRadius *= 3 })
        }
        val inset = (10 * view.resources.displayMetrics.density).toInt()
        view.background = android.graphics.drawable.InsetDrawable(pill, 0, inset, 0, inset)
    }

    /** Primary actions use the same neutral palette as the rest of Settings. */
    fun primary(view: Button) = with(view) {
        elevation = 0f
        stateListAnimator = null
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(pressed, view.surface(0xffb8b8b8.toInt()))
            addState(focused, view.surface(0xffd0d0d0.toInt()))
            addState(idle, view.surface(Color.rgb(43, 43, 47), 0x66ffffff))
        }
        setTextColor(ColorStateList(arrayOf(pressed, focused, idle), intArrayOf(charcoal, charcoal, white)))
    }

    /** A neutral action that stays distinct from neutral tags and key hints. */
    fun exclude(view: Button) = with(view) {
        elevation = 0f
        stateListAnimator = null
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(pressed, view.surface(0xffb8b8b8.toInt()))
            addState(focused, view.surface(0xffd0d0d0.toInt()))
            addState(idle, view.surface(Color.rgb(37, 37, 41), 0x55ffffff))
        }
        setTextColor(ColorStateList(arrayOf(pressed, focused, idle),
            intArrayOf(charcoal, charcoal, white)))
    }

    fun field(view: EditText) = with(view) {
        val inset = (14 * resources.displayMetrics.density).toInt()
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(focused, view.surface(fieldFill, accent, 2))
            addState(idle, view.surface(fieldFill, edge))
        }
        setPadding(inset, 0, inset, 0)
    }

    fun preview(view: View, subtle: Boolean = false) = with(view) {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, RADIUS * v.resources.displayMetrics.density)
            }
        }
        clipToOutline = true
        foreground = StateListDrawable().apply {
            addState(focused, view.surface(Color.TRANSPARENT, accent, 2))
            addState(idle, view.surface(Color.TRANSPARENT, if (subtle) 0x22ffffff else edge))
        }
    }
}

internal class ChoiceRow<T>(
    context: Context, title: String, private val options: List<T>, current: T,
    private val continuous: Boolean = false,
    private val choiceSpaceDp: Int = 0,
    private val format: (T) -> String
) : Button(context) {
    private val density = resources.displayMetrics.density
    private val valueInk = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val arrowInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.25f * density
    }
    private val arrowPath = Path()
    private val edge = (12 * density).toInt()
    private val arrowSlot = (10 * density).toInt()
    private var valueLayout: Layout? = null
    private var reserveWidth = 0
    private val arrowSpace get() = if (options.size > 1) arrowSlot else 0
    private val valueWidth get() = (reserveWidth - arrowSpace * 2).coerceAtLeast(1)
    private var index = options.indexOf(current).coerceAtLeast(0)
    private val labels = options.map { format(it).replace('\n', ' ').replace('\r', ' ') }
    val choice get() = options[index]
    var changed: () -> Unit = {}

    fun pick(value: T) {
        index = options.indexOf(value).also { require(it >= 0) }
        layoutValue()
        describe()
        invalidate()
        changed()
    }

    private fun move(step: Int) {
        val next = if (continuous) (index + step).coerceIn(options.indices)
            else (index + step + options.size) % options.size
        if (next != index) pick(options[next])
    }

    init {
        text = title
        isAllCaps = false
        typeface = context.bundledFont(R.font.inter_medium)
        textSize = 15f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        Cinema.button(this, true)
        setSingleLine(false)
        maxLines = 2
        includeFontPadding = false
        ellipsize = TextUtils.TruncateAt.END
        describe()
        setOnClickListener { move(1) }
        setOnKeyListener { _, key, event ->
            if (this.options.size == 1) return@setOnKeyListener false
            val step = when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> return@setOnKeyListener false
            }
            if (event.action == KeyEvent.ACTION_DOWN && (continuous || event.repeatCount == 0)) move(step)
            true
        }
    }

    private fun describe() {
        val description = "$text, ${format(choice)}"
        contentDescription = if (options.size == 1) description else
            "$description, ${index + 1} of ${options.size}. Left or right to change."
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val gap = (8 * density).toInt()
        val available = (width - edge * 2 - gap).coerceAtLeast(2)
        resetValueInk()
        val valueSpace = kotlin.math.ceil(labels.maxOf { valueInk.measureText(it) }).toInt() + 1
        val reserve = maxOf(valueSpace + arrowSpace * 2, (choiceSpaceDp * density).toInt())
            .coerceIn(1, available / 2)
        if (reserveWidth != reserve) {
            reserveWidth = reserve
            setPadding(edge, 0, edge + reserve + gap, 0)
        }
        layoutValue()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun resetValueInk() {
        valueInk.typeface = typeface
        valueInk.textSize = textSize * .88f
        valueInk.textScaleX = 1f
    }

    private fun layoutValue() {
        if (reserveWidth == 0) return
        resetValueInk()
        val value = labels[index]
        val naturalWidth = valueInk.measureText(value)
        if (naturalWidth > valueWidth) {
            valueInk.textScaleX = (valueWidth - 1).coerceAtLeast(1) / naturalWidth
        }
        valueLayout = android.text.StaticLayout.Builder.obtain(value, 0, value.length, valueInk, valueWidth)
            .setAlignment(Layout.Alignment.ALIGN_OPPOSITE)
            .setIncludePad(false)
            .setTextDirection(android.text.TextDirectionHeuristics.LTR)
            .setMaxLines(1)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val active = isFocused || isPressed
        val right = width - edge
        val left = right - reserveWidth
        val value = valueLayout
        if (value != null) {
            valueInk.color = if (active) Cinema.charcoal else Cinema.valueText
            canvas.save()
            canvas.translate((left + arrowSpace).toFloat(), (height - value.height) / 2f)
            value.draw(canvas)
            canvas.restore()
        }
        if (active && options.size > 1) {
            arrowInk.color = Cinema.charcoal
            val textWidth = value?.getLineWidth(0) ?: 0f
            drawChevron(canvas, right - arrowSlot - textWidth - arrowSlot / 2f,
                height / 2f, left = true)
            drawChevron(canvas, right - arrowSlot / 2f, height / 2f, left = false)
        }
    }

    private fun drawChevron(canvas: Canvas, cx: Float, cy: Float, left: Boolean) {
        val halfWidth = 1.8f * density
        val halfHeight = 3.4f * density
        val direction = if (left) 1f else -1f
        arrowPath.reset()
        arrowPath.moveTo(cx + direction * halfWidth, cy - halfHeight)
        arrowPath.lineTo(cx - direction * halfWidth, cy)
        arrowPath.lineTo(cx + direction * halfWidth, cy + halfHeight)
        canvas.drawPath(arrowPath, arrowInk)
    }
}

/** Remote-button glyph inside a thin stroked, half-filled circle. */
internal class KeyBadgeDrawable(
    context: Context, private val glyph: String,
    diameterDp: Int = 20, private val idleColor: Int = Cinema.muted,
    private val idleFill: Int? = null
) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val strokeWidth = 1.25f * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.strokeWidth = strokeWidth
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.bundledFont(R.font.inter_medium)
    }
    private var color = idleColor
    private val size = (diameterDp * density).toInt().coerceAtLeast(1)

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val active = state.contains(android.R.attr.state_focused) ||
            state.contains(android.R.attr.state_pressed)
        val next = if (active) Cinema.charcoal else idleColor
        if (next == color) return false
        color = next
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        val radius = minOf(bounds.width(), bounds.height()) / 2f
        if (radius <= 0f) return
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val active = color == Cinema.charcoal
        fill.color = when {
            active -> 0x29000000
            idleFill != null -> idleFill
            else -> 0x24ffffff
        }
        ring.color = color
        ink.color = color
        canvas.drawCircle(cx, cy, radius - strokeWidth / 2f, fill)
        canvas.drawCircle(cx, cy, radius - strokeWidth / 2f, ring)
        ink.textSize = radius * if (glyph.length > 1) .78f else 1.12f
        val available = radius * 1.56f
        val measured = ink.measureText(glyph)
        if (measured > available) ink.textSize *= available / measured
        val metrics = ink.fontMetrics
        canvas.drawText(glyph, cx, cy - (metrics.ascent + metrics.descent) / 2f, ink)
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal class WallpaperPreview(context: Context) : ImageView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, (width * 9 + 8) / 16)
    }
}

/** Soft green status dot with a glowing halo. */
internal class GlowDot(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val green = Color.rgb(56, 224, 110)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f
        if (radius <= 0f) return
        paint.shader = RadialGradient(cx, cy, radius, intArrayOf(
            (green and 0x00ffffff) or 0xD0000000.toInt(),
            (green and 0x00ffffff) or 0x66000000,
            green and 0x00ffffff),
            floatArrayOf(0.18f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
        paint.color = green
        canvas.drawCircle(cx, cy, radius * 0.36f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(cx - radius * 0.10f, cy - radius * 0.10f, radius * 0.10f, paint)
    }
}

internal class CinemaColumn(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }

}

/** A focusable settings row: leading icon, title, trailing value and optional chevron. */
internal class SettingRow(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(n: Int) = (n * density).toInt()
    private val states = arrayOf(
        intArrayOf(android.R.attr.state_pressed),
        intArrayOf(android.R.attr.state_focused),
        intArrayOf())
    private val iconView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageTintList(ColorStateList.valueOf(Cinema.iconText))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val titleView = TextView(context).apply {
        typeface = context.bundledFont(R.font.inter_medium)
        textSize = 15f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Cinema.white)
    }
    private val valueView = TextView(context).apply {
        typeface = context.bundledFont(R.font.inter_medium)
        textSize = 13.5f
        maxLines = 2
        includeFontPadding = false
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setTextColor(Cinema.valueText)
    }
    private val subtitleView = TextView(context).apply {
        typeface = titleView.typeface
        textSize = 12f
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Cinema.valueText)
        visibility = GONE
    }
    private val rowText = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        addView(titleView, LayoutParams(-1, -2))
        addView(subtitleView, LayoutParams(-1, -2))
    }
    private val chevron = ImageView(context).apply {
        setImageResource(R.drawable.arrow_right)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageTintList(ColorStateList.valueOf(Cinema.iconText))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val connectedDot = GlowDot(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }
    private val valueBadge = surface(0x24ffffff, radiusDp = 5)
    private var currentTitle = ""
    private var currentValue = ""
    private var rowActive = false
    private var settingsNavigation = false
    private var colorfulIcon = false

    fun useSettingsSurface(navigateRight: Boolean = true) {
        settingsNavigation = navigateRight
        titleView.maxLines = 2
        background = StateListDrawable().apply {
            addState(states[0], surface(0xffb8b8b8.toInt()))
            addState(states[1], surface(0xffd0d0d0.toInt()))
            addState(intArrayOf(android.R.attr.state_selected), surface(0xff393939.toInt()))
            addState(states[2], surface(Color.TRANSPARENT))
        }
    }

    fun setSubtitle(text: String) {
        subtitleView.text = text
        subtitleView.setSingleLine(false)
        subtitleView.maxLines = 2
        subtitleView.includeFontPadding = false
        subtitleView.visibility = VISIBLE
        updateValueVisibility()
        describe()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (settingsNavigation && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && chevron.visibility == VISIBLE) {
            if (event.repeatCount == 0) performClick()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    var title: String
        get() = currentTitle
        set(value) {
            currentTitle = value
            titleView.text = value
            describe()
        }
    var value: String
        get() = currentValue
        set(text) = setValue(text, badge = false)

    fun setValueBadge(text: String) = setValue(text, badge = true)

    private fun setValue(text: String, badge: Boolean) {
        currentValue = text
        valueView.text = text
        valueView.background = if (badge) valueBadge else null
        valueView.setPadding(if (badge) dp(7) else 0, if (badge) dp(4) else 0,
            if (badge) dp(7) else 0, if (badge) dp(4) else 0)
        valueBadge.setColor(if (rowActive) 0x29000000 else 0x24ffffff)
        updateValueVisibility()
        describe()
    }

    private fun updateValueVisibility() {
        valueView.visibility = if (subtitleView.visibility == VISIBLE || currentValue.isEmpty()) GONE else VISIBLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (valueView.visibility == VISIBLE) {
            // Size the value and its padding at the same font size used to draw it.
            val textWidth = kotlin.math.ceil(Layout.getDesiredWidth(currentValue, valueView.paint)).toInt() + 1
            val desired = textWidth + valueView.paddingLeft + valueView.paddingRight
            val cap = if (View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.UNSPECIFIED) desired else {
                val adornments = listOf(iconView, connectedDot, chevron).filter { it.visibility != GONE }.sumOf {
                    val params = it.layoutParams as LayoutParams
                    params.width + params.marginStart + params.marginEnd
                }
                val available = View.MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight -
                    adornments - dp(18)
                (available * .55f).toInt().coerceAtLeast(1)
            }
            valueView.layoutParams.width = minOf(desired, cap)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setPadding(dp(10), 0, dp(6), 0)
        background = StateListDrawable().apply {
            addState(states[0], surface(Color.rgb(184, 184, 184)))
            addState(states[1], surface(Color.rgb(208, 208, 208)))
            addState(states[2], surface(Color.TRANSPARENT))
        }
        addView(iconView, LayoutParams(dp(20), dp(20)))
        addView(rowText, LayoutParams(0, -1, 1f).apply { marginStart = dp(10) })
        addView(valueView, LayoutParams(-2, -2).apply { marginStart = dp(8) })
        addView(connectedDot, LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) })
        addView(chevron, LayoutParams(dp(14), dp(14)).apply { marginStart = dp(4) })
        chevron.visibility = View.GONE
        describe()
    }

    private fun surface(fill: Int, radiusDp: Int = 11) = GradientDrawable().apply {
        cornerRadius = radiusDp * density
        setColor(fill)
    }

    fun setIcon(res: Int, colorful: Boolean = false) {
        colorfulIcon = colorful
        iconView.imageTintList = if (colorful) null
            else ColorStateList.valueOf(if (rowActive) Cinema.charcoal else Cinema.iconText)
        iconView.setImageResource(res)
        iconView.visibility = if (res == 0) View.GONE else View.VISIBLE
    }

    fun setConnected(connected: Boolean) {
        connectedDot.visibility = if (connected) VISIBLE else GONE
    }

    fun setChevron(show: Boolean) {
        chevron.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun describe() {
        contentDescription = buildString {
            append(currentTitle)
            if (subtitleView.visibility == VISIBLE) append(", ").append(subtitleView.text)
            if (currentValue.isNotEmpty()) append(", ").append(currentValue)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
        isFocusable = enabled
        isClickable = enabled
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val active = drawableState.contains(android.R.attr.state_focused) ||
            drawableState.contains(android.R.attr.state_pressed)
        if (active == rowActive) return
        rowActive = active
        titleView.setTextColor(if (active) Cinema.charcoal else Cinema.white)
        valueView.setTextColor(if (active) Cinema.charcoal else Cinema.valueText)
        valueBadge.setColor(if (active) 0x29000000 else 0x24ffffff)
        subtitleView.setTextColor(if (active) Cinema.charcoal else Cinema.valueText)
        val tint = ColorStateList.valueOf(if (active) Cinema.charcoal else Cinema.iconText)
        if (!colorfulIcon) iconView.setImageTintList(tint)
        chevron.setImageTintList(tint)
    }
}
