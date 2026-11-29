package dev.simplecap.android.capture

import android.graphics.Bitmap

/** 画面の取得結果を、画面共有の許可画面・撮影サービスから BubbleService へ渡す。 */
object CaptureBridge {
    @Volatile var onBitmap: ((Bitmap?) -> Unit)? = null

    @Volatile var recording = false
    @Volatile var onRecordingState: ((Boolean) -> Unit)? = null
    @Volatile var onVideo: ((java.io.File?) -> Unit)? = null

    /** 連続撮影(スクロール)の準備ができたら呼ぶ。false=許可されなかった。 */
    @Volatile var onStream: ((Boolean) -> Unit)? = null

    fun deliver(b: Bitmap?) {
        val cb = onBitmap
        onBitmap = null
        cb?.invoke(b)
    }
}

/** MediaProjection の連続撮影で、いちばん新しい 1 コマを渡す。主スレッドから使う。 */
object StreamBridge {
    private var img: android.media.Image? = null
    private var w = 0
    private var h = 0

    fun put(i: android.media.Image, width: Int, height: Int) {
        img?.close(); img = i; w = width; h = height
    }

    fun clear() { try { img?.close() } catch (_: Throwable) {}; img = null }

    fun grab(): Bitmap? {
        val i = img ?: return null
        return try {
            val p = i.planes[0]
            val rowPad = p.rowStride - p.pixelStride * w
            val bmp = Bitmap.createBitmap(w + rowPad / p.pixelStride, h, Bitmap.Config.ARGB_8888)
            p.buffer.rewind()
            bmp.copyPixelsFromBuffer(p.buffer)
            if (bmp.width != w) Bitmap.createBitmap(bmp, 0, 0, w, h).also { bmp.recycle() } else bmp
        } catch (_: Throwable) { null }
    }
}
