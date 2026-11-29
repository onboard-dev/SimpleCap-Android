package dev.simplecap.android.model

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/** 塗り・透明化(Windows 版 Doc.FloodFill / MakeColorTransparent の移植)。 */
object ImageOps {
    /** クリック位置から色が近い連続領域を指定色で塗る。thr は各チャンネルの差の許容(0..255)。 */
    fun floodFill(src: Bitmap, sx: Int, sy: Int, col: Int, thr: Int): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        if (sx !in 0 until w || sy !in 0 until h) return out
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        val org = px.copyOf()
        val key = org[sy * w + sx]
        val done = BooleanArray(w * h)
        val stack = ArrayDeque<Int>()
        stack.addLast(sy * w + sx)
        while (stack.isNotEmpty()) {
            val idx = stack.removeLast()
            val y = idx / w; val x = idx % w
            if (done[idx]) continue
            var xl = x; var xr = x
            while (xl - 1 >= 0 && !done[y * w + xl - 1] && near(org[y * w + xl - 1], key, thr)) xl--
            while (xr + 1 < w && !done[y * w + xr + 1] && near(org[y * w + xr + 1], key, thr)) xr++
            for (i in xl..xr) { done[y * w + i] = true; px[y * w + i] = col }
            for (pass in 0..1) {
                val ny = if (pass == 0) y - 1 else y + 1
                if (ny < 0 || ny >= h) continue
                var prev = false
                for (i in xl..xr) {
                    val m = !done[ny * w + i] && near(org[ny * w + i], key, thr)
                    if (m && !prev) stack.addLast(ny * w + i)
                    prev = m
                }
            }
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun near(a: Int, b: Int, t: Int) =
        abs(Color.alpha(a) - Color.alpha(b)) <= t && abs(Color.red(a) - Color.red(b)) <= t &&
            abs(Color.green(a) - Color.green(b)) <= t && abs(Color.blue(a) - Color.blue(b)) <= t

    /** 指定色に近い色を透明にした新しい画像。 */
    fun makeColorTransparent(src: Bitmap, key: Int, tol: Int): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]
            if (abs(Color.red(p) - Color.red(key)) <= tol && abs(Color.green(p) - Color.green(key)) <= tol &&
                abs(Color.blue(p) - Color.blue(key)) <= tol
            ) px[i] = 0
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }
}
