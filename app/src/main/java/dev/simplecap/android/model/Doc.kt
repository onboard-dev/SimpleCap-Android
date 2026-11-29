package dev.simplecap.android.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Windows 版の ObjType と同じ番号(.scap の互換のため)。 */
enum class ObjType(val code: Int) {
    Rect(1), Ellipse(2), Line(3), Arrow(4), Text(5), Highlight(6), Mosaic(7), Image(8),
    BalloonPointer(9), BalloonArrow(10), BalloonShadow(11), Number(12), NumberPin(13);

    companion object {
        fun of(code: Int): ObjType = entries.firstOrNull { it.code == code } ?: Rect
    }
}

data class PointF(val x: Float, val y: Float)

/** 注釈オブジェクト = 1 レイヤ。 */
class Obj(var type: ObjType) {
    var p1 = PointF(0f, 0f)
    var p2 = PointF(0f, 0f)
    var p3 = PointF(0f, 0f)             // 吹き出しの指し先
    var stroke: Int = Color.RED
    var fill: Int = Color.TRANSPARENT
    var width = 4f
    var fontSize = 28f
    var bothEnds = false
    var dash = 0                        // 0=実線 1=細かなドット 2=短い破線 3=長い破線
    var text = ""
    var visible = true
    var img: Bitmap? = null             // Image レイヤ用(共有・変更しない)
    var fromMs = 0                      // ムービーの注釈: 表示する範囲(ミリ秒)。全体 = 0 〜 Int.MAX_VALUE
    var toMs = Int.MAX_VALUE

    val isBalloon get() = type == ObjType.BalloonPointer || type == ObjType.BalloonArrow || type == ObjType.BalloonShadow
    val isNumber get() = type == ObjType.Number || type == ObjType.NumberPin
    val isLineType get() = type == ObjType.Line || type == ObjType.Arrow
    val hasText get() = type == ObjType.Text || isBalloon || isNumber
    val isBoxType
        get() = type == ObjType.Rect || type == ObjType.Ellipse || type == ObjType.Highlight ||
            type == ObjType.Mosaic || type == ObjType.Image || isBalloon

    fun clone(): Obj {
        val o = Obj(type)
        o.p1 = p1; o.p2 = p2; o.p3 = p3
        o.stroke = stroke; o.fill = fill; o.width = width; o.fontSize = fontSize
        o.bothEnds = bothEnds; o.dash = dash; o.text = text; o.visible = visible; o.img = img
        o.fromMs = fromMs; o.toMs = toMs
        return o
    }

    val numberRadius get() = max(8f, fontSize * 0.75f)
    val numberDir: PointF
        get() {
            val dx = p2.x - p1.x; val dy = p2.y - p1.y
            val l = sqrt(dx * dx + dy * dy)
            return if (l < 0.5f) PointF(1f, 0f) else PointF(dx / l, dy / l)
        }
    val numberTip: PointF
        get() { val d = numberDir; val l = numberRadius * 2f; return PointF(p1.x + d.x * l, p1.y + d.y * l) }

    val pad get() = max(4f, fontSize * 0.25f)

    val bounds: RectF
        get() {
            if (isNumber) {
                val r = numberRadius
                val c = RectF(p1.x - r, p1.y - r, p1.x + r, p1.y + r)
                if (type == ObjType.NumberPin) {
                    val t = numberTip
                    c.union(t.x, t.y)
                }
                return c
            }
            return norm(p1, p2)
        }

    val displayName: String
        get() = when (type) {
            ObjType.Rect -> "⬜ 四角形"
            ObjType.Ellipse -> "⭕ 楕円"
            ObjType.Line -> "➖ 線"
            ObjType.Arrow -> "➡️ 矢印"
            ObjType.Highlight -> "🖍️ 蛍光ペン"
            ObjType.Mosaic -> "▦ モザイク"
            ObjType.Image -> "🖼️ 画像"
            ObjType.BalloonPointer -> "💬 " + short(text)
            ObjType.BalloonArrow -> "👉 " + short(text)
            ObjType.BalloonShadow -> "🟥 " + short(text)
            ObjType.Number -> "🔢 番号スタンプ " + short(text)
            ObjType.NumberPin -> "📍 ピン " + short(text)
            ObjType.Text -> {
                var t = text.replace("\r", "").replace("\n", " ")
                if (t.length > 12) t = t.substring(0, 12) + "…"
                "🔤 $t"
            }
        }

    private fun short(s: String): String {
        val t = s.replace("\r", "").replace("\n", " ")
        return if (t.length > 10) t.substring(0, 10) + "…" else t
    }

    // ---- ヒットテスト ----
    fun hitTest(p: PointF, tol: Float): Boolean {
        if (!visible) return false
        val r = bounds
        val hw = width / 2f + tol
        when (type) {
            ObjType.Image -> {
                val im = img ?: return false
                if (!r.contains(p.x, p.y) || r.width() < 1 || r.height() < 1) return false
                val ix = ((p.x - r.left) / r.width() * im.width).toInt().coerceIn(0, im.width - 1)
                val iy = ((p.y - r.top) / r.height() * im.height).toInt().coerceIn(0, im.height - 1)
                return Color.alpha(im.getPixel(ix, iy)) > 0
            }
            ObjType.Line, ObjType.Arrow ->
                return segDist(p, p1, p2) <= max(hw, if (type == ObjType.Arrow) width * 1.8f else 0f)
            ObjType.Rect -> {
                val o = RectF(r).apply { inset(-hw, -hw) }
                if (Color.alpha(fill) > 0) return o.contains(p.x, p.y)
                val i = RectF(r).apply { inset(hw, hw) }
                return o.contains(p.x, p.y) && !(i.width() > 0 && i.height() > 0 && i.contains(p.x, p.y))
            }
            ObjType.Ellipse -> {
                val rx = r.width() / 2f; val ry = r.height() / 2f
                if (rx < 1 || ry < 1) return RectF(r).apply { inset(-hw, -hw) }.contains(p.x, p.y)
                val nx = (p.x - (r.left + rx)) / rx; val ny = (p.y - (r.top + ry)) / ry
                val d = sqrt(nx * nx + ny * ny)
                if (Color.alpha(fill) > 0) return d <= 1f + hw / min(rx, ry)
                return Math.abs(d - 1f) * min(rx, ry) <= hw
            }
            ObjType.Number, ObjType.NumberPin -> {
                val dx = p.x - p1.x; val dy = p.y - p1.y
                if (sqrt(dx * dx + dy * dy) <= numberRadius + tol) return true
                return type == ObjType.NumberPin && segDist(p, p1, numberTip) <= numberRadius * 0.5f + tol
            }
            ObjType.BalloonPointer -> {
                val a = RectF(r).apply { inset(-tol, -tol) }
                val c = PointF(r.centerX(), r.centerY())
                return a.contains(p.x, p.y) || segDist(p, c, p3) <= max(3f, width) / 2f + tol + 4f
            }
            else -> return RectF(r).apply { inset(-tol, -tol) }.contains(p.x, p.y)
        }
    }

    // ---- ハンドル(画像座標) ----
    fun handles(): List<PointF> {
        if (isLineType) return listOf(p1, p2)
        if (isNumber) {
            val r = numberRadius
            val c = listOf(PointF(p1.x - r, p1.y - r), PointF(p1.x + r, p1.y - r), PointF(p1.x + r, p1.y + r), PointF(p1.x - r, p1.y + r))
            return if (type == ObjType.Number) c else c + numberTip
        }
        val box = listOf(p1, PointF(p2.x, p1.y), p2, PointF(p1.x, p2.y))
        if (type == ObjType.BalloonPointer) return box + p3
        if (isBoxType) return box
        return emptyList()
    }

    fun moveHandle(i: Int, p: PointF) {
        if (isNumber) {
            if (i == 4) { p2 = p; return }
            val r = max(Math.abs(p.x - p1.x), Math.abs(p.y - p1.y))
            fontSize = (r / 0.75f).coerceIn(11f, 200f)
            return
        }
        if (isLineType) { if (i == 0) p1 = p else p2 = p; return }
        if (i == 4) { p3 = p; return }
        when (i) {
            0 -> p1 = p
            1 -> { p2 = PointF(p.x, p2.y); p1 = PointF(p1.x, p.y) }
            2 -> p2 = p
            3 -> { p1 = PointF(p.x, p1.y); p2 = PointF(p2.x, p.y) }
        }
    }

    fun offset(dx: Float, dy: Float) {
        p1 = PointF(p1.x + dx, p1.y + dy)
        p2 = PointF(p2.x + dx, p2.y + dy)
        p3 = PointF(p3.x + dx, p3.y + dy)
    }

    companion object {
        fun norm(a: PointF, b: PointF) = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))

        fun segDist(p: PointF, a: PointF, b: PointF): Float {
            val dx = b.x - a.x; val dy = b.y - a.y
            val l2 = dx * dx + dy * dy
            var t = if (l2 > 0) ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2 else 0f
            t = t.coerceIn(0f, 1f)
            val x = a.x + t * dx - p.x; val y = a.y + t * dy - p.y
            return sqrt(x * x + y * y)
        }
    }
}

/** ドキュメント = 背景画像 + レイヤ(注釈)。 */
class Doc {
    var base: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val objs = mutableListOf<Obj>()
    var userBg: Rect = Rect()           // 利用者が決めた背景の範囲。empty = base 全体
    var pngFile: File? = null
    var dirty = false

    val scapFile: File? get() = pngFile?.let { File(it.parentFile, it.nameWithoutExtension + ".scap") }

    /** レイヤ合成した画像を生成。 */
    fun render(): Bitmap {
        val b = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawBitmap(base, 0f, 0f, null)
        for (o in objs) if (o.visible) Draw.draw(o, c, base)
        return b
    }

    fun save() {
        val png = pngFile ?: return
        val flat = render()
        png.outputStream().use { flat.compress(Bitmap.CompressFormat.PNG, 100, it) }
        flat.recycle()
        val sp = scapFile ?: return
        val w = LEWriter()
        w.bytes(byteArrayOf('S'.code.toByte(), 'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte()))
        w.int(5)
        writeImg(w, base)
        w.int(objs.size)
        for (o in objs) {
            w.byte(o.type.code)
            w.float(o.p1.x); w.float(o.p1.y); w.float(o.p2.x); w.float(o.p2.y)
            w.float(o.p3.x); w.float(o.p3.y)
            w.byte(o.dash)
            w.bool(o.bothEnds)
            w.int(o.stroke); w.int(o.fill)
            w.float(o.width); w.float(o.fontSize)
            w.string(o.text)
            w.bool(o.visible)
            val im = o.img
            if (im != null) { w.bool(true); writeImg(w, im) } else w.bool(false)
        }
        w.int(userBg.left); w.int(userBg.top); w.int(userBg.width()); w.int(userBg.height())
        sp.writeBytes(w.toByteArray())
        dirty = false
    }

    companion object {
        /** ムービーの注釈の保存用(.scap のレイヤと同じ並び)。 */
        fun writeObj(w: LEWriter, o: Obj) {
            w.byte(o.type.code)
            w.float(o.p1.x); w.float(o.p1.y); w.float(o.p2.x); w.float(o.p2.y)
            w.float(o.p3.x); w.float(o.p3.y)
            w.byte(o.dash); w.bool(o.bothEnds)
            w.int(o.stroke); w.int(o.fill)
            w.float(o.width); w.float(o.fontSize)
            w.string(o.text); w.bool(o.visible)
            val im = o.img
            if (im != null) { w.bool(true); writeImg(w, im) } else w.bool(false)
        }

        fun readObj(r: LEReader): Obj {
            val o = Obj(ObjType.of(r.byte()))
            o.p1 = PointF(r.float(), r.float()); o.p2 = PointF(r.float(), r.float()); o.p3 = PointF(r.float(), r.float())
            o.dash = r.byte(); o.bothEnds = r.bool()
            o.stroke = r.int(); o.fill = r.int()
            o.width = r.float(); o.fontSize = r.float()
            o.text = r.string(); o.visible = r.bool()
            if (r.bool()) o.img = readImg(r)
            return o
        }

        private fun writeImg(w: LEWriter, b: Bitmap) {
            val bo = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.PNG, 100, bo)
            val a = bo.toByteArray()
            w.int(a.size); w.bytes(a)
        }

        private fun readImg(r: LEReader): Bitmap = decode(r.bytes(r.int()))

        fun decode(data: ByteArray): Bitmap {
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val b = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: error("画像を読み込めません")
            return if (b.isMutable || b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        }

        fun load(png: File): Doc {
            val d = Doc()
            d.pngFile = png
            val sp = d.scapFile
            if (sp != null && sp.exists()) {
                try {
                    val r = LEReader(sp.readBytes())
                    val magic = r.bytes(4)
                    if (magic.size == 4 && magic[0] == 'S'.code.toByte() && magic[1] == 'C'.code.toByte() &&
                        magic[2] == 'A'.code.toByte() && magic[3] == 'P'.code.toByte()
                    ) {
                        val ver = r.int()
                        d.base = readImg(r)
                        val n = r.int()
                        for (i in 0 until n) {
                            val o = Obj(ObjType.of(r.byte()))
                            o.p1 = PointF(r.float(), r.float())
                            o.p2 = PointF(r.float(), r.float())
                            if (ver >= 2) o.p3 = PointF(r.float(), r.float())
                            if (ver >= 3) o.dash = r.byte()
                            if (ver >= 4) o.bothEnds = r.bool()
                            o.stroke = r.int(); o.fill = r.int()
                            o.width = r.float(); o.fontSize = r.float()
                            o.text = r.string()
                            o.visible = r.bool()
                            if (r.bool()) o.img = readImg(r)
                            d.objs.add(o)
                        }
                        if (ver >= 5) {
                            val x = r.int(); val y = r.int(); val w = r.int(); val h = r.int()
                            if (w > 0 && h > 0) d.userBg = Rect(x, y, x + w, y + h)
                        }
                        return d
                    }
                } catch (_: Exception) {
                    d.objs.clear()
                }
            }
            d.base = decode(png.readBytes())
            return d
        }

        fun fromBitmap(b: Bitmap, png: File?): Doc {
            val d = Doc()
            d.base = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
            d.pngFile = png
            d.dirty = true
            return d
        }
    }
}

/** .NET の BinaryWriter / BinaryReader と同じ(リトルエンディアン、文字列は 7bit 長さ + UTF-8)。 */
class LEWriter {
    private val bo = ByteArrayOutputStream()
    fun byte(v: Int) = bo.write(v)
    fun bool(v: Boolean) = bo.write(if (v) 1 else 0)
    fun bytes(a: ByteArray) = bo.write(a, 0, a.size)
    fun int(v: Int) { for (i in 0..3) bo.write((v shr (8 * i)) and 0xFF) }
    fun float(v: Float) = int(java.lang.Float.floatToIntBits(v))
    fun string(s: String) {
        val a = s.toByteArray(Charsets.UTF_8)
        var n = a.size
        while (n >= 0x80) { bo.write((n and 0x7F) or 0x80); n = n ushr 7 }
        bo.write(n)
        bytes(a)
    }
    fun toByteArray(): ByteArray = bo.toByteArray()
}

class LEReader(private val d: ByteArray) {
    private var pos = 0
    fun byte(): Int = d[pos++].toInt() and 0xFF
    fun bool(): Boolean = byte() != 0
    fun bytes(n: Int): ByteArray { val a = d.copyOfRange(pos, pos + n); pos += n; return a }
    fun int(): Int { var v = 0; for (i in 0..3) v = v or (byte() shl (8 * i)); return v }
    fun float(): Float = java.lang.Float.intBitsToFloat(int())
    fun string(): String {
        var n = 0; var shift = 0
        while (true) { val b = byte(); n = n or ((b and 0x7F) shl shift); if (b and 0x80 == 0) break; shift += 7 }
        return String(bytes(n), Charsets.UTF_8)
    }
}
