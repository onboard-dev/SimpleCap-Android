package dev.simplecap.android.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * アクセシビリティの「スクリーンショット」機能。有効にすると、毎回の画面共有の確認なしで撮影できる(Android 11 以降)。
 * 画面の内容を読み取ったり操作したりはしない(イベントは無視する)。
 */
class ScreenAccessibility : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    companion object {
        @Volatile var instance: ScreenAccessibility? = null
        val available get() = instance != null && Build.VERSION.SDK_INT >= 30

        fun take(done: (Bitmap?) -> Unit) {
            val s = instance
            if (s == null || Build.VERSION.SDK_INT < 30) { done(null); return }
            s.takeScreenshot(Display.DEFAULT_DISPLAY, ContextCompat.getMainExecutor(s), object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                    val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle(); hb.close()
                    done(sw)
                }
                override fun onFailure(errorCode: Int) { done(null) }
            })
        }
    }
}
