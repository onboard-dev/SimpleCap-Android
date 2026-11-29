package dev.simplecap.android.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

/** MediaProjection で画面を 1 コマだけ撮って終了する。 */
class ProjectionService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    private var rec: MediaRecorder? = null

    private var recProj: MediaProjection? = null
    private var recVd: android.hardware.display.VirtualDisplay? = null
    private var recFile: java.io.File? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_REC) { stopRecording(); return START_NOT_STICKY }
        if (intent?.action == ACTION_STOP_STREAM) { stopStream(); return START_NOT_STICKY }
        val video = intent?.getBooleanExtra("video", false) == true
        val stream = intent?.getBooleanExtra("stream", false) == true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("cap", "撮影", NotificationManager.IMPORTANCE_LOW))
        val nb = Notification.Builder(this, "cap").setContentTitle("SimpleCap")
            .setContentText(if (video) "画面を録画しています" else if (stream) "スクロールキャプチャ中です" else "画面を撮影しています")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
        if (video) {
            val stop = android.app.PendingIntent.getService(
                this, 2, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP_REC), android.app.PendingIntent.FLAG_IMMUTABLE
            )
            nb.addAction(Notification.Action.Builder(null, "■ 録画を止める", stop).build())
        }
        val n = nb.build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(2, n)

        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra("data")
        if (data == null) {
            if (video) finishVideo(null) else if (stream) { CaptureBridge.onStream?.invoke(false); stopSelf() } else finish(null)
            return START_NOT_STICKY
        }
        if (stream) {
            try { startStream(code, data) } catch (e: Throwable) { stopStream(); CaptureBridge.onStream?.invoke(false) }
        } else if (video) {
            try { startRecording(code, data) } catch (e: Throwable) { cleanupRec(); finishVideo(null) }
        } else {
            try { grab(code, data) } catch (e: Throwable) { finish(null) }
        }
        return START_NOT_STICKY
    }

    // ---------------- 連続撮影(スクロールキャプチャ用。終了するまで最新の 1 コマを保持する) ----------------
    private var strProj: MediaProjection? = null
    private var strVd: android.hardware.display.VirtualDisplay? = null
    private var strReader: ImageReader? = null

    private fun startStream(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(code, data) ?: run { CaptureBridge.onStream?.invoke(false); stopSelf(); return }
        strProj = proj
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        val w = b.width(); val h = b.height()
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        strReader = reader
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { handler.post { stopStream() } }
        }, handler)
        strVd = proj.createVirtualDisplay("simplecap-stream", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler)
        var ready = false
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
            StreamBridge.put(img, w, h)
            if (!ready) {
                ready = true
                handler.postDelayed({ CaptureBridge.onStream?.invoke(true) }, 400)   // 最初の数コマは黒いことがある
            }
        }, handler)
        handler.postDelayed({ if (!ready) { stopStream(); CaptureBridge.onStream?.invoke(false) } }, 5000)
    }

    private fun stopStream() {
        StreamBridge.clear()
        try { strVd?.release() } catch (_: Throwable) {}
        try { strReader?.close() } catch (_: Throwable) {}
        try { strProj?.stop() } catch (_: Throwable) {}
        strVd = null; strReader = null; strProj = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------- ビデオ(MediaProjection + MediaRecorder で MP4) ----------------
    private fun startRecording(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(code, data) ?: run { finishVideo(null); return }
        recProj = proj
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        var w = b.width(); var h = b.height()
        val k = minOf(1f, 1920f / maxOf(w, h))   // 長辺は 1920 まで
        w = ((w * k).toInt() / 2) * 2; h = ((h * k).toInt() / 2) * 2
        val f = dev.simplecap.android.Library.newMp4File(this)
        recFile = f
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setVideoSize(w, h)
        r.setVideoFrameRate(30)
        r.setVideoEncodingBitRate(minOf(12_000_000, w * h * 4))
        r.setOutputFile(f.absolutePath)
        r.prepare()
        rec = r
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { handler.post { if (rec != null) stopRecording() } }
        }, handler)
        recVd = proj.createVirtualDisplay(
            "simplecap-rec", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
        r.start()
        CaptureBridge.recording = true
        CaptureBridge.onRecordingState?.invoke(true)
    }

    private fun cleanupRec() {
        try { rec?.stop() } catch (_: Throwable) {}
        try { rec?.release() } catch (_: Throwable) {}
        try { recVd?.release() } catch (_: Throwable) {}
        val p = recProj
        rec = null; recVd = null; recProj = null
        try { p?.stop() } catch (_: Throwable) {}
    }

    private fun stopRecording() {
        if (rec == null) { finishVideo(null); return }
        val f = recFile
        var ok = true
        try { rec?.stop() } catch (_: Throwable) { ok = false }   // 短すぎる録画は失敗する
        cleanupRec()
        if (ok && f != null && f.exists() && f.length() > 0) {
            publish(f); finishVideo(f)
        }
        else { f?.delete(); finishVideo(null) }
    }

    /** アプリ内の一覧に残したまま、端末の「ムービー/SimpleCap」にもコピーして、ギャラリーから見えるようにする。 */
    private fun publish(f: java.io.File) {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val cv = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, f.name)
                put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/SimpleCap")
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)!!
            contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        } catch (_: Throwable) {}
    }

    private fun finishVideo(u: java.io.File?) {
        CaptureBridge.recording = false
        CaptureBridge.onRecordingState?.invoke(false)
        CaptureBridge.onVideo?.invoke(u)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (rec != null) cleanupRec()
        if (strProj != null) stopStream()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP_REC = "dev.simplecap.android.STOP_REC"
        const val ACTION_STOP_STREAM = "dev.simplecap.android.STOP_STREAM"
    }

    private fun grab(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj: MediaProjection = mpm.getMediaProjection(code, data) ?: run { finish(null); return }
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        val w = b.width(); val h = b.height()
        val dpi = resources.displayMetrics.densityDpi
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        proj.registerCallback(object : MediaProjection.Callback() {}, handler)
        val vd = proj.createVirtualDisplay("simplecap", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler)
        var done = false
        fun cleanup() { try { vd?.release() } catch (_: Throwable) {}; try { reader.close() } catch (_: Throwable) {}; try { proj.stop() } catch (_: Throwable) {} }
        var held: android.media.Image? = null
        var scheduled = false
        reader.setOnImageAvailableListener({ r ->
            if (done) return@setOnImageAvailableListener
            val img = try { r.acquireLatestImage() } catch (e: Throwable) { null } ?: return@setOnImageAvailableListener
            held?.close(); held = img
            if (scheduled) return@setOnImageAvailableListener
            scheduled = true
            // 最初の数コマは黒いことがあるので、少し待って最新の 1 コマを採用する
            handler.postDelayed({
                if (done) return@postDelayed
                done = true
                val result = try {
                    val last = held!!
                    val p = last.planes[0]
                    val rowPad = p.rowStride - p.pixelStride * w
                    val bmp = Bitmap.createBitmap(w + rowPad / p.pixelStride, h, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(p.buffer)
                    val out = if (bmp.width != w) Bitmap.createBitmap(bmp, 0, 0, w, h) else bmp
                    out
                } catch (e: Throwable) { null }
                try { held?.close() } catch (_: Throwable) {}
                cleanup()
                finish(result)
            }, 400)
        }, handler)
        handler.postDelayed({ if (!done) { done = true; cleanup(); finish(null) } }, 4000)
    }

    private fun finish(b: Bitmap?) {
        CaptureBridge.deliver(b)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
}
