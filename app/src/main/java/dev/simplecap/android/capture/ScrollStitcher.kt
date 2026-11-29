package dev.simplecap.android.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * スクロールキャプチャのつなぎ合わせ(PC 版 Scroll.cs の ScrollStitcher と同じ考え方)。
 * 選んだ範囲を一定間隔で撮り、前の画像との「ずれ(スクロール量)」を行ごとのハッシュで見つけて、
 * 新しく見えた部分を下につなげる。動かない上下の部分(固定ヘッダー・フッター)は自動で見分けて 1 回だけ使う。
 */
class ScrollStitcher {
    private val strips = ArrayList<Bitmap>()
    private var prev: Bitmap? = null
    private var prevRows: LongArray = LongArray(0)
    private var cut = 0          // 最後の画像のこの行まではつなげ済み(この下は最後に足す)
    var height = 0; private set
    var count = 0; private set
    val full get() = height >= MAX_HEIGHT
    /** 直前の tick の結果: 0=つなげた 1=変化なし 2=ずれを見つけられなかった(速すぎる・飛んだ) */
    var lastResult = 0; private set
    var unchanged = 0; private set
    var missed = 0; private set

    private fun rowHashes(b: Bitmap): LongArray {
        val w = b.width; val h = b.height
        val x0 = w * 3 / 100
        val x1 = max(x0 + 1, w - max(24, w * 4 / 100))   // 左右の端は除く(スクロールバーが動くため)
        val r = LongArray(h)
        val row = IntArray(w)
        for (y in 0 until h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            var hs = -3750763034362895579L   // FNV-1a 64 の初期値
            for (x in x0 until x1) { hs = hs xor (row[x] and 0xFFFFFF).toLong(); hs *= 1099511628211L }
            r[y] = hs
        }
        return r
    }

    /** 1 回分の処理。新しくつなげたら true。cur はこの中で保持または破棄する。 */
    fun tick(cur: Bitmap): Boolean {
        if (full) { cur.recycle(); return false }
        val rows = rowHashes(cur)
        val h = rows.size
        val p = prev
        if (p == null) {
            prev = cur; prevRows = rows
            strips.add(cur.copy(Bitmap.Config.ARGB_8888, false))
            height = h; count = 1; cut = h
            return true
        }
        if (cur.width != p.width || h != p.height) { cur.recycle(); return false }
        var top = 0
        while (top < h && rows[top] == prevRows[top]) top++
        if (top >= h) { cur.recycle(); lastResult = 1; unchanged++; return false }   // 何も変わっていない
        var bot = 0
        while (bot < h - top && rows[h - 1 - bot] == prevRows[h - 1 - bot]) bot++
        val len = h - top - bot
        // 背景だけの行(いちばん多い行)は手がかりにならないので数えない
        val freq = HashMap<Long, Int>()
        for (i in top until h - bot) freq[rows[i]] = (freq[rows[i]] ?: 0) + 1
        var bg = 0L; var bgN = 0
        for ((k, v) in freq) if (v > bgN) { bgN = v; bg = k }
        val skipBg = bgN > len / 10
        var bestDy = -1; var bestMatch = 0; var bestScore = 0.0
        val minOverlap = max(12, len / 20)
        for (dy in 1..(len - minOverlap)) {
            val n = len - dy
            var match = 0; var inf = 0
            for (i in 0 until n) {
                val rr = rows[top + i]
                if (skipBg && rr == bg) continue
                inf++
                if (prevRows[top + i + dy] == rr) match++
            }
            if (inf < 8) continue
            val sc = match / inf.toDouble()
            if (sc > bestScore + 1e-9 || (abs(sc - bestScore) <= 1e-9 && match > bestMatch)) { bestScore = sc; bestDy = dy; bestMatch = match }
        }
        if (bestDy < 0 || bestScore < 0.6 || bestMatch < 12) {
            // 同じ位置の行がほぼ同じなら、スクロールではなく一部だけが変わった(画像の読み込み・広告・アニメーション)。
            // そのコマを新しい基準に取り替える(古い基準のままだと、あとのコマがいつまでもつながらない)
            var same = 0
            for (i in 0 until h) if (rows[i] == prevRows[i]) same++
            if (same >= h / 2) {
                p.recycle(); prev = cur; prevRows = rows
                lastResult = 1; unchanged++
                return false
            }
            cur.recycle(); lastResult = 2; missed++; return false
        }   // 上へ戻した・大きく飛んだなど

        // つなげ済みの部分が下の固定部分にかかっていたら、その分を外す
        val limit = h - bot
        if (cut > limit) { trimLast(cut - limit); cut = limit }
        val y0 = max(0, cut - bestDy)
        val add = min(limit - y0, MAX_HEIGHT - height)
        if (add > 0) {
            strips.add(Bitmap.createBitmap(cur, 0, y0, cur.width, add))
            height += add
        }
        cut = limit
        p.recycle()
        prev = cur; prevRows = rows
        count++; lastResult = 0
        return true
    }

    private fun trimLast(n0: Int) {
        var n = n0
        while (n > 0 && strips.size > 1) {
            val last = strips[strips.size - 1]
            if (last.height <= n) {
                n -= last.height; height -= last.height
                last.recycle(); strips.removeAt(strips.size - 1)
                continue
            }
            strips[strips.size - 1] = Bitmap.createBitmap(last, 0, 0, last.width, last.height - n)
            last.recycle()
            height -= n; n = 0
        }
        if (n > 0 && strips.size == 1 && strips[0].height > n) {
            val first = strips[0]
            strips[0] = Bitmap.createBitmap(first, 0, 0, first.width, first.height - n)
            first.recycle()
            height -= n
        }
    }

    /** つなげた 1 枚の画像を作る。 */
    fun build(): Bitmap? {
        if (strips.isEmpty()) return null
        val w = strips[0].width
        val p = prev
        val band = if (p != null) max(0, p.height - cut) else 0   // まだ付けていない下の部分(固定フッターなど)
        val out = Bitmap.createBitmap(w, height + band, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        var y = 0
        for (s in strips) { c.drawBitmap(s, 0f, y.toFloat(), null); y += s.height }
        if (band > 0 && p != null) c.drawBitmap(p, Rect(0, p.height - band, w, p.height), Rect(0, y, w, y + band), null)
        return out
    }

    fun dispose() {
        for (s in strips) s.recycle()
        strips.clear()
        prev?.recycle(); prev = null
    }

    companion object { const val MAX_HEIGHT = 16000 }
}
