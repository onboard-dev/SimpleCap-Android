package dev.simplecap.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import dev.simplecap.android.capture.BubbleService
import dev.simplecap.android.capture.ScreenAccessibility
import dev.simplecap.android.editor.EditorModel
import dev.simplecap.android.editor.TextRequest
import dev.simplecap.android.model.Doc
import dev.simplecap.android.ui.BrowseActions
import dev.simplecap.android.ui.BrowseScreenLandscape
import dev.simplecap.android.ui.C
import dev.simplecap.android.ui.ConfirmDialog
import dev.simplecap.android.ui.SettingsScreen
import dev.simplecap.android.ui.TextEditDialog
import dev.simplecap.android.ui.VideoHost
import dev.simplecap.android.ui.VideoPlayer
import dev.simplecap.android.ui.VideoState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var model: EditorModel
    private val files: SnapshotStateList<File> = mutableStateListOf()
    private var current by mutableStateOf<File?>(null)
    private var thumbRev by mutableIntStateOf(0)
    private var showSettings by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)
    private var a11yOn by mutableStateOf(false)
    private var askOverlay by mutableStateOf(false)
    private var deleteTarget by mutableStateOf<File?>(null)
    private var renameTarget by mutableStateOf<File?>(null)
    private var videoFile by mutableStateOf<File?>(null)    // いま再生している動画(なければ null)
    private var videoFull by mutableStateOf(false)
    private val videoSt = VideoState()
    private val videoEdit = dev.simplecap.android.ui.VideoEdit()
    private var exportAsk by mutableStateOf(false)

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val exportPng = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> uri?.let { export(it, true) } }
    private val exportJpg = registerForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri -> uri?.let { export(it, false) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        model = EditorModel(prefs)
        refreshFiles()
        refreshPermissions()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!overlayGranted && !prefs.bool("askedOverlay", false)) { askOverlay = true; prefs.putBool("askedOverlay", true) }

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = C.accent)) {
                if (showSettings) {
                    SettingsScreen(
                        prefs, overlayGranted, a11yOn,
                        onClose = { showSettings = false },
                        onOverlay = { openOverlaySettings() },
                        onA11y = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        onBubbleChanged = { on -> if (on) startBubble() else stopService(Intent(this, BubbleService::class.java)) }
                    )
                } else {
                    val vh = videoFile?.let { f ->
                        VideoHost(f, videoSt, videoFull, { videoFull = !videoFull }, { videoFile = null; videoFull = false },
                            videoEdit, model, { n -> refreshFiles(); thumbRev++; videoSt.reset(); videoEdit.load(n); videoFile = n })
                    }
                    androidx.compose.foundation.layout.BoxWithConstraints {
                        val shown = vh?.file ?: current
                        if (maxWidth > maxHeight) BrowseScreenLandscape(model, prefs, files, shown, thumbRev, actions, vh)
                        else dev.simplecap.android.ui.BrowseScreenPortrait(model, prefs, files, shown, thumbRev, actions, vh)
                    }
                    // 全画面: 画面全体に動画を出し、ステータスバーなども隠す
                    if (vh != null && videoFull) {
                        VideoPlayer(vh, full = true, modifier = Modifier.fillMaxSize())
                        BackHandler { videoFull = false }
                    }
                    val fullNow = vh != null && videoFull
                    LaunchedEffect(fullNow) {
                        val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                        if (fullNow) {
                            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                        } else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                    }
                }
                model.textRequest?.let { req -> TextDialog(req) }
                deleteTarget?.let { f ->
                    ConfirmDialog("🗑️ 削除", "「${Library.displayName(f)}」を削除しますか?(元に戻せません)", "削除", { deleteTarget = null }) { deleteTarget = null; delete(f) }
                }
                renameTarget?.let { f ->
                    TextEditDialog("✏️ 名前の変更", f.nameWithoutExtension, multiline = false, onDismiss = { renameTarget = null }) { n -> renameTarget = null; rename(f, n) }
                }
                if (exportAsk) {
                    AlertDialog(
                        onDismissRequest = { exportAsk = false },
                        title = { Text("📤 書き出し") },
                        text = { Text("形式を選んでください") },
                        confirmButton = { TextButton(onClick = { exportAsk = false; exportPng.launch(exportName() + ".png") }) { Text("PNG") } },
                        dismissButton = { TextButton(onClick = { exportAsk = false; exportJpg.launch(exportName() + ".jpg") }) { Text("JPG") } }
                    )
                }
                if (askOverlay) {
                    AlertDialog(
                        onDismissRequest = { askOverlay = false },
                        title = { Text("画面の端に ● を出します") },
                        text = { Text("どのアプリを使っているときでもキャプチャできるように、画面の端に小さな ● を出します。そのために「他のアプリの上に表示」の許可が必要です。") },
                        confirmButton = { TextButton(onClick = { askOverlay = false; openOverlaySettings() }) { Text("許可する") } },
                        dismissButton = { TextButton(onClick = { askOverlay = false }) { Text("あとで") } }
                    )
                }
            }
        }
        handleIntent(intent)
        if (current == null && files.isNotEmpty() && intent?.getStringExtra("open") == null) files.lastOrNull { !Library.isVideo(it) }?.let { openFile(it) }
        startBubble()
    }

    @androidx.compose.runtime.Composable
    private fun TextDialog(req: TextRequest) {
        TextEditDialog(
            if (req.obj.isNumber) "🔢 番号" else "🅰️ 文字を入力", req.obj.text, multiline = !req.obj.isNumber,
            onDismiss = { model.cancelText(req) }
        ) { t -> model.commitText(req, t) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val open = i?.getStringExtra("open")
        if (i?.getBooleanExtra("settings", false) == true) showSettings = true
        if (open != null) {
            showSettings = false
            refreshFiles()
            openFile(File(open))
            i.removeExtra("open")
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        BubbleService.instance?.setSuppressed(true)
        refreshFiles()   // 画面の外で増えたもの(録画など)を一覧に反映
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        startBubble()
    }

    override fun onStop() {
        saveCurrent()
        visible = false
        BubbleService.instance?.setSuppressed(false)
        super.onStop()
    }

    private fun refreshPermissions() {
        overlayGranted = Settings.canDrawOverlays(this)
        a11yOn = ScreenAccessibility.available
    }

    private fun startBubble() {
        if (overlayGranted && prefs.bool("bubbleOn", true) && BubbleService.instance == null) BubbleService.start(this)
    }

    private fun openOverlaySettings() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    // ---------------- ファイル ----------------
    private fun refreshFiles() {
        files.clear(); files.addAll(Library.list(this))
    }

    private fun openFile(f: File) {
        if (Library.isVideo(f)) {
            // 動画はブラウザウィンドウの中で再生する(外部のアプリは使わない)
            saveCurrent()
            videoSt.reset(); videoFull = false; videoEdit.load(f); videoFile = f
            return
        }
        videoFile = null; videoFull = false
        saveCurrent()
        lifecycleScope.launch {
            val d = try { withContext(Dispatchers.IO) { Doc.load(f) } } catch (e: Throwable) {
                Toast.makeText(this@MainActivity, "開けませんでした", Toast.LENGTH_SHORT).show(); return@launch
            }
            current = f
            model.open(d)
        }
    }

    private fun saveCurrent(): Boolean {
        model.commitFloat()
        val d = model.doc ?: return true
        if (!d.dirty) return true
        return try { d.save(); thumbRev++; true } catch (e: Throwable) {
            Toast.makeText(this, "保存できませんでした", Toast.LENGTH_SHORT).show(); false
        }
    }

    private fun delete(f: File) {
        val idx = files.indexOf(f)
        if (f == videoFile) { videoFile = null; videoFull = false }
        if (f == current) { model.doc?.dirty = false; model.open(null); current = null }
        Library.delete(f)
        refreshFiles()
        val imgs = files.filter { !Library.isVideo(it) }
        if (current == null && imgs.isNotEmpty()) openFile(imgs[idx.coerceIn(0, imgs.size - 1)])
    }

    private fun rename(f: File, name: String) {
        val wasCurrent = f == current
        if (wasCurrent) saveCurrent()
        val n = Library.rename(f, name)
        if (n == null) { Toast.makeText(this, "その名前には変更できません", Toast.LENGTH_SHORT).show(); return }
        refreshFiles()
        if (wasCurrent) { model.doc?.pngFile = n; current = n }
        if (f == videoFile) { videoFile = n; videoEdit.rebind(n) }
    }

    // ---------------- 書き出し・コピー・貼り付け ----------------
    private fun exportName() = (current?.nameWithoutExtension ?: "SimpleCap")

    private fun export(uri: Uri, png: Boolean) {
        model.commitFloat()
        val d = model.doc ?: return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val flat = d.render()
                    contentResolver.openOutputStream(uri)?.use {
                        if (png) flat.compress(Bitmap.CompressFormat.PNG, 100, it)
                        else {
                            // JPG は透明を持てないので白で塗ってから
                            val bg = Bitmap.createBitmap(flat.width, flat.height, Bitmap.Config.ARGB_8888)
                            android.graphics.Canvas(bg).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(flat, 0f, 0f, null) }
                            bg.compress(Bitmap.CompressFormat.JPEG, 92, it)
                        }
                    }
                    true
                } catch (e: Throwable) { false }
            }
            Toast.makeText(this@MainActivity, if (ok) "書き出しました" else "書き出せませんでした", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareUri(f: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", f)

    /** 画像をクリップボードに入れる(PNG にして FileProvider の URI で渡す)。 */
    private fun putClipboard(bmp: Bitmap, msg: String) {
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) {
                val dir = File(cacheDir, "clip").apply { mkdirs() }
                val out = File(dir, "clip.png")
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                out
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newUri(contentResolver, "SimpleCap", shareUri(f)))
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    /** コピー: 範囲を選んでいればその範囲、なければ画像全体(レイヤを重ねたもの)。 */
    private fun copyToClipboard() {
        model.commitFloat()
        val d = model.doc ?: return
        val region = model.regionBitmap()
        lifecycleScope.launch {
            val bmp = region ?: withContext(Dispatchers.Default) { d.render() }
            putClipboard(bmp, if (region != null) "範囲をコピーしました" else "コピーしました")
        }
    }

    /** 切り取り: 範囲(なければ選択中のレイヤ)をクリップボードに入れて、元の場所からなくす。 */
    private fun cutToClipboard() {
        val bmp = model.cutBitmap()
        if (bmp == null) {
            Toast.makeText(this, "切り取る範囲(何もない所をドラッグ)か、レイヤを選んでください", Toast.LENGTH_LONG).show()
            return
        }
        putClipboard(bmp, "切り取りました(📥 貼り付けで置けます)")
    }

    private fun clipboardBitmap(): Bitmap? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            try {
                contentResolver.openInputStream(uri)?.use { s -> BitmapFactory.decodeStream(s)?.let { return it.copy(Bitmap.Config.ARGB_8888, false) } }
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun pasteLayer() {
        val b = clipboardBitmap()
        if (b == null) { Toast.makeText(this, "クリップボードに画像がありません", Toast.LENGTH_SHORT).show(); return }
        model.pasteImage(b)
    }

    private fun pasteNew() {
        val b = clipboardBitmap()
        if (b == null) { Toast.makeText(this, "クリップボードに画像がありません", Toast.LENGTH_SHORT).show(); return }
        saveCurrent()
        val f = Library.newPngFile(this)
        val d = Doc.fromBitmap(b, f)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { d.save() }
            refreshFiles(); current = f; model.open(d)
        }
    }

    private fun share(f: File) {
        val i = Intent(Intent.ACTION_SEND).setType(if (Library.isVideo(f)) "video/mp4" else "image/png").putExtra(Intent.EXTRA_STREAM, shareUri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, "共有"))
    }

    private fun showCaptureWindow() {
        if (!overlayGranted) { askOverlay = true; return }
        saveCurrent()
        BubbleService.showPanel(this)
        moveTaskToBack(true)
    }

    private val actions by lazy {
        BrowseActions(
            onCapture = { showCaptureWindow() },
            onSave = { if (saveCurrent()) Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show() },
            onExport = { exportAsk = true },
            onCopy = { copyToClipboard() },
            onCut = { cutToClipboard() },
            onPaste = { pasteLayer() },
            onPasteNew = { pasteNew() },
            onSettings = { showSettings = true },
            onOpen = { openFile(it) },
            onDelete = { deleteTarget = it },
            onRename = { renameTarget = it },
            onShare = { share(it) },
        )
    }

    companion object {
        @Volatile var visible = false
    }
}
