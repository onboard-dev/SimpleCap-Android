package dev.simplecap.android.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity

/** 画面共有の許可を求める透明な画面。許可されたら ProjectionService が 1 コマ撮る。 */
class ProjectionActivity : ComponentActivity() {
    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            val i = Intent(this, ProjectionService::class.java).putExtra("code", r.resultCode).putExtra("data", r.data)
                .putExtra("video", intent.getBooleanExtra("video", false))
                .putExtra("stream", intent.getBooleanExtra("stream", false))
            startForegroundService(i)
        } else {
            if (intent.getBooleanExtra("video", false)) CaptureBridge.onVideo?.invoke(null)
            else if (intent.getBooleanExtra("stream", false)) CaptureBridge.onStream?.invoke(false)
            else CaptureBridge.deliver(null)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        launcher.launch(mpm.createScreenCaptureIntent())
    }
}
