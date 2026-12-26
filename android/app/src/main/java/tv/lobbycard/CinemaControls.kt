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
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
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

/** Inline values inherit the row's focus colour and aren't separate D-pad targets. */
private class ValueBox : ReplacementSpan() {
    private val ink = Paint()
    private fun prepare(paint: Paint) {
        ink.set(paint)
        ink.textSize = paint.textSize * .84f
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
        ink.color = if (paint.color == Cinema.charcoal) 0x29000000 else 0x24ffffff
        canvas.drawRoundRect(x, mid - unit * .77f, x + width, mid + unit * .77f, radius, radius, ink)
        ink.color = if (paint.color == Cinema.muted) Cinema.white else paint.color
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
    private val lights = listOf(0xff603325, 0xff44264e, 0xff333759).map {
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
    val orange = Color.rgb(255, 100, 26)
    val charcoal = Color.rgb(17, 17, 20)
    val muted = Color.rgb(166, 164, 162)
    val white = Color.rgb(250, 247, 240)
    val warmIndicator = Color.rgb(255, 226, 200)
    val greyDot = Color.rgb(96, 94, 101)
    val edge = Color.rgb(56, 56, 63)
    val graphite = Color.rgb(42, 42, 47)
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
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(pressed, view.surface(Color.rgb(232, 87, 19)))
            addState(focused, view.surface(orange))
            addState(idle, view.surface(if (navigation) Color.TRANSPARENT else graphite))
        }
        setTextColor(ColorStateList(arrayOf(pressed, focused, idle), intArrayOf(charcoal, charcoal, white)))
    }

    /** A softly rose-tinted action that stays distinct from neutral tags and key hints. */
    fun exclude(view: Button) = with(view) {
        elevation = 0f
        backgroundTintList = null
        val rose = 0xffe0a096.toInt()
        background = StateListDrawable().apply {
            addState(pressed, view.surface(Color.rgb(214, 84, 52)))
            addState(focused, view.surface(orange))
            addState(idle, view.surface(0x24c96f61, 0x55d98a78))
        }
        setTextColor(ColorStateList(arrayOf(pressed, focused, idle),
            intArrayOf(charcoal, charcoal, rose)))
    }

    fun field(view: EditText) = with(view) {
        val inset = (14 * resources.displayMetrics.density).toInt()
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(focused, view.surface(fieldFill, orange, 2))
            addState(idle, view.surface(fieldFill, edge))
        }
        setPadding(inset, 0, inset, 0)
    }

    fun preview(view: View) = with(view) {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, RADIUS * v.resources.displayMetrics.density)
            }
        }
        clipToOutline = true
        foreground = StateListDrawable().apply {
            addState(focused, view.surface(Color.TRANSPARENT, orange, 2))
            addState(idle, view.surface(Color.TRANSPARENT, edge))
        }
    }
}

private fun blend(from: Int, to: Int, t: Float): Int {
    val a = (from ushr 24) + (((to ushr 24) - (from ushr 24)) * t).toInt()
    val r = ((from shr 16) and 0xff) + ((((to shr 16) and 0xff) - ((from shr 16) and 0xff)) * t).toInt()
    val g = ((from shr 8) and 0xff) + ((((to shr 8) and 0xff) - ((from shr 8) and 0xff)) * t).toInt()
    val b = (from and 0xff) + (((to and 0xff) - (from and 0xff)) * t).toInt()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

internal class ChoiceRow<T>(
    context: Context, title: String, private val options: List<T>, current: T,
    private val continuous: Boolean = false, insetDp: Int = 0,
    private val format: (T) -> String
) : Button(context) {
    private val density = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private var index = options.indexOf(current).coerceAtLeast(0)
    private val grow = FloatArray(options.size).also { if (it.isNotEmpty()) it[index] = 1f }
    private var markAnimator: ValueAnimator? = null
    val choice get() = options[index]
    var changed: () -> Unit = {}

    fun pick(value: T) {
        val next = options.indexOf(value).also { require(it >= 0) }
        if (next != index) {
            val from = grow.copyOf()
            val target = FloatArray(options.size).also { it[next] = 1f }
            index = next
            markAnimator?.cancel()
            markAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 160
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    for (i in grow.indices) grow[i] = from[i] + (target[i] - from[i]) * t
                    invalidate()
                }
                start()
            }
        }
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
        if (insetDp > 0) {
            val px = (insetDp * density).toInt()
            background = android.graphics.drawable.InsetDrawable(background, 0, px, 0, px)
        }
        val inset = (12 * density).toInt()
        setPadding(inset, 0, inset, 0)
        describe()
        setOnClickListener { move(1) }
        setOnKeyListener { _, key, event ->
            if (options.size == 1) return@setOnKeyListener false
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val end = (width - paddingRight).toFloat()
        val adjustable = options.size > 1
        val focused = isFocused || isPressed
        ink.typeface = typeface
        ink.textSize = textSize * .88f
        ink.alpha = 255
        ink.color = if (focused) Cinema.charcoal else Cinema.white
        val label = format(choice)
        val center = height / 2f - if (adjustable) 5 * density else 0f
        canvas.drawText(label, end, center - (ink.ascent() + ink.descent()) / 2, ink)
        if (!adjustable) return
        val mid = height / 2f + 10 * density
        val half = 2 * density
        val idle = if (focused) Color.argb(70, 17, 17, 20) else Cinema.greyDot
        val active = if (focused) Cinema.charcoal else Cinema.warmIndicator
        if (continuous || options.size > 6) {
            // Sliders suit long numeric ranges like batch size.
            val length = 46 * density
            val start = end - length
            val progress = if (options.lastIndex == 0) 0f else index.toFloat() / options.lastIndex
            val fillEnd = start + maxOf(half * 2, length * progress)
            ink.color = idle
            canvas.drawRoundRect(start, mid - half, end, mid + half, half, half, ink)
            ink.color = active
            canvas.drawRoundRect(start, mid - half, fillEnd, mid + half, half, half, ink)
            return
        }
        // Compact dots and dash: dash is two dots wide, gaps are 80% of a dot.
        val count = options.size
        val dot = 4 * density
        val gap = dot * .8f
        val dash = dot * 2
        val total = dash + (count - 1) * (dot + gap)
        var x = end - total
        for (i in 0 until count) {
            val weight = grow.getOrElse(i) { 0f }.coerceIn(0f, 1f)
            val width = dot + (dash - dot) * weight
            ink.color = blend(idle, active, weight)
            canvas.drawRoundRect(x, mid - half, x + width, mid + half, half, half, ink)
            x += width + gap
        }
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

/** Inline key hint matching KeyBadgeDrawable, tinted by the TextView's text color. */
internal class KeySpan(private val glyph: String) : ReplacementSpan() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private fun diameter(paint: Paint) = paint.textSize * 1.55f

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int,
                         fm: Paint.FontMetricsInt?): Int {
        val diameter = diameter(paint)
        val pad = paint.textSize * .1f
        return kotlin.math.ceil(diameter + pad * 2).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int,
                      x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val diameter = diameter(paint)
        val pad = paint.textSize * .1f
        val radius = diameter / 2f
        val cx = x + pad + radius
        val cy = y + (paint.ascent() + paint.descent()) / 2f
        val stroke = (paint.textSize * .075f).coerceAtLeast(1.2f)
        val charcoal = paint.color == Cinema.charcoal
        fill.color = if (charcoal) 0x29000000 else 0x24ffffff
        ring.color = paint.color
        ring.strokeWidth = stroke
        ink.color = paint.color
        ink.typeface = paint.typeface
        canvas.drawCircle(cx, cy, radius - stroke / 2f, fill)
        canvas.drawCircle(cx, cy, radius - stroke / 2f, ring)
        ink.textSize = radius * if (glyph.length > 1) .78f else 1.12f
        val available = radius * 1.56f
        val measured = ink.measureText(glyph)
        if (measured > available) ink.textSize *= available / measured
        val metrics = ink.fontMetrics
        canvas.drawText(glyph, cx, cy - (metrics.ascent + metrics.descent) / 2f, ink)
    }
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

/** Equal-size account tile with its original colour logo and optional connected dot. */
internal class AccountTile(
    context: Context, provider: String, state: String, icon: Int, connected: Boolean
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(n: Int) = (n * density).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        contentDescription = "$provider, $state"
        setPadding(dp(11), 0, dp(10), 0)
        fun surface(fill: Int) = GradientDrawable().apply {
            cornerRadius = 12 * density
            setColor(fill)
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), surface(Color.rgb(232, 87, 19)))
            addState(intArrayOf(android.R.attr.state_focused), surface(Cinema.orange))
            addState(intArrayOf(), surface(Cinema.graphite))
        }
        val logoBox = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Pairing.qrTile)
                cornerRadius = 10 * density
                setStroke(1, 0x28ffffff)
            }
            clipChildren = false
            clipToPadding = false
        }
        val logo = ImageView(context).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        logoBox.addView(logo, FrameLayout.LayoutParams(dp(29), dp(29), Gravity.CENTER))
        addView(logoBox, LayoutParams(dp(38), dp(38)))
        val inter = context.bundledFont(R.font.inter_medium)
        val text = CinemaColumn(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, 0, 0)
            addView(TextView(context).apply {
                text = provider
                textSize = 15f
                typeface = inter
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
                isDuplicateParentStateEnabled = true
                setTextColor(ColorStateList(arrayOf(
                    intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(Cinema.charcoal, Cinema.white)))
            }, LayoutParams(-1, dp(20)))
            addView(TextView(context).apply {
                text = state
                textSize = 12f
                typeface = inter
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
                isDuplicateParentStateEnabled = true
                setTextColor(ColorStateList(arrayOf(
                    intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(Cinema.charcoal, Cinema.muted)))
            }, LayoutParams(-1, dp(17)))
        }
        addView(text, LayoutParams(0, -1, 1f))
        if (connected) {
            val dot = GlowDot(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(dot, LayoutParams(dp(22), dp(22)).apply { marginStart = dp(3) })
        }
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
