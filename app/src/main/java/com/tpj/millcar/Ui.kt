package com.tpj.millcar

import android.content.Context
import android.graphics.BlurMaskFilter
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
 * Liquid glass panel narancs izzással a keret körül.
 * A háttér (izzás + üveg) külön, szoftveres rétegen rajzolódik, így a tartalom
 * (pl. a Waze TextureView-ja) hardveresen gyorsítva marad.
 */
class GlassPanel(c: Context) : FrameLayout(c) {
    val glowPad = c.dp(9)
    val radius = c.dp(20).toFloat()

    private val bg = object : View(c) {
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xC8FF7A00.toInt()
            maskFilter = BlurMaskFilter(glowPad * 0.9f, BlurMaskFilter.Blur.NORMAL)
        }
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF121014.toInt() }
        private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1) * 1.6f }
        private val r = RectF()

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            r.set(glowPad.toFloat(), glowPad.toFloat(), (w - glowPad).toFloat(), (h - glowPad).toFloat())
            glass.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0x30FFFFFF, 0x10FFFFFF, 0x18FF8A1E), null, Shader.TileMode.CLAMP)
            rim.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0xF0FFFFFF.toInt(), 0xD0FFB05A.toInt(), 0xE0FF8A1E.toInt()), null, Shader.TileMode.CLAMP)
        }

        override fun onDraw(cv: Canvas) {
            cv.drawRoundRect(r, radius, radius, glow)
            cv.drawRoundRect(r, radius, radius, base)
            cv.drawRoundRect(r, radius, radius, glass)
            cv.drawRoundRect(r, radius, radius, rim)
        }
    }

    init {
        clipChildren = false
        addView(bg, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Tartalom az üvegen belül (a perem és az izzás nem takarja). */
    fun setContent(v: View, innerPadDp: Int = 3) {
        val m = glowPad + context.dp(innerPadDp)
        addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply { setMargins(m, m, m, m) })
    }
}
