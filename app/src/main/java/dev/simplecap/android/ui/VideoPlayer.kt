package dev.simplecap.android.ui

import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt

/** 再生位置などを、全画面との切り替えで作り直しても引き継ぐための入れ物。 */
class VideoState {
    var pos by mutableIntStateOf(0)
    var wantPlay by mutableStateOf(true)
    fun reset() { pos = 0; wantPlay = true }
}

/** ブラウズ画面が動画を表示するために受け取るもの。null なら動画は出さない。 */
class VideoHost(
    val file: File,
    val st: VideoState,
    val full: Boolean,
    val onToggleFull: () -> Unit,
    val onClose: () -> Unit,
    val edit: VideoEdit = VideoEdit(),
    val model: dev.simplecap.android.editor.EditorModel? = null,
    val onExported: (File) -> Unit = {},
)

@Composable
fun VideoPlayer(h: VideoHost, full: Boolean, modifier: Modifier = Modifier) {
    androidx.compose.runtime.key(h.file.path) { VideoPlayerBody(h, full, modifier) }
}

@Composable
private fun VideoPlayerBody(h: VideoHost, full: Boolean, modifier: Modifier) {
    val st = h.st
    var vv by remember { mutableStateOf<VideoView?>(null) }
    var dur by remember { mutableIntStateOf(1) }
    var pos by remember { mutableIntStateOf(st.pos) }
    var playing by remember { mutableStateOf(false) }
    var ctl by remember { mutableStateOf(true) }
    var seeking by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableStateOf(System.currentTimeMillis()) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val edit = h.edit
    var playingSegs by remember { mutableStateOf(false) }
    var segIdx by remember { mutableIntStateOf(0) }
    var exportPct by remember { mutableStateOf<Int?>(null) }
    var tr by remember { mutableStateOf<androidx.media3.transformer.Transformer?>(null) }
    var vw by remember { mutableIntStateOf(0) }
    var vh by remember { mutableIntStateOf(0) }
    val model = h.model
    var prevDoc by remember { mutableStateOf<dev.simplecap.android.model.Doc?>(null) }
    var annDoc by remember { mutableStateOf<dev.simplecap.android.model.Doc?>(null) }

    fun frameAt(ms: Int): android.graphics.Bitmap? = try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(h.file.path)
        val b = r.getFrameAtTime(ms * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
        r.release()
        b?.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    } catch (_: Throwable) { null }

    /** 注釈を終えて、書いたものをムービーの注釈として保存し、元の画像に戻す。 */
    fun endAnn() {
        val d = annDoc
        if (d != null) {
            edit.setAnns(d.objs, d.base)
            if (model != null && model.doc === d) model.open(prevDoc)
        }
        annDoc = null; edit.annotating = false
    }

    // 注釈を書いている間、位置が変わったらそのコマに背景を差し替える
    LaunchedEffect(edit.annotating, pos) {
        val d = annDoc ?: return@LaunchedEffect
        if (!edit.annotating || model == null) return@LaunchedEffect
        delay(150)
        val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { frameAt(pos) } ?: return@LaunchedEffect
        if (b.width == d.base.width && b.height == d.base.height) { d.base = b; model.touch() }
    }
    DisposableEffect(Unit) {
        onDispose {
            val d = annDoc
            if (d != null && edit.annotating) { edit.setAnns(d.objs, d.base); if (model != null && model.doc === d) model.open(prevDoc); edit.annotating = false }
        }
    }

    LaunchedEffect(tr) {
        val t = tr ?: return@LaunchedEffect
        while (exportPct != null) { exportPct = VideoExporter.progress(t); delay(300) }
    }

    // 位置の更新と、再生中はしばらくさわらなければコントロールを隠す
    LaunchedEffect(vv) {
        val v = vv ?: return@LaunchedEffect
        while (true) {
            if (edit.annotating) { playing = false; delay(100); continue }   // 注釈中は動画の部品がないので位置は読まない
            if (!seeking) { pos = v.currentPosition; st.pos = pos }
            playing = v.isPlaying
            if (playingSegs) {
                val s = edit.segs.getOrNull(segIdx)
                if (s == null) { v.pause(); playingSegs = false }
                else if (v.currentPosition >= s.b) {
                    segIdx++
                    val n = edit.segs.getOrNull(segIdx)
                    if (n == null) { v.pause(); playingSegs = false } else v.seekTo(n.a.toInt())
                }
            }
            if (ctl && playing && !playingSegs && System.currentTimeMillis() - lastTouch > 3500) ctl = false
            delay(if (playingSegs) 40 else 200)
        }
    }
    // 画面を離れたら止める
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, vv) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vv?.pause() }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob) }
    }

    fun toggle() {
        val v = vv ?: return
        if (v.isPlaying) { v.pause(); st.wantPlay = false }
        else {
            if (dur > 0 && v.currentPosition >= dur - 200) v.seekTo(0)
            v.start(); st.wantPlay = true
        }
        playing = v.isPlaying
        lastTouch = System.currentTimeMillis()
    }

    fun seekTo(p: Int) { vv?.seekTo(p); pos = p; st.pos = p }

    Column(modifier.background(if (edit.annotating) Color.Transparent else Color.Black)) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (!edit.annotating) AndroidView(
            factory = { c ->
                VideoView(c).apply {
                    setVideoPath(h.file.path)
                    setOnPreparedListener { mp ->
                        dur = max(1, mp.duration)
                        vw = mp.videoWidth; vh = mp.videoHeight
                        seekTo(max(st.pos, 1))   // 止めていても最初のコマを出す
                        if (st.wantPlay) start()
                    }
                    setOnCompletionListener { st.wantPlay = false; ctl = true }
                    vv = this
                }
            },
            modifier = Modifier.fillMaxSize().align(Alignment.Center),
            onRelease = { it.stopPlayback() },
        )
        // 注釈(再生中・停止中とも、いまの時刻に表示するものを重ねる)
        if (!edit.annotating && edit.anns.isNotEmpty() && vw > 0 && vh > 0) {
            val rev = edit.annRev
            Canvas(Modifier.fillMaxSize()) {
                val k = minOf(size.width / vw, size.height / vh)
                val ox = (size.width - vw * k) / 2f; val oy = (size.height - vh * k) / 2f
                drawIntoCanvas { cv ->
                    val c = cv.nativeCanvas
                    c.save(); c.translate(ox, oy); c.scale(k, k)
                    for (o in edit.anns) if (pos >= o.fromMs && pos <= o.toMs) dev.simplecap.android.model.Draw.draw(o, c, edit.annBase)
                    c.restore()
                }
                if (rev < 0) drawRect(Color.Transparent)
            }
        }
        // タップでコントロールの表示/非表示
        if (!edit.annotating) Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(onTap = { ctl = !ctl; lastTouch = System.currentTimeMillis() })
            }
        ) {
            if (ctl) {
                // 右上: 閉じる
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(40.dp).clip(CircleShape)
                        .background(Color(0x99000000)).clickable { h.onClose() },
                    contentAlignment = Alignment.Center
                ) { Text("✖", color = Color.White, fontSize = 16.sp) }
                // 下: 再生/一時停止・位置・全画面
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { toggle() }, contentAlignment = Alignment.Center) {
                        Text(if (playing) "⏸" else "▶", color = Color.White, fontSize = 20.sp)
                    }
                    Text("${fmt(pos)} / ${fmt(dur)}", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
                    Slider(
                        value = pos.toFloat().coerceIn(0f, dur.toFloat()),
                        onValueChange = { seeking = true; pos = it.toInt(); lastTouch = System.currentTimeMillis() },
                        onValueChangeFinished = { vv?.seekTo(pos); st.pos = pos; seeking = false },
                        valueRange = 0f..dur.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x66FFFFFF)),
                        modifier = Modifier.weight(1f)
                    )
                    // 右下: 全画面の切り替え(斜めの矢印)
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { h.onToggleFull() }, contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(24.dp)) { drawFullIcon(expand = !full) }
                    }
                }
            }
        }
    }
    if (!full) EditBar(
        edit, pos, dur, 67, playingSegs, exportPct,
        selObj = if (edit.annotating) model?.selected else null,
        selRev = model?.rev ?: 0,
        onAnnotate = {
            if (edit.annotating) endAnn()
            else if (model != null) {
                vv?.pause(); playingSegs = false
                val fr = frameAt(pos)
                if (fr == null) android.widget.Toast.makeText(ctx, "コマを取り出せませんでした", android.widget.Toast.LENGTH_SHORT).show()
                else {
                    vw = fr.width; vh = fr.height
                    val d = dev.simplecap.android.model.Doc.fromBitmap(fr, null)
                    d.dirty = false
                    d.objs.addAll(edit.anns.map { it.clone() })
                    prevDoc = model.doc; annDoc = d
                    edit.annotating = true
                    model.open(d)
                }
            }
        },
        onRange = { k ->
            val o = model?.selected
            if (o != null) {
                model.pushUndo()
                when (k) {
                    0 -> { o.fromMs = pos; if (o.toMs < pos) o.toMs = Int.MAX_VALUE }
                    1 -> { o.toMs = pos; if (o.fromMs > pos) o.fromMs = 0 }
                    else -> { o.fromMs = 0; o.toMs = Int.MAX_VALUE }
                }
                model.touch()
            }
        },
        onSeek = { playingSegs = false; seekTo(it) },
        onPlaySegs = {
            val s = edit.segs.firstOrNull()
            if (s != null) { segIdx = 0; vv?.seekTo(s.a.toInt()); vv?.start(); st.wantPlay = true; playingSegs = true }
        },
        onStopSegs = { vv?.pause(); playingSegs = false },
        onExport = {
            vv?.pause()
            val dst = dev.simplecap.android.Library.newMp4File(ctx)
            exportPct = 0
            if (annDoc != null && edit.annotating) endAnn()
            tr = VideoExporter.export(ctx, h.file, edit.segs.toList(), edit.anns.toList(), edit.annBase, vw, vh, dst) { ok, msg ->
                exportPct = null
                android.widget.Toast.makeText(ctx, if (ok) "書き出しました" else "書き出せませんでした: $msg", android.widget.Toast.LENGTH_LONG).show()
                if (ok) h.onExported(dst)
            }
        },
    )
    }
}

private fun fmt(ms: Int): String {
    val s = max(0, ms) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** YouTube のような斜めの矢印。expand=true: 外向き(全画面にする) / false: 内向き(元に戻す)。 */
private fun DrawScope.drawFullIcon(expand: Boolean) {
    val s = size.minDimension
    val sw = s * 0.09f
    val st = Stroke(width = sw, cap = StrokeCap.Round)
    fun head(tail: Offset, tip: Offset) {
        val dx = tip.x - tail.x; val dy = tip.y - tail.y
        val len = sqrt(dx * dx + dy * dy)
        val ux = dx / len; val uy = dy / len
        val l = s * 0.30f
        // 矢じりの 2 本(進行方向の後ろへ ±45°)
        val c = 0.7071f
        val b1 = Offset(tip.x - l * (ux * c - uy * c), tip.y - l * (uy * c + ux * c))
        val b2 = Offset(tip.x - l * (ux * c + uy * c), tip.y - l * (uy * c - ux * c))
        drawLine(Color.White, tip, b1, strokeWidth = st.width, cap = StrokeCap.Round)
        drawLine(Color.White, tip, b2, strokeWidth = st.width, cap = StrokeCap.Round)
    }
    fun arrow(tail: Offset, tip: Offset) {
        drawLine(Color.White, tail, tip, strokeWidth = st.width, cap = StrokeCap.Round)
        head(tail, tip)
    }
    if (expand) {
        arrow(Offset(s * 0.48f, s * 0.52f), Offset(s * 0.90f, s * 0.10f))
        arrow(Offset(s * 0.52f, s * 0.48f), Offset(s * 0.10f, s * 0.90f))
    } else {
        arrow(Offset(s * 0.92f, s * 0.08f), Offset(s * 0.56f, s * 0.44f))
        arrow(Offset(s * 0.08f, s * 0.92f), Offset(s * 0.44f, s * 0.56f))
    }
}
