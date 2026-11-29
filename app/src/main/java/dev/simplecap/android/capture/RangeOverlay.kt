package dev.simplecap.android.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 撮った画面を止めた状態で出し、ドラッグした範囲を切り出す全画面のオーバーレイ。
 * タップだけ=画面全体、右上の「✖」=取りやめ。
 */
class RangeOverlay(private val ctx: Context, private val shot: Bitmap, private val onDone: (Bitmap?) -> Unit) : View(ctx) {
    /** 指定すると、切り出さずに選んだ範囲(撮った画像の座標)だけを返す。null=取りやめ。タップだけ=画面全体。 */
    var onRect: ((Rect?) -> Unit)? = null
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var a: PointFx? = null
    private var b: PointFx? = null
    private var dragging = false
    private val dens = ctx.resources.displayMetrics.density
    private val cancelRect = RectF()
    private val src = Rect(0, 0, shot.width, shot.height)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dim = Paint().apply { color = Color.argb(120, 0, 0, 0) }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(0, 150, 255); strokeWidth = 2f * dens }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 16f * dens; typeface = Typeface.DEFAULT_BOLD }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 30, 30, 30) }

    private class PointFx(val x: Float, val y: Float)

    fun show() {
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(
            wm.maximumWindowMetrics.bounds.width(), wm.maximumWindowMetrics.bounds.height(), type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        wm.addView(this, lp)
    }

    private fun close(result: Bitmap?, rect: Rect? = null) {
        try { wm.removeView(this) } catch (_: Throwable) {}
        val rc = onRect
        if (rc != null) rc(if (result == null) null else rect ?: Rect(0, 0, shot.width, shot.height)) else onDone(result)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawBitmap(shot, src, RectF(0f, 0f, w, h), bmpPaint)
        val ra = a; val rb = b
        if (ra != null && rb != null && dragging) {
            val l = min(ra.x, rb.x); val t = min(ra.y, rb.y); val r = max(ra.x, rb.x); val bt = max(ra.y, rb.y)
            c.drawRect(0f, 0f, w, t, dim); c.drawRect(0f, bt, w, h, dim); c.drawRect(0f, t, l, bt, dim); c.drawRect(r, t, w, bt, dim)
            c.drawRect(l, t, r, bt, border)
            val label = "${((r - l) * shot.width / w).toInt()} × ${((bt - t) * shot.height / h).toInt()}"
            c.drawText(label, l + 6 * dens, max(t - 8 * dens, 20 * dens), txt)
        } else {
            c.drawRect(0f, 0f, w, h, dim)
            val hint = "ドラッグで範囲を選択 / タップで画面全体"
            val tw = txt.measureText(hint)
            c.drawRoundRect(w / 2 - tw / 2 - 16 * dens, h / 2 - 22 * dens, w / 2 + tw / 2 + 16 * dens, h / 2 + 22 * dens, 22 * dens, 22 * dens, pill)
            c.drawText(hint, w / 2 - tw / 2, h / 2 + 6 * dens, txt)
        }
        // 取りやめボタン
        val s = 44f * dens
        cancelRect.set(w - s - 16 * dens, 16 * dens + insetTop(), w - 16 * dens, 16 * dens + insetTop() + s)
        c.drawRoundRect(cancelRect, s / 2, s / 2, pill)
        val x = "✖"
        c.drawText(x, cancelRect.centerX() - txt.measureText(x) / 2, cancelRect.centerY() + 6 * dens, txt)
    }

    private fun insetTop() = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (cancelRect.contains(e.x, e.y)) { close(null); return true }
                a = PointFx(e.x, e.y); b = a; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val ra = a ?: return true
                b = PointFx(e.x, e.y)
                if (abs(e.x - ra.x) > 12 * dens || abs(e.y - ra.y) > 12 * dens) dragging = true
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val ra = a; val rb = b
                if (ra == null || rb == null) return true
                val sx = shot.width / width.toFloat(); val sy = shot.height / height.toFloat()
                if (!dragging) {
                    close(shot)
                } else {
                    val l = (min(ra.x, rb.x) * sx).toInt().coerceIn(0, shot.width - 1)
                    val t = (min(ra.y, rb.y) * sy).toInt().coerceIn(0, shot.height - 1)
                    val r = (max(ra.x, rb.x) * sx).toInt().coerceIn(l + 1, shot.width)
                    val bt = (max(ra.y, rb.y) * sy).toInt().coerceIn(t + 1, shot.height)
                    if (onRect != null) close(shot, if (r - l < 8 || bt - t < 8) null else Rect(l, t, r, bt))
                    else close(if (r - l < 8 || bt - t < 8) shot else Bitmap.createBitmap(shot, l, t, r - l, bt - t))
                }
            }
            MotionEvent.ACTION_CANCEL -> { a = null; b = null; dragging = false; invalidate() }
        }
        return true
    }
}
