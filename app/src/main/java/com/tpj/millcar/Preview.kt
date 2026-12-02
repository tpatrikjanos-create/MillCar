package com.tpj.millcar

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Megjelenés-beállítások (arányok, a sorok/oszlopok nincsenek a fő képernyőn húzhatók). */
object Layout {
    val musicFrac get() = App.I.pref("music_frac", "0.28").toFloatOrNull()?.coerceIn(0.14f, 0.45f) ?: 0.28f
    val dockFrac get() = App.I.pref("dock_frac", "0.19").toFloatOrNull()?.coerceIn(0.10f, 0.32f) ?: 0.19f
    /** A keretben futó appok (Waze) mérete a telefon saját sűrűségéhez képest. */
    /** Hézag a blokkok között (dp), a perem 1-1 dp-je nélkül. */
    val gapDp get() = App.I.pref("gap_dp", "2").toIntOrNull()?.coerceIn(0, 24) ?: 2
    val appScale get() = App.I.pref("app_scale", "0.70").toFloatOrNull()?.coerceIn(0.45f, 1.0f) ?: 0.70f
}

/** Kicsinyített, élő előnézet a teljes felületről a beállításokban. */
class LayoutPreview(c: Context) : View(c) {
    var music = Layout.musicFrac
    var dock = Layout.dockFrac
    var scale = Layout.appScale
    var gap = Layout.gapDp

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BG }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xC8FF7A00.toInt(); maskFilter = BlurMaskFilter(c.dp(5).toFloat(), BlurMaskFilter.Blur.NORMAL) }
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A171B.toInt() }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = c.dp(1).toFloat(); color = 0xE6FFB05A.toInt() }
    private val map = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1D2433.toInt() }
    private val road = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A4560.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val route = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5BC0F8.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val wazeUi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0FFFFFF.toInt() }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3FFFFFF.toInt() }
    private val r = RectF()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val dm = resources.displayMetrics
        val ratio = max(dm.widthPixels, dm.heightPixels).toFloat() / min(dm.widthPixels, dm.heightPixels)
        setMeasuredDimension(w, (w / ratio).toInt())
    }

    private fun panel(cv: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, rad: Float) {
        r.set(x0, y0, x1, y1)
        cv.drawRoundRect(r, rad, rad, glow)
        cv.drawRoundRect(r, rad, rad, glass)
        cv.drawRoundRect(r, rad, rad, rim)
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        r.set(0f, 0f, w, h); cv.drawRoundRect(r, h * 0.05f, h * 0.05f, bg)
        // a valódi képernyőhöz arányosított hézag
        val dm = resources.displayMetrics
        val k = h / min(dm.widthPixels, dm.heightPixels)
        val pad = ((gap + 2) * dm.density * k).coerceAtLeast(1f)
        val rad = h * 0.05f
        val dockH = h * dock
        val musicW = w * music
        val topB = h - dockH - pad * 2

        // keret a Waze-zel
        val fx1 = w - musicW - pad * 2
        panel(cv, pad, pad, fx1, topB, rad)
        val inset = pad * 0.5f
        r.set(pad + inset, pad + inset, fx1 - inset, topB - inset)
        cv.drawRoundRect(r, rad * 0.7f, rad * 0.7f, map)
        cv.save(); cv.clipRect(r)
        road.strokeWidth = h * 0.03f
        cv.drawLine(r.left, r.bottom - r.height() * 0.2f, r.right, r.top + r.height() * 0.3f, road)
        cv.drawLine(r.left + r.width() * 0.3f, r.bottom, r.left + r.width() * 0.45f, r.top, road)
        route.strokeWidth = h * 0.025f
        val p = Path().apply {
            moveTo(r.centerX(), r.bottom); lineTo(r.centerX(), r.centerY())
            lineTo(r.centerX() + r.width() * 0.2f, r.centerY() - r.height() * 0.1f); lineTo(r.centerX() + r.width() * 0.28f, r.top)
        }
        cv.drawPath(p, route)
        // Waze saját elemei: a méretük a csúszkával arányos
        val u = h * 0.06f * scale
        val box = RectF(r.left + u * 0.4f, r.top + u * 0.4f, r.left + u * 4.6f, r.top + u * 1.6f)
        cv.drawRoundRect(box, u * 0.3f, u * 0.3f, wazeUi)
        cv.drawCircle(r.right - u * 1.1f, r.bottom - u * 1.1f, u * 0.75f, wazeUi)
        cv.drawCircle(r.left + u * 1.1f, r.bottom - u * 1.1f, u * 0.75f, wazeUi)
        cv.restore()

        // zenepanel: nagy cím, két gomb, kicsi vezérlők
        val mx0 = w - musicW - pad
        panel(cv, mx0, pad, w - pad, topB, rad)
        val mp = musicW * 0.08f
        val lh = musicW * 0.075f
        r.set(mx0 + mp, pad + mp, w - pad - mp, pad + mp + lh); cv.drawRoundRect(r, lh / 2, lh / 2, text)
        r.set(mx0 + mp, pad + mp + lh * 1.4f, mx0 + mp + (musicW - 2 * mp) * 0.6f, pad + mp + lh * 2.4f); cv.drawRoundRect(r, lh / 2, lh / 2, text)
        val py = pad + mp + lh * 3.4f
        val pw = (musicW - 3 * mp) / 2
        r.set(mx0 + mp, py, mx0 + mp + pw, py + lh * 1.6f); cv.drawRoundRect(r, lh * 0.4f, lh * 0.4f, rim)
        r.set(mx0 + mp * 2 + pw, py, mx0 + mp * 2 + pw * 2, py + lh * 1.6f); cv.drawRoundRect(r, lh * 0.4f, lh * 0.4f, rim)
        val cy = topB - mp - musicW * 0.04f
        val cr = musicW * 0.035f
        for (i in 0..2) cv.drawCircle(mx0 + musicW * (0.3f + i * 0.2f), cy, cr, icon)

        // alsó sáv
        val dy0 = h - pad - dockH
        panel(cv, pad, dy0, w - pad, h - pad, rad)
        val n = 7
        val slot = (w - pad * 2) / n
        for (i in 0 until n) {
            val cx = pad + slot * (i + 0.5f)
            cv.drawCircle(cx, dy0 + dockH * 0.4f, dockH * 0.16f, icon)
            r.set(cx - slot * 0.22f, dy0 + dockH * 0.68f, cx + slot * 0.22f, dy0 + dockH * 0.68f + dockH * 0.08f)
            cv.drawRoundRect(r, dockH * 0.04f, dockH * 0.04f, text)
        }
    }
}
