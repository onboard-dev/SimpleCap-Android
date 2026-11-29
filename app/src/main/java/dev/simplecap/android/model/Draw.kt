package dev.simplecap.android.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 注釈の描画(Windows 版 Doc.cs の Obj.Draw の移植)。画像座標系で描く。 */
object Draw {
    private fun fillPaint(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = c }
    private fun linePaint(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = c; strokeWidth = w }

    fun applyDash(p: Paint, dash: Int) {
        val w = max(1f, p.strokeWidth)
        when (dash) {
            1 -> { p.strokeCap = Paint.Cap.ROUND; p.pathEffect = DashPathEffect(floatArrayOf(0.1f, w * 1.8f + w * 0.9f), 0f) }
            2 -> p.pathEffect = DashPathEffect(floatArrayOf(w * 2.5f, w * 2f), 0f)
            3 -> p.pathEffect = DashPathEffect(floatArrayOf(w * 6f, w * 2.5f), 0f)
            else -> p.pathEffect = null
        }
    }

    private fun textPaint(o: Obj, em: Float = o.fontSize) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = em
    }

    /** テキストの大きさに合わせて P2 を更新。 */
    fun fitText(o: Obj) {
        if (o.type != ObjType.Text) return
        val tp = textPaint(o)
        val lines = (if (o.text.isEmpty()) " " else o.text).split("\n")
        var w = 0f
        for (l in lines) w = max(w, tp.measureText(l))
        val lh = o.fontSize * 1.3f
        val h = lh * lines.size
        o.p2 = PointF(o.p1.x + max(w, o.fontSize * 0.5f) + o.pad * 2, o.p1.y + h + o.pad * 2)
    }

    fun draw(o: Obj, c: Canvas, base: Bitmap?) {
        if (!o.visible) return
        val r = o.bounds
        when (o.type) {
            ObjType.Rect -> {
                if (Color.alpha(o.fill) > 0) c.drawRect(r, fillPaint(o.fill))
                if (o.width > 0) {
                    val p = linePaint(o.stroke, o.width); p.strokeJoin = Paint.Join.MITER; applyDash(p, o.dash)
                    c.drawRect(r, p)
                }
            }
            ObjType.Ellipse -> {
                if (Color.alpha(o.fill) > 0) c.drawOval(r, fillPaint(o.fill))
                if (o.width > 0) { val p = linePaint(o.stroke, o.width); applyDash(p, o.dash); c.drawOval(r, p) }
            }
            ObjType.Line -> {
                val p = linePaint(o.stroke, max(1f, o.width)); p.strokeCap = Paint.Cap.ROUND; applyDash(p, o.dash)
                c.drawLine(o.p1.x, o.p1.y, o.p2.x, o.p2.y, p)
            }
            ObjType.Arrow -> drawArrow(c, o.p1, o.p2, o.stroke, o.width, o.dash, o.bothEnds)
            ObjType.Highlight -> c.drawRect(r, fillPaint(Color.argb(min(Color.alpha(o.stroke), 110), Color.red(o.stroke), Color.green(o.stroke), Color.blue(o.stroke))))
            ObjType.Mosaic -> drawMosaic(o, c, base, r)
            ObjType.Image -> o.img?.let {
                val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                c.drawBitmap(it, Rect(0, 0, it.width, it.height), r, p)
            }
            ObjType.Text -> drawText(o, c)
            ObjType.BalloonPointer, ObjType.BalloonArrow, ObjType.BalloonShadow -> drawBalloon(o, c)
            ObjType.Number, ObjType.NumberPin -> drawNumber(o, c)
        }
    }

    fun drawArrow(c: Canvas, p1: PointF, p2: PointF, stroke: Int, width: Float, dash: Int, both: Boolean) {
        val w = max(1f, width)
        val dx = p2.x - p1.x; val dy = p2.y - p1.y
        val len = sqrt(dx * dx + dy * dy)
        if (len < 1f) return
        val ux = dx / len; val uy = dy / len
        var head = max(w * 3.5f, 12f)
        val maxHead = if (both) len / 2f else len
        if (head > maxHead) head = maxHead
        val hw = head * 0.6f
        val bp = PointF(p2.x - ux * head, p2.y - uy * head)
        val bs = if (both) PointF(p1.x + ux * head, p1.y + uy * head) else p1
        if (len > head * (if (both) 2 else 1)) {
            val p = linePaint(stroke, w)
            p.strokeCap = if (both) Paint.Cap.BUTT else Paint.Cap.ROUND
            applyDash(p, dash)
            val s0 = if (both) PointF(bs.x - ux, bs.y - uy) else p1
            c.drawLine(s0.x, s0.y, bp.x + ux, bp.y + uy, p)
        }
        val b = fillPaint(stroke)
        fun tri(tip: PointF, bx: Float, by: Float) {
            val path = Path()
            path.moveTo(tip.x, tip.y)
            path.lineTo(bx - uy * hw, by + ux * hw)
            path.lineTo(bx + uy * hw, by - ux * hw)
            path.close()
            c.drawPath(path, b)
        }
        tri(p2, bp.x, bp.y)
        if (both) tri(p1, bs.x, bs.y)
    }

    private fun drawText(o: Obj, c: Canvas) {
        val r = o.bounds
        if (Color.alpha(o.fill) > 0) c.drawRoundRect(r, o.pad, o.pad, fillPaint(o.fill))
        val tp = textPaint(o)
        val lines = (if (o.text.isEmpty()) " " else o.text).split("\n")
        val lh = o.fontSize * 1.3f
        val fm = tp.fontMetrics
        val halo = if (Color.alpha(o.fill) == 0) Paint(tp).apply {
            style = Paint.Style.STROKE; strokeWidth = max(2f, o.fontSize / 7f); strokeJoin = Paint.Join.ROUND
            color = Color.argb(min(255, Color.alpha(o.stroke)), 255, 255, 255)
        } else null
        tp.color = o.stroke
        for ((i, l) in lines.withIndex()) {
            val x = o.p1.x + o.pad
            val y = o.p1.y + o.pad + i * lh + (lh - (fm.descent - fm.ascent)) / 2f - fm.ascent
            if (halo != null) c.drawText(l, x, y, halo)
            c.drawText(l, x, y, tp)
        }
        if (o.dash > 0) drawDashedFrame(o, c, r, o.pad)
    }

    private fun drawDashedFrame(o: Obj, c: Canvas, r: RectF, rad: Float) {
        if (r.width() < 2 || r.height() < 2) return
        val p = linePaint(o.stroke, max(1.5f, o.width * 0.6f)); applyDash(p, o.dash)
        c.drawRoundRect(r, rad, rad, p)
    }

    private fun boxColor(o: Obj) = if (Color.alpha(o.fill) > 0) o.fill else Color.rgb(255, 69, 69)

    private fun blockArrowPath(o: Obj, r: RectF, textArea: RectF): Path {
        val left = o.p2.x < o.p1.x
        val h = r.height(); val w = r.width()
        val head = min(h * 0.75f, w * 0.45f)
        val sy1 = r.top + h * 0.2f; val sy2 = r.bottom - h * 0.2f; val cy = r.top + h / 2f
        val gp = Path()
        if (!left) {
            val hx = r.right - head
            gp.moveTo(r.left, sy1); gp.lineTo(hx, sy1); gp.lineTo(hx, r.top); gp.lineTo(r.right, cy)
            gp.lineTo(hx, r.bottom); gp.lineTo(hx, sy2); gp.lineTo(r.left, sy2); gp.close()
            textArea.set(r.left, sy1, hx + head * 0.25f, sy2)
        } else {
            val hx = r.left + head
            gp.moveTo(r.right, sy1); gp.lineTo(hx, sy1); gp.lineTo(hx, r.top); gp.lineTo(r.left, cy)
            gp.lineTo(hx, r.bottom); gp.lineTo(hx, sy2); gp.lineTo(r.right, sy2); gp.close()
            textArea.set(hx - head * 0.25f, sy1, r.right, sy2)
        }
        return gp
    }

    private fun drawBalloon(o: Obj, c: Canvas) {
        val r = o.bounds
        if (r.width() < 1 || r.height() < 1) return
        val bc = boxColor(o)
        val textArea = RectF(r)
        val rad = max(3f, min(10f, min(r.width(), r.height()) * 0.08f))
        val b = fillPaint(bc)
        when (o.type) {
            ObjType.BalloonPointer -> {
                drawArrow(c, PointF(r.centerX(), r.centerY()), o.p3, bc, max(5f, o.width * 1.5f), o.dash, false)
                c.drawRoundRect(r, rad, rad, b)
            }
            ObjType.BalloonArrow -> {
                val gp = blockArrowPath(o, r, textArea)
                val soft = linePaint(bc, max(2f, rad)); soft.strokeJoin = Paint.Join.ROUND
                c.drawPath(gp, b); c.drawPath(gp, soft)
            }
            else -> c.drawRoundRect(r, rad, rad, b)
        }
        if (o.dash > 0) {
            val inset = max(3f, o.width)
            val ri = RectF(r).apply { inset(inset, inset) }
            if (o.type == ObjType.BalloonArrow) {
                val gp = blockArrowPath(o, ri, RectF())
                val p = linePaint(o.stroke, max(1.5f, o.width * 0.6f)); p.strokeJoin = Paint.Join.ROUND; applyDash(p, o.dash)
                c.drawPath(gp, p)
            } else drawDashedFrame(o, c, ri, rad)
        }
        if (o.text.isEmpty()) return
        val tp = textPaint(o); tp.color = o.stroke
        val ta = RectF(textArea).apply { inset(o.pad * 0.5f, 0f) }
        val lines = o.text.split("\n")
        val lh = o.fontSize * 1.3f
        val fm = tp.fontMetrics
        val total = lh * lines.size
        for ((i, l) in lines.withIndex()) {
            val w = tp.measureText(l)
            val x = ta.centerX() - w / 2f
            val y = ta.centerY() - total / 2f + i * lh + (lh - (fm.descent - fm.ascent)) / 2f - fm.ascent
            c.drawText(l, x, y, tp)
        }
    }

    private fun drawNumber(o: Obj, c: Canvas) {
        val r = o.numberRadius
        val b = fillPaint(Color.argb(255, Color.red(boxColor(o)), Color.green(boxColor(o)), Color.blue(boxColor(o))))
        c.drawCircle(o.p1.x, o.p1.y, r, b)
        if (o.type == ObjType.NumberPin) {
            val d = o.numberDir
            val l = r * 2f
            val th = acos((r / l).toDouble())
            val a0 = atan2(d.y.toDouble(), d.x.toDouble())
            val t1 = PointF(o.p1.x + (cos(a0 + th) * r).toFloat(), o.p1.y + (sin(a0 + th) * r).toFloat())
            val t2 = PointF(o.p1.x + (cos(a0 - th) * r).toFloat(), o.p1.y + (sin(a0 - th) * r).toFloat())
            val tip = o.numberTip
            val path = Path()
            path.moveTo(o.p1.x, o.p1.y); path.lineTo(t1.x, t1.y); path.lineTo(tip.x, tip.y); path.lineTo(t2.x, t2.y); path.close()
            c.drawPath(path, b)
        }
        if (o.text.isEmpty()) return
        val em = if (o.text.length >= 3) r * 0.85f else if (o.text.length == 2) r * 1.05f else r * 1.25f
        val tp = textPaint(o, em); tp.color = o.stroke
        val w = tp.measureText(o.text)
        val bounds = Rect(); tp.getTextBounds(o.text, 0, o.text.length, bounds)
        c.drawText(o.text, o.p1.x - w / 2f, o.p1.y - (bounds.top + bounds.bottom) / 2f, tp)
    }

    private fun drawMosaic(o: Obj, c: Canvas, base: Bitmap?, r: RectF) {
        if (base == null) return
        val ri = Rect(Math.round(r.left), Math.round(r.top), Math.round(r.right), Math.round(r.bottom))
        if (!ri.intersect(0, 0, base.width, base.height) || ri.width() < 1 || ri.height() < 1) return
        val block = max(4f, o.width * 3f)
        val sw = max(1, Math.ceil((ri.width() / block).toDouble()).toInt())
        val sh = max(1, Math.ceil((ri.height() / block).toDouble()).toInt())
        val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(base, ri.left, ri.top, ri.width(), ri.height()), sw, sh, true)
        c.save()
        c.clipRect(ri)
        val p = Paint().apply { isFilterBitmap = false }
        c.drawBitmap(small, Rect(0, 0, sw, sh), RectF(ri.left.toFloat(), ri.top.toFloat(), ri.left + sw * block, ri.top + sh * block), p)
        c.restore()
        small.recycle()
    }
}
