package com.tpj.millcar

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.os.SystemClock
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

// Liquid glass + Toyota-narancs izzás
const val BG = 0xFF09080B.toInt()
const val CARD = 0x1AFFFFFF
const val NEON = 0xFFFF8A1E.toInt()
const val ORANGE = 0xFFFFA53A.toInt()
const val FG = 0xFFF4F1EE.toInt()
const val DIM = 0xB3FFFFFF.toInt()
const val ACC = 0x40FF8A1E

val UI_FONT: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Egyszerű üveg-keret (beállítások, hang ablak). */
fun Context.neonBox(radiusDp: Int = 18, fill: Int = CARD, strokeDp: Int = 1): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        setStroke(dp(strokeDp).coerceAtLeast(2), 0xCCFFA54A.toInt())
    }

fun TextView.glow(r: Float = 10f) { setShadowLayer(r, 0f, 0f, NEON) }

fun Context.label(s: String, sp: Float = 16f, color: Int = FG): TextView =
    TextView(this).apply {
        text = s
        typeface = UI_FONT
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
    }

/** Narancs, izzó ikon-szöveg. */
fun Context.glyph(s: String, sp: Float = 28f): TextView =
    label(s, sp, ORANGE).apply { gravity = Gravity.CENTER; glow(14f) }

fun Context.button(s: String, sp: Float = 17f, bg: Int = CARD, fg: Int = FG, onClick: () -> Unit): TextView =
    label(s, sp, fg).apply {
        gravity = Gravity.CENTER
        val p = dp(14)
        setPadding(p, p, p, p)
        background = neonBox(18, bg)
        isClickable = true
        setOnClickListener { onClick() }
    }

/**
 * Liquid glass panel minimális hézaggal. A narancs izzás a kereten belül, a tartalom
 * fölött fut (GlowFrame), így a panelek szinte összeérhetnek.
 */
class GlassPanel(c: Context) : FrameLayout(c) {
    val glowPad = c.dp(2)
    val radius = c.dp(18).toFloat()

    private val bg = object : View(c) {
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF121014.toInt() }
        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            r.set(glowPad.toFloat(), glowPad.toFloat(), (w - glowPad).toFloat(), (h - glowPad).toFloat())
            glass.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0x2EFFFFFF, 0x0FFFFFFF, 0x1CFF8A1E), null, Shader.TileMode.CLAMP)
        }
        override fun onDraw(cv: Canvas) {
            cv.drawRoundRect(r, radius, radius, base)
            cv.drawRoundRect(r, radius, radius, glass)
        }
    }
    private val fx = GlowFrame(c, radius, glowPad.toFloat())

    init {
        addView(bg, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(fx, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun restartGlow() = fx.restart()

    /** Tartalom az üvegen belül; az izzás-réteg mindig fölötte marad. */
    fun setContent(v: View, innerPadDp: Int = 3) {
        val m = glowPad + context.dp(innerPadDp)
        addView(v, 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply { setMargins(m, m, m, m) })
    }
}

/**
 * Vastag narancs izzás a keret mentén: lassú lüktetés + körbefutó fény.
 * Az izzás képe méretváltáskor egyszer készül el (szoftveres elmosás), az animáció csak
 * az átlátszóságát és a fénycsík helyét változtatja, ezért olcsó.
 */
class GlowFrame(c: Context, private val radius: Float, private val inset: Float) : View(c) {
    private var glow: Bitmap? = null
    private val dst = Rect()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1) * 2.5f }
    private val run = listOf(c.dp(12).toFloat() to 45, c.dp(6).toFloat() to 110, c.dp(1) * 2.5f to 255).map { (w, a) ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND
            color = 0xFFFFD08A.toInt(); alpha = a
        }
    }
    private val path = Path()
    private val seg = Path()
    private val pm = PathMeasure()
    private val r = RectF()
    private var pulse = 1f
    private var phase = 0f
    private val pulseOn get() = App.I.pref("anim_pulse", "1") == "1"
    private val runOn get() = App.I.pref("anim_run", "1") == "1"

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val t = SystemClock.uptimeMillis()
            pulse = ((sin(t / 2600.0 * 2 * PI) + 1) / 2).toFloat()
            phase = (t % 4200L) / 4200f
            invalidate()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restart() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) restart() else anim.cancel()
    }

    /** A beállítások változása után újraindítja (vagy leállítja) az animációt. */
    fun restart() {
        anim.cancel()
        if (pulseOn || runOn) anim.start() else { pulse = 1f; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w <= 0 || h <= 0) return
        val i = inset + rim.strokeWidth / 2
        r.set(i, i, w - i, h - i)
        path.reset(); path.addRoundRect(r, radius, radius, Path.Direction.CW)
        pm.setPath(path, true)
        dst.set(0, 0, w, h)
        // izzás fél felbontásban (elmosott, így nem látszik)
        val s = 0.5f
        val b = Bitmap.createBitmap((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val cv = Canvas(b); cv.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        p.color = 0xFFFF6A00.toInt(); p.strokeWidth = context.dp(14).toFloat()
        p.maskFilter = BlurMaskFilter(context.dp(14).toFloat(), BlurMaskFilter.Blur.NORMAL)
        cv.drawRoundRect(r, radius, radius, p)
        p.color = 0xFFFF9A30.toInt(); p.strokeWidth = context.dp(5).toFloat()
        p.maskFilter = BlurMaskFilter(context.dp(5).toFloat(), BlurMaskFilter.Blur.NORMAL)
        cv.drawRoundRect(r, radius, radius, p)
        glow?.recycle()
        glow = b
        rim.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            intArrayOf(0xFFFFE2B8.toInt(), 0xFFFFB05A.toInt(), 0xFFFF8A1E.toInt()), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(cv: Canvas) {
        val g = glow ?: return
        val k = if (pulseOn) pulse else 1f
        bmpPaint.alpha = (150 + 105 * k).toInt()
        cv.drawBitmap(g, null, dst, bmpPaint)
        rim.alpha = (200 + 55 * k).toInt()
        cv.drawRoundRect(r, radius, radius, rim)
        if (runOn) {
            val len = pm.length
            if (len <= 0f) return
            val a = phase * len
            val b = a + len * 0.09f
            seg.reset()
            pm.getSegment(a, minOf(b, len), seg, true)
            if (b > len) pm.getSegment(0f, b - len, seg, true)
            run.forEach { cv.drawPath(seg, it) }
        }
    }
}
