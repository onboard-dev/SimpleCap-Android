package dev.simplecap.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Effect
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import dev.simplecap.android.model.Doc
import dev.simplecap.android.model.Draw
import dev.simplecap.android.model.LEReader
import dev.simplecap.android.model.LEWriter
import dev.simplecap.android.model.Obj
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** 使う区間(IN〜OUT、ミリ秒)。 */
class Seg(val a: Long, val b: Long)

/**
 * ムービーの編集データ(区間)。PC 版の IN / OUT と同じ:何組でも置け、重なった区間は自動でまとめる。
 * 変えるたびに mp4 と同じ名前の .vedit に保存する。
 */
class VideoEdit {
    val segs = mutableStateListOf<Seg>()
    var pendingIn by mutableStateOf<Long?>(null)
    var selected by mutableIntStateOf(-1)
    private var file: File? = null

    // ---- 注釈(矢印・文字など)。座標はムービーのコマの画素 ----
    val anns = ArrayList<Obj>()
    var annotating by mutableStateOf(false)
    var annBase: Bitmap? = null         // ぼかし用に使う、最後に編集したコマ
    var annRev by mutableIntStateOf(0)

    fun setAnns(list: List<Obj>, base: Bitmap?) {
        anns.clear(); anns.addAll(list.map { it.clone() }); if (base != null) annBase = base
        annRev++; saveAnns()
    }

    private fun saveAnns() {
        val f = file ?: return
        try {
            val v = dev.simplecap.android.Library.vannOf(f)
            if (anns.isEmpty()) { v.delete(); return }
            val w = LEWriter()
            w.int(anns.size)
            for (o in anns) { Doc.writeObj(w, o); w.int(o.fromMs); w.int(o.toMs) }
            v.writeBytes(w.toByteArray())
        } catch (_: Throwable) {}
    }

    private fun loadAnns(f: File) {
        anns.clear(); annBase = null; annotating = false
        try {
            val v = dev.simplecap.android.Library.vannOf(f)
            if (!v.exists()) return
            val r = LEReader(v.readBytes())
            val n = r.int()
            for (i in 0 until n) { val o = Doc.readObj(r); o.fromMs = r.int(); o.toMs = r.int(); anns.add(o) }
        } catch (_: Throwable) { anns.clear() }
        annRev++
    }

    fun load(f: File) {
        file = f
        loadAnns(f)
        segs.clear(); pendingIn = null; selected = -1
        try {
            val v = dev.simplecap.android.Library.veditOf(f)
            if (v.exists()) v.readLines().forEach { line ->
                val p = line.split(",")
                if (p.size == 2) { val a = p[0].toLongOrNull(); val b = p[1].toLongOrNull(); if (a != null && b != null && b > a) segs.add(Seg(a, b)) }
            }
        } catch (_: Throwable) {}
    }

    fun rebind(f: File) { file = f }

    private fun save() {
        val f = file ?: return
        try {
            val v = dev.simplecap.android.Library.veditOf(f)
            if (segs.isEmpty()) v.delete() else v.writeText(segs.joinToString("\n") { "${it.a},${it.b}" })
        } catch (_: Throwable) {}
    }

    fun markIn(pos: Long) { pendingIn = pos }

    /** OUT を置く。IN を置いていなければ、前の区間の続き(または先頭)から。置けたら true。 */
    fun markOut(pos: Long): Boolean {
        val start = pendingIn ?: (segs.lastOrNull()?.b ?: 0L)
        if (pos - start < 100) return false
        add(start, pos)
        pendingIn = null
        return true
    }

    private fun add(a: Long, b: Long) {
        val all = (segs.toList() + Seg(a, b)).sortedBy { it.a }
        val out = ArrayList<Seg>()
        for (s in all) {
            val last = out.lastOrNull()
            if (last != null && s.a <= last.b) out[out.size - 1] = Seg(last.a, max(last.b, s.b)) else out.add(s)
        }
        segs.clear(); segs.addAll(out)
        selected = -1
        save()
    }

    fun remove(i: Int) {
        if (i in segs.indices) { segs.removeAt(i); selected = -1; save() }
    }

    fun clear() { segs.clear(); pendingIn = null; selected = -1; save() }
}

/** 区間だけをつないだ MP4 を作る(Media3 Transformer。音声なし)。 */
object VideoExporter {
    /** 注釈を、時刻に合わせて動画に重ねる(その時刻に表示する注釈だけを描いた、コマ全体の透明画像)。 */
    private class AnnOverlay(val anns: List<Obj>, val base: Bitmap?, val w: Int, val h: Int, val offsetMs: Long) : BitmapOverlay() {
        private var key = ""
        private var bmp: Bitmap? = null
        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val t = offsetMs + presentationTimeUs / 1000
            val k = anns.indices.filter { t >= anns[it].fromMs && t <= anns[it].toMs }.joinToString(",")
            var b = bmp
            if (b == null || k != key) {
                b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = AndroidCanvas(b)
                for (i in k.split(",").filter { it.isNotEmpty() }.map { it.toInt() }) Draw.draw(anns[i], c, base)
                bmp = b; key = k
            }
            return b
        }
    }

    fun export(ctx: Context, src: File, segs: List<Seg>, anns: List<Obj>, base: Bitmap?, vw: Int, vh: Int,
               dst: File, onDone: (Boolean, String?) -> Unit): Transformer {
        fun fx(offset: Long): Effects =
            if (anns.isEmpty() || vw <= 0 || vh <= 0) Effects.EMPTY
            else Effects(emptyList(), listOf<Effect>(OverlayEffect(ImmutableList.of<androidx.media3.effect.TextureOverlay>(AnnOverlay(anns, base, vw, vh, offset)))))
        val items = if (segs.isEmpty()) {
            listOf(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(src))).setRemoveAudio(true).setEffects(fx(0)).build())
        } else segs.map { s ->
            val mi = MediaItem.Builder().setUri(Uri.fromFile(src))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.a).setEndPositionMs(s.b).build()
                ).build()
            EditedMediaItem.Builder(mi).setRemoveAudio(true).setEffects(fx(s.a)).build()
        }
        val seq = EditedMediaItemSequence.Builder(*items.toTypedArray()).build()
        val comp = Composition.Builder(seq).build()
        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { onDone(true, null) }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    dst.delete(); onDone(false, exportException.message)
                }
            })
            .build()
        t.start(comp, dst.absolutePath)
        return t
    }

    fun progress(t: Transformer): Int {
        val h = ProgressHolder()
        val st = t.getProgress(h)
        return if (st == Transformer.PROGRESS_STATE_AVAILABLE) h.progress else 0
    }
}

fun fmtMs(ms: Long): String {
    val s = max(0L, ms) / 1000
    val cs = (max(0L, ms) % 1000) / 10
    return "%d:%02d.%02d".format(s / 60, s % 60, cs)
}

/** タイムライン: 区間(青い帯)、IN の仮の印(緑)、いまの位置(橙)。タップ・ドラッグでその位置へ。 */
@Composable
fun Timeline(edit: VideoEdit, pos: Int, dur: Int, onSeek: (Int) -> Unit, modifier: Modifier = Modifier, selObj: Obj? = null, selRev: Int = 0) {
    val d = max(1, dur).toFloat()
    Canvas(
        modifier
            .pointerInput(dur) { detectTapGestures(onTap = { o -> onSeek((o.x / size.width * d).toInt().coerceIn(0, dur)) }) }
            .pointerInput(dur) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume(); onSeek((change.position.x / size.width * d).toInt().coerceIn(0, dur))
                }
            }
    ) {
        val h = size.height; val w = size.width
        if (selRev < 0) return@Canvas
        drawRoundRect(Color(0xFF3A3D42), Offset(0f, h * 0.25f), Size(w, h * 0.5f), androidx.compose.ui.geometry.CornerRadius(6f))
        for ((i, s) in edit.segs.withIndex()) {
            val x1 = s.a / d * w; val x2 = s.b / d * w
            drawRect(if (i == edit.selected) Color(0xFF5BA8FF) else Color(0xFF2E7DD7), Offset(x1, h * 0.25f), Size(max(2f, x2 - x1), h * 0.5f))
        }
        if (selObj != null) {
            val x1 = selObj.fromMs / d * w; val x2 = min(selObj.toMs.toFloat(), d) / d * w
            drawRect(Color(0xFFFFB300).copy(alpha = 0.55f), Offset(x1, h * 0.05f), Size(max(2f, x2 - x1), h * 0.2f))
        }
        edit.pendingIn?.let { p ->
            val x = p / d * w
            drawRect(Color(0xFF3DDC84), Offset(x - 2f, 0f), Size(4f, h))
        }
        val px = (pos / d * w).coerceIn(0f, w)
        drawRect(Color(0xFFFFA726), Offset(px - 2f, 0f), Size(4f, h))
    }
}

/** 下の編集バー: タイムライン、コマ送り、IN / OUT、区間だけ再生、生成、区間の一覧。 */
@Composable
fun EditBar(
    edit: VideoEdit, pos: Int, dur: Int, frameMs: Int, playingSegs: Boolean, exportPct: Int?,
    onSeek: (Int) -> Unit, onPlaySegs: () -> Unit, onStopSegs: () -> Unit, onExport: () -> Unit,
    selObj: Obj? = null, selRev: Int = 0, onAnnotate: () -> Unit = {}, onRange: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    @Composable
    fun Btn(t: String, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit) {
        Box(
            Modifier.padding(horizontal = 2.dp, vertical = 3.dp).clip(RoundedCornerShape(6.dp))
                .background(if (accent) Color(0xFF2E7DD7) else Color(0xFF4A4E55))
                .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) { Text(t, fontSize = 12.sp, color = if (enabled) Color.White else Color(0xFF8A8F96), maxLines = 1) }
    }
    Column(modifier.fillMaxWidth().background(Color(0xFF26282C)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Timeline(edit, pos, dur, onSeek, Modifier.fillMaxWidth().height(34.dp), selObj = selObj, selRev = selRev)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text(fmtMs(pos.toLong()) + " / " + fmtMs(dur.toLong()), fontSize = 12.sp, color = Color(0xFFD0D3D8), modifier = Modifier.padding(end = 8.dp))
            Btn("⏪ 1秒") { onSeek((pos - 1000).coerceAtLeast(0)) }
            Btn("◀ 1コマ") { onSeek((pos - frameMs).coerceAtLeast(0)) }
            Btn("1コマ ▶") { onSeek((pos + frameMs).coerceAtMost(dur)) }
            Btn("1秒 ⏩") { onSeek((pos + 1000).coerceAtMost(dur)) }
            Spacer(Modifier.width(6.dp))
            Btn(if (edit.annotating) "✔ 注釈を終了" else "✏️ 注釈", accent = edit.annotating, onClick = onAnnotate)
            Spacer(Modifier.width(6.dp))
            Btn("[ IN", accent = edit.pendingIn != null) { edit.markIn(pos.toLong()) }
            Btn("OUT ]") { edit.markOut(pos.toLong()) }
            Spacer(Modifier.width(6.dp))
            if (playingSegs) Btn("■ 停止", onClick = onStopSegs)
            else Btn("▶ 区間だけ再生", edit.segs.isNotEmpty(), onClick = onPlaySegs)
            Btn(if (exportPct != null) "書き出し中 $exportPct%" else "🎬 生成…", exportPct == null, accent = true, onClick = onExport)
        }
        if (edit.annotating) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (selObj == null) {
                    Text("左の道具で、このコマに矢印や文字を書き込みます。書いたものを選ぶと、表示する範囲を決められます(ふだんは全体)。",
                        fontSize = 11.sp, color = Color(0xFF9AA0A8), modifier = Modifier.padding(vertical = 4.dp))
                } else {
                    val rangeText = if (selObj.fromMs == 0 && selObj.toMs == Int.MAX_VALUE) "全体"
                        else fmtMs(selObj.fromMs.toLong()) + " – " + (if (selObj.toMs == Int.MAX_VALUE) "最後" else fmtMs(selObj.toMs.toLong()))
                    Text("選んだ注釈の表示: $rangeText", fontSize = 12.sp, color = Color(0xFFD0D3D8), modifier = Modifier.padding(end = 8.dp))
                    Btn("ここから", onClick = { onRange(0) })
                    Btn("ここまで", onClick = { onRange(1) })
                    Btn("全体", onClick = { onRange(2) })
                }
            }
        }
        // 区間の一覧
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            val pi = edit.pendingIn
            if (edit.segs.isEmpty()) {
                Text(
                    if (pi != null) "IN ${fmtMs(pi)} を置きました。OUT を置く位置で「OUT ]」を押します。"
                    else "使う区間を「[ IN」「OUT ]」で置きます。区間がなければ全体を書き出します。",
                    fontSize = 11.sp, color = Color(0xFF9AA0A8), modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                for ((i, s) in edit.segs.withIndex()) {
                    Row(
                        Modifier.padding(end = 6.dp, top = 2.dp, bottom = 2.dp).clip(RoundedCornerShape(6.dp))
                            .border(1.dp, if (i == edit.selected) Color(0xFF5BA8FF) else Color(0xFF555A62), RoundedCornerShape(6.dp))
                            .clickable { edit.selected = i; onSeek(s.a.toInt()) }
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${i + 1}  ${fmtMs(s.a)} – ${fmtMs(s.b)}", fontSize = 11.sp, color = Color.White)
                        Text("✖", fontSize = 12.sp, color = Color(0xFFFF8A80),
                            modifier = Modifier.clickable { edit.remove(i) }.padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                }
                if (pi != null) Text("IN ${fmtMs(pi)}…", fontSize = 11.sp, color = Color(0xFF3DDC84))
            }
        }
    }
}

internal fun minOf2(a: Int, b: Int) = min(a, b)
