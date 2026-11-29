package dev.simplecap.android.capture

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.simplecap.android.Library
import dev.simplecap.android.MainActivity
import dev.simplecap.android.Prefs
import dev.simplecap.android.model.Doc
import kotlin.math.abs

/**
 * キャプチャウィンドウ。画面の左右どちらかの端に「●」を半分だけ出しておき、タップすると
 * PC 版のキャプチャウィンドウ(キャプチャ / ブラウズ / 設定)が出る。
 */
class BubbleService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: BubbleView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var suppressed = MainActivity.visible
    private var capturing = false
    private var dens = 1f

    private fun dp(v: Float) = (v * dens).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        dens = resources.displayMetrics.density
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startAsForeground()
        if (Settings.canDrawOverlays(this)) { addBubble(); applySuppress() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_PANEL -> showPanel()
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        removePanel()
        bubble?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("bubble", "キャプチャウィンドウ", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "bubble").setContentTitle("SimpleCap").setContentText("画面の端の ● からキャプチャできます")
            .setSmallIcon(android.R.drawable.ic_menu_camera).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "終了", stop).build()).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    // ---------------- ● ----------------
    private fun screen() = wm.currentWindowMetrics.bounds

    private fun bubbleSize() = dp(56f)

    private fun addBubble() {
        if (bubble != null) return
        val s = bubbleSize()
        val right = prefs.int("bubble.side", 0) == 1
        val v = BubbleView(this, dens)
        v.docked = if (right) 1 else 0
        val lp = WindowManager.LayoutParams(
            s, s, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val sc = screen()
        lp.x = if (right) sc.width() - s / 2 else -s / 2
        lp.y = (prefs.float("bubble.yf", 0.33f) * sc.height()).toInt().coerceIn(0, sc.height() - s)
        bubbleLp = lp
        v.setOnTouchListener(DragListener(v, lp))
        wm.addView(v, lp)
        bubble = v
    }

    private fun overlayType() =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private inner class DragListener(val v: BubbleView, val lp: WindowManager.LayoutParams) : View.OnTouchListener {
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > dp(8f) || abs(dy) > dp(8f)) moved = true
                    if (moved) {
                        lp.x = (startX + dx).toInt(); lp.y = (startY + dy).toInt(); v.docked = -1; v.invalidate()
                        try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
                    }
                }
                MotionEvent.ACTION_UP -> { if (moved) snapToEdge(v, lp) else if (v.recording) stopVideo() else showPanel() }
            }
            return true
        }
    }

    /** 近い方の画面端に寄せて、●を半分だけ画面にかける。 */
    private fun snapToEdge(v: BubbleView, lp: WindowManager.LayoutParams) {
        val sc = screen(); val s = bubbleSize()
        val right = lp.x + s / 2 > sc.width() / 2
        val tx = if (right) sc.width() - s / 2 else -s / 2
        val ty = lp.y.coerceIn(0, sc.height() - s)
        v.docked = if (right) 1 else 0
        prefs.putInt("bubble.side", if (right) 1 else 0); prefs.putFloat("bubble.yf", ty.toFloat() / sc.height())
        val sx = lp.x; val sy = lp.y
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                lp.x = (sx + (tx - sx) * t).toInt(); lp.y = (sy + (ty - sy) * t).toInt()
                try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
            }
            start()
        }
        v.invalidate()
    }

    /** 画面の向きが変わったら、同じ側の端・同じ高さの割合に置き直す。 */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        removePanel()
        val v = bubble ?: return
        val lp = bubbleLp ?: return
        val sc = screen(); val s = bubbleSize()
        val right = prefs.int("bubble.side", 0) == 1
        lp.x = if (right) sc.width() - s / 2 else -s / 2
        lp.y = (prefs.float("bubble.yf", 0.33f) * sc.height()).toInt().coerceIn(0, sc.height() - s)
        try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
    }

    /** 編集画面が前面にあるあいだは ● を隠す(画面はいつも 1 つだけ)。 */
    fun setSuppressed(b: Boolean) { suppressed = b; applySuppress() }

    private fun applySuppress() {
        val hide = suppressed || capturing
        bubble?.visibility = if (hide) View.GONE else View.VISIBLE
        if (hide) removePanel()
    }

    // ---------------- キャプチャウィンドウ(PC 版と同じ 3 ボタン) ----------------
    private fun tile(emoji: String, label: String, bg: Int, w: Int, onClick: () -> Unit): View {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.gravity = Gravity.CENTER
        l.background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(10f).toFloat() }
        val e = TextView(this).apply { text = emoji; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.BLACK); includeFontPadding = false }
        val t = TextView(this).apply { text = label; textSize = 10f; includeFontPadding = false; gravity = Gravity.CENTER; setTextColor(Color.rgb(30, 30, 30)); typeface = Typeface.DEFAULT_BOLD }
        l.addView(e); l.addView(t)
        l.layoutParams = LinearLayout.LayoutParams(w, dp(52f)).apply { setMargins(dp(2f), 0, dp(2f), 0) }
        l.setOnClickListener { onClick() }
        return l
    }

    private fun modeInfo(m: Int) = when (m) { 1 -> "📜" to "スクロール"; 2 -> "🎥" to "ビデオ"; else -> "📷" to "キャプチャ" }

    fun showPanel() {
        if (panel != null || !Settings.canDrawOverlays(this)) return
        if (bubble == null) addBubble()
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(5f), dp(2f), dp(5f), dp(5f))
        card.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14f).toFloat(); setStroke(dp(1f), Color.rgb(200, 204, 210)) }
        card.elevation = dp(8f).toFloat()

        // 上の行: ✖ 終了 と →(しまう)
        val rightSide = prefs.int("bubble.side", 0) == 1
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        head.addView(TextView(this).apply {
            text = "✖ 終了"; textSize = 11f; setTextColor(Color.GRAY); includeFontPadding = false
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f)); setOnClickListener { stopSelf() }
        })
        head.addView(TextView(this).apply {
            text = if (rightSide) "→" else "←"; textSize = 15f; setTextColor(Color.DKGRAY); includeFontPadding = false
            setPadding(dp(10f), dp(4f), dp(6f), dp(4f)); setOnClickListener { removePanel() }
        })
        card.addView(head)

        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER
        var mode = prefs.int("capmode", 0)
        val (em, lb) = modeInfo(mode)
        val capTile = tile(em, lb, Color.rgb(142, 198, 245), dp(84f)) { onCaptureClicked() }
        val modeBtn = tile("⌄", "", Color.rgb(166, 172, 181), dp(26f)) { }
        row.addView(capTile)
        row.addView(modeBtn)
        row.addView(tile("🗂️", "ブラウズ", Color.rgb(150, 205, 172), dp(64f)) { removePanel(); openMain(null) })
        row.addView(tile("⚙️", "設定", Color.rgb(246, 199, 160), dp(52f)) { removePanel(); openMain(null, settings = true) })
        card.addView(row)

        // 撮り方メニュー(⌄)
        val menu = LinearLayout(this)
        menu.orientation = LinearLayout.VERTICAL
        menu.visibility = View.GONE
        for (i in 0..2) {
            val (e2, l2) = modeInfo(i)
            val suffix = when (i) { 0 -> "(画面・範囲)"; 1 -> "(縦長に連結)"; else -> "(MP4)" }
            menu.addView(TextView(this).apply {
                text = (if (i == mode) "✔ " else "　 ") + "$e2 $l2 $suffix"; textSize = 13f; setTextColor(Color.BLACK)
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                setOnClickListener {
                    mode = i; prefs.putInt("capmode", i); removePanel(); showPanel()
                }
            })
        }
        card.addView(menu)
        modeBtn.setOnClickListener { menu.visibility = if (menu.visibility == View.GONE) View.VISIBLE else View.GONE }

        // 外側をタップしたらしまう
        val root = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.action == MotionEvent.ACTION_OUTSIDE) { removePanel(); return true }
                return super.dispatchTouchEvent(ev)
            }
        }
        root.addView(card)

        val sc = screen()
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        val right = prefs.int("bubble.side", 0) == 1
        lp.gravity = Gravity.TOP or (if (right) Gravity.END else Gravity.START)
        lp.x = dp(12f)
        lp.y = (bubbleLp?.y ?: (sc.height() / 3)).coerceIn(dp(8f), (sc.height() - dp(260f)).coerceAtLeast(dp(8f)))
        wm.addView(root, lp)
        panel = root
        bubble?.visibility = View.INVISIBLE
    }

    private fun removePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        panel = null
        if (!suppressed && !capturing) bubble?.visibility = View.VISIBLE
    }

    // ---------------- 撮影 ----------------
    private fun onCaptureClicked() {
        if (prefs.int("capmode", 0) == 2) { startVideo(); return }
        if (prefs.int("capmode", 0) == 1) { startScroll(); return }
        removePanel()
        capturing = true
        applySuppress()
        handler.postDelayed({ grab() }, 350)   // ウィンドウが消えるのを待つ
    }

    // ---------------- スクロール ----------------
    private fun startScroll() {
        removePanel()
        capturing = true
        applySuppress()
        handler.postDelayed({
            if (ScreenAccessibility.available && prefs.bool("useA11y", true)) selectScrollArea(A11ySource())
            else {
                CaptureBridge.onStream = { ok ->
                    CaptureBridge.onStream = null
                    handler.post {
                        if (ok) selectScrollArea(StreamSource(this))
                        else { capturing = false; applySuppress(); Toast.makeText(this, "撮影できませんでした", Toast.LENGTH_SHORT).show() }
                    }
                }
                startActivity(Intent(this, ProjectionActivity::class.java).putExtra("stream", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, 350)
    }

    private fun abortScroll(src: FrameSource, msg: String?) {
        src.close(); capturing = false; applySuppress()
        if (msg != null) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun selectScrollArea(src: FrameSource) {
        src.grab { shot ->
            handler.post {
                if (shot == null) { abortScroll(src, "撮影できませんでした"); return@post }
                val ov = RangeOverlay(this, shot) {}
                ov.onRect = { rect ->
                    if (rect == null) abortScroll(src, null)
                    else {
                        val b = wm.maximumWindowMetrics.bounds
                        // rect は撮った画像の座標。画面と同じ大きさのはずだが、違えば画面の座標に直す
                        val sx = b.width() / shot.width.toFloat(); val sy = b.height() / shot.height.toFloat()
                        val area = android.graphics.Rect((rect.left * sx).toInt(), (rect.top * sy).toInt(), (rect.right * sx).toInt(), (rect.bottom * sy).toInt())
                        ScrollCapture(this, src, area, b.width(), b.height()) { result ->
                            capturing = false; applySuppress()
                            if (result != null) saveAndOpen(result)
                        }.start()
                    }
                }
                ov.show()
            }
        }
    }

    // ---------------- ビデオ ----------------
    private fun startVideo() {
        removePanel()
        capturing = true
        applySuppress()
        CaptureBridge.onRecordingState = { on ->
            handler.post {
                capturing = false
                bubble?.recording = on
                applySuppress()
                bubble?.invalidate()
            }
        }
        CaptureBridge.onVideo = { file ->
            handler.post {
                CaptureBridge.onVideo = null; CaptureBridge.onRecordingState = null
                capturing = false; bubble?.recording = false; applySuppress()
                if (file == null) Toast.makeText(this, "録画できませんでした(短すぎる、または許可されませんでした)", Toast.LENGTH_LONG).show()
                else {
                    Toast.makeText(this, "録画を保存しました(SimpleCap のブラウズ一覧、ギャラリーの ムービー/SimpleCap)", Toast.LENGTH_LONG).show()
                }
            }
        }
        handler.postDelayed({
            startActivity(Intent(this, ProjectionActivity::class.java).putExtra("video", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, 200)
    }

    private fun stopVideo() {
        startService(Intent(this, ProjectionService::class.java).setAction(ProjectionService.ACTION_STOP_REC))
    }

    private fun grab() {
        val useA11y = ScreenAccessibility.available && prefs.bool("useA11y", true)
        val done: (Bitmap?) -> Unit = { shot ->
            handler.post {
                if (shot == null) {
                    capturing = false; applySuppress()
                    Toast.makeText(this, "撮影できませんでした", Toast.LENGTH_SHORT).show()
                } else {
                    RangeOverlay(this, shot) { result ->
                        capturing = false; applySuppress()
                        if (result != null) saveAndOpen(result)
                    }.show()
                }
            }
        }
        if (useA11y) ScreenAccessibility.take(done)
        else {
            CaptureBridge.onBitmap = done
            startActivity(Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun saveAndOpen(b: Bitmap) {
        Thread {
            val f = Library.newPngFile(this)
            Doc.fromBitmap(b, f).save()
            handler.post { openMain(f.absolutePath) }
        }.start()
    }

    private fun openMain(path: String?, settings: Boolean = false) {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        if (path != null) i.putExtra("open", path)
        if (settings) i.putExtra("settings", true)
        startActivity(i)
    }

    companion object {
        const val ACTION_SHOW_PANEL = "dev.simplecap.android.SHOW_PANEL"
        const val ACTION_STOP = "dev.simplecap.android.STOP"
        @Volatile var instance: BubbleService? = null

        fun start(ctx: Context) {
            val i = Intent(ctx, BubbleService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun showPanel(ctx: Context) {
            val i = Intent(ctx, BubbleService::class.java).setAction(ACTION_SHOW_PANEL)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}

/** 画面の端に半分だけかかる丸いボタン。絵はアプリのアイコン。 */
class BubbleView(ctx: Context, private val dens: Float) : View(ctx) {
    /** 0=左端 1=右端 -1=ドラッグ中 */
    var docked = 0
    /** 録画中は赤い丸に ■(タップで停止)。 */
    var recording = false
    private val icon = ctx.getDrawable(dev.simplecap.android.R.drawable.ic_launcher)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        if (recording) {
            val r = width / 2f
            paint.color = Color.rgb(220, 40, 40); c.drawCircle(r, r, r * 0.92f, paint)
            paint.color = Color.WHITE
            // 画面にかかっている側の中央あたりに ■
            val cx = if (docked == 1) r * 0.5f else r * 1.5f
            val q = r * 0.28f
            c.drawRect(cx - q, r - q, cx + q, r + q, paint)
            return
        }
        icon?.setBounds(0, 0, width, height)
        icon?.draw(c)
    }
}
