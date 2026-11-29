package dev.simplecap.android.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** 1 コマずつ画面を渡す元。アクセシビリティ(確認なし)か、MediaProjection の連続撮影。 */
interface FrameSource {
    val intervalMs: Long
    fun grab(done: (Bitmap?) -> Unit)
    fun close()
}

class A11ySource : FrameSource {
    override val intervalMs = 300L
    override fun grab(done: (Bitmap?) -> Unit) = ScreenAccessibility.take(done)
    override fun close() {}
}

class StreamSource(private val ctx: Context) : FrameSource {
    override val intervalMs = 120L
    override fun grab(done: (Bitmap?) -> Unit) = done(StreamBridge.grab())
    override fun close() {
        ctx.startService(Intent(ctx, ProjectionService::class.java).setAction(ProjectionService.ACTION_STOP_STREAM))
    }
}

/**
 * スクロールキャプチャの実行中の画面。選んだ範囲の外に紫の枠と操作バー(終了 / 中止)を出し、
 * 範囲の中はそのまま触れる(ほかのアプリをスクロールできる)。一定間隔で範囲を撮って ScrollStitcher でつなぐ。
 * 枠とバーは撮った画像にも写るので、範囲の外に置く(置けないときは範囲を少し狭める)。
 */
class ScrollCapture(
    private val ctx: Context,
    private val source: FrameSource,
    area: Rect,
    private val screenW: Int,
    private val screenH: Int,
    private val onDone: (Bitmap?) -> Unit,
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private val st = ScrollStitcher()
    private val dens = ctx.resources.displayMetrics.density
    private val views = ArrayList<View>()
    private var label: TextView? = null
    private var area = Rect(area)
    private var running = false
    private var busy = false
    private var finishing = false
    private var grabs = 0          // 撮れたコマ数
    private var grabFails = 0      // 撮れなかった回数
    private var busySince = 0L

    private fun dp(v: Float) = (v * dens).toInt()
    private fun type() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    fun start() {
        val barH = dp(84f)
        val gap = dp(6f)
        // バーの位置: 範囲の下 → 上 → 範囲の中(上を狭める)
        val barY = when {
            area.bottom + gap + barH <= screenH -> area.bottom + gap
            area.top - gap - barH >= 0 -> area.top - gap - barH
            else -> { area.top += barH + gap; area.top - barH - gap / 2 }
        }
        addFrame()
        addBar(barY, barH)
        running = true
        // 範囲選択の画面(青い枠)が消えきるのを待ってから撮り始める
        handler.postDelayed({ loop() }, 450)
    }

    private fun addFrame() {
        val t = dp(3f)
        val rs = listOf(
            Rect(area.left - t, area.top - t, area.right + t, area.top),
            Rect(area.left - t, area.bottom, area.right + t, area.bottom + t),
            Rect(area.left - t, area.top, area.left, area.bottom),
            Rect(area.right, area.top, area.right + t, area.bottom),
        )
        for (r in rs) {
            val l = r.left.coerceAtLeast(0); val tp = r.top.coerceAtLeast(0)
            val w = r.right.coerceAtMost(screenW) - l; val h = r.bottom.coerceAtMost(screenH) - tp
            if (w <= 0 || h <= 0) continue
            val v = View(ctx).apply { setBackgroundColor(Color.rgb(130, 80, 220)) }
            val lp = WindowManager.LayoutParams(w, h, type(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START; lp.x = l; lp.y = tp
            wm.addView(v, lp); views.add(v)
        }
    }

    private fun btn(text: String, bg: Int, fg: Int, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text; textSize = 13f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(8f).toFloat() }
        setOnClickListener { onClick() }
    }

    private fun addBar(y: Int, h: Int) {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), 0, dp(8f), 0)
            background = GradientDrawable().apply { setColor(Color.rgb(40, 40, 44)); cornerRadius = dp(12f).toFloat() }
        }
        val tv = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 12f }
        label = tv
        bar.addView(tv, LinearLayout.LayoutParams(dp(250f), LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(btn("■ 終了", Color.rgb(0xCD, 0xB9, 0xF1), Color.BLACK) { finish(false) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f) })
        bar.addView(btn("✖ 中止", Color.TRANSPARENT, Color.WHITE) { finish(true) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4f) })
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, h, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = (area.right - dp(430f)).coerceIn(dp(4f), (screenW - dp(430f)).coerceAtLeast(dp(4f)))
        lp.y = y
        wm.addView(bar, lp); views.add(bar)
        updateText()
    }

    private fun updateText() {
        val hint = when {
            grabs == 0 && grabFails > 3 -> "\n⚠ 画面を取得できません"
            st.lastResult == 2 -> "\n⚠ 速すぎます。もっとゆっくり"
            else -> ""
        }
        label?.text = "📜 ゆっくり下へスクロールしてください\n${maxOf(0, st.count - 1)} 回つなげました(高さ ${st.height} px)" +
            "\n撮影 $grabs コマ / 失敗 $grabFails / 変化なし ${st.unchanged} / ずれ不明 ${st.missed}" + hint
    }

    private fun loop() {
        if (!running || finishing) return
        if (busy) {
            // 撮影の返事が来ないままのときは諦めてやり直す
            if (System.currentTimeMillis() - busySince > 2500) { busy = false; grabFails++; updateText() }
            handler.postDelayed({ loop() }, source.intervalMs); return
        }
        busy = true; busySince = System.currentTimeMillis()
        source.grab { frame -> handler.post { onFrame(frame, last = false) } }
    }

    private fun crop(frame: Bitmap): Bitmap? {
        return try {
            val sx = frame.width / screenW.toFloat(); val sy = frame.height / screenH.toFloat()
            val l = (area.left * sx).toInt().coerceIn(0, frame.width - 1)
            val t = (area.top * sy).toInt().coerceIn(0, frame.height - 1)
            val r = (area.right * sx).toInt().coerceIn(l + 1, frame.width)
            val b = (area.bottom * sy).toInt().coerceIn(t + 1, frame.height)
            Bitmap.createBitmap(frame, l, t, r - l, b - t).also { if (it !== frame) frame.recycle() }
        } catch (_: Throwable) { null }
    }

    private fun onFrame(frame: Bitmap?, last: Boolean) {
        val c = if (frame != null) crop(frame) else null
        if (c == null) {
            grabFails++
            busy = false
            updateText()
            if (last) finishNow(false) else handler.postDelayed({ loop() }, source.intervalMs)
            return
        }
        grabs++
        exec.execute {
            try { st.tick(c) } catch (_: Throwable) {}
            handler.post {
                busy = false
                updateText()
                if (last) finishNow(false)
                else if (st.full) { label?.text = label?.text.toString() + "\n(高さの上限に達しました)"; running = false }
                else handler.postDelayed({ loop() }, source.intervalMs)
            }
        }
    }

    private fun finish(cancel: Boolean) {
        if (finishing) return
        finishing = true; running = false
        if (cancel) { finishNow(true); return }
        label?.text = "つなげています…"
        // 終了直前の状態も取り込んでから仕上げる
        val go = { source.grab { frame -> handler.post { busy = true; onFrame(frame, last = true) } } }
        if (busy) handler.postDelayed({ go() }, source.intervalMs + 100) else go()
    }

    private fun finishNow(cancel: Boolean) {
        for (v in views) try { wm.removeView(v) } catch (_: Throwable) {}
        views.clear()
        source.close()
        if (cancel) { st.dispose(); exec.shutdown(); onDone(null); return }
        exec.execute {
            val out = try { st.build() } catch (_: Throwable) { null }
            st.dispose()
            handler.post { exec.shutdown(); onDone(out) }
        }
    }
}
