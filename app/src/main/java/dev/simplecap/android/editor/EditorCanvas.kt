package dev.simplecap.android.editor

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import dev.simplecap.android.model.Draw
import dev.simplecap.android.model.ObjType
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private val bgColor = Color(0xFF3A3D42)

@Composable
fun EditorCanvas(m: EditorModel, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        EditorCanvasInner(m, Modifier)
        RegionBar(m, Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 8.dp))
    }
}

@Composable
private fun RegionBar(m: EditorModel, modifier: Modifier) {
    val r = m.region ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun toClipboard(bmp: Bitmap?) {
        if (bmp == null) return
        try {
            val dir = java.io.File(ctx.cacheDir, "clip").apply { mkdirs() }
            val f = java.io.File(dir, "clip.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newUri(ctx.contentResolver, "SimpleCap", uri))
            android.widget.Toast.makeText(ctx, "コピーしました", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {}
    }
    @Composable
    fun B(t: String, onClick: () -> Unit) {
        androidx.compose.material3.Text(t, fontSize = 13.sp, color = Color.White,
            modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp))
    }
    androidx.compose.foundation.layout.Row(
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(Color(0xE6282B30)),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        androidx.compose.material3.Text("${r.width().toInt()}×${r.height().toInt()}", fontSize = 12.sp, color = Color(0xFFB0B4BA), modifier = Modifier.padding(start = 12.dp))
        B("📋 コピー") { toClipboard(m.regionBitmap()) }
        B("✂ 切り取り") { toClipboard(m.regionBitmap()); m.regionClearPixels() }
        B("🧩 新しいレイヤへコピー") { m.regionToLayer(false) }
        B("📤 レイヤへ移動") { m.regionToLayer(true) }
        B("🗑 透明に") { m.regionClearPixels() }
        B("✖") { m.clearRegion() }
    }
}

@Composable
private fun EditorCanvasInner(m: EditorModel, modifier: Modifier = Modifier) {
    val dens = LocalDensity.current.density
    LaunchedEffect(dens) { m.density = dens }
    val checkerA = android.graphics.Color.rgb(204, 204, 204)
    val checkerB = android.graphics.Color.WHITE

    Canvas(
        modifier
            .fillMaxSize()
            .background(bgColor)
            .clipToBounds()
            .onSizeChanged { m.setViewSize(it.width, it.height) }
            .pointerInput(m) { gestures(m) }
    ) {
        @Suppress("UNUSED_EXPRESSION") m.rev
        val d = m.doc ?: return@Canvas
        drawIntoCanvas { cv ->
            val c = cv.nativeCanvas
            c.save()
            c.translate(m.panX, m.panY)
            c.scale(m.zoom, m.zoom)
            val bw = d.base.width.toFloat(); val bh = d.base.height.toFloat()
            // 透明部分の市松模様
            val cell = max(8f, 8f * dens) / m.zoom
            val pa = Paint().apply { color = checkerA }
            val pb = Paint().apply { color = checkerB }
            c.save(); c.clipRect(0f, 0f, bw, bh)
            c.drawRect(0f, 0f, bw, bh, pb)
            var yy = 0f; var row = 0
            while (yy < bh) {
                var xx = if (row % 2 == 0) cell else 0f
                while (xx < bw) { c.drawRect(xx, yy, xx + cell, yy + cell, pa); xx += cell * 2 }
                yy += cell; row++
            }
            c.drawBitmap(d.base, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { isFilterBitmap = m.zoom < 1f })
            // 範囲を動かしている最中の中身
            val fb = m.floatBitmap(); val rg0 = m.region
            if (fb != null && rg0 != null) c.drawBitmap(fb, Math.round(rg0.left).toFloat(), Math.round(rg0.top).toFloat(), Paint(Paint.FILTER_BITMAP_FLAG).apply { isFilterBitmap = m.zoom < 1f })
            // 背景サイズの外にはみ出した部分は切り取って見せる(固定モード)
            for (o in d.objs) if (o.visible) Draw.draw(o, c, d.base)
            c.restore()
            c.restore()

            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dens; color = android.graphics.Color.rgb(0, 120, 215) }
            // 画像の外枠
            val fr = RectF(m.panX, m.panY, m.panX + bw * m.zoom, m.panY + bh * m.zoom)
            c.drawRect(fr, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = android.graphics.Color.argb(90, 255, 255, 255) })

            // 選択の枠とハンドル
            val sel = m.selected
            if (sel != null && sel.visible) {
                val r = sel.bounds
                val sr = RectF(m.panX + r.left * m.zoom, m.panY + r.top * m.zoom, m.panX + r.right * m.zoom, m.panY + r.bottom * m.zoom)
                val dash = Paint(sp).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dens, 4f * dens), 0f) }
                if (!sel.isLineType) c.drawRect(sr, dash)
                val hf = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                for (h in sel.handles()) {
                    val hx = m.panX + h.x * m.zoom; val hy = m.panY + h.y * m.zoom
                    c.drawCircle(hx, hy, 6f * dens, hf); c.drawCircle(hx, hy, 6f * dens, sp)
                }
            }
            if (m.bgSelected) {
                val br = m.bgRectNow()
                val bsr = RectF(m.panX + br.left * m.zoom, m.panY + br.top * m.zoom, m.panX + br.right * m.zoom, m.panY + br.bottom * m.zoom)
                c.drawRect(bsr, Paint(sp).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dens, 4f * dens), 0f) })
                val hf = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                for (h in m.bgHandlePoints(br)) {
                    val hx = m.panX + h.x * m.zoom; val hy = m.panY + h.y * m.zoom
                    c.drawCircle(hx, hy, 7f * dens, hf); c.drawCircle(hx, hy, 7f * dens, sp)
                }
            }

            // 選択中の範囲(点線と四隅のアンカー)
            val rg = m.region
            if (rg != null) {
                val rr = RectF(m.panX + rg.left * m.zoom, m.panY + rg.top * m.zoom, m.panX + rg.right * m.zoom, m.panY + rg.bottom * m.zoom)
                c.drawRect(rr, Paint(sp).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dens, 4f * dens), 0f) })
                val hf = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                for ((hx, hy) in listOf(rr.left to rr.top, rr.right to rr.top, rr.right to rr.bottom, rr.left to rr.bottom)) {
                    c.drawCircle(hx, hy, 7f * dens, hf); c.drawCircle(hx, hy, 7f * dens, sp)
                }
            }

            // 範囲(切抜き・カット)のプレビュー
            val a = m.regionStart; val b = m.regionEnd
            if (a != null && b != null) {
                val shade = Paint().apply { color = android.graphics.Color.argb(110, 0, 0, 0) }
                val gray = Paint().apply { color = android.graphics.Color.argb(120, 128, 128, 128) }
                fun sx(x: Float) = m.panX + x * m.zoom
                fun sy(y: Float) = m.panY + y * m.zoom
                when (m.tool) {
                    Tool.Crop -> {
                        val l = sx(min(a.x, b.x)); val t = sy(min(a.y, b.y)); val r = sx(max(a.x, b.x)); val bt = sy(max(a.y, b.y))
                        c.drawRect(fr.left, fr.top, fr.right, t, shade); c.drawRect(fr.left, bt, fr.right, fr.bottom, shade)
                        c.drawRect(fr.left, t, l, bt, shade); c.drawRect(r, t, fr.right, bt, shade)
                        c.drawRect(l, t, r, bt, Paint(sp))
                    }
                    Tool.Select -> c.drawRect(sx(min(a.x, b.x)), sy(min(a.y, b.y)), sx(max(a.x, b.x)), sy(max(a.y, b.y)),
                        Paint(sp).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dens, 4f * dens), 0f) })
                    Tool.CutV -> c.drawRect(fr.left, sy(min(a.y, b.y)), fr.right, sy(max(a.y, b.y)), gray)
                    Tool.CutH -> c.drawRect(sx(min(a.x, b.x)), fr.top, sx(max(a.x, b.x)), fr.bottom, gray)
                    else -> {}
                }
            }
        }
        // スクロールバー(画像が表示領域より大きいときだけ)
        val thick = 6f * m.density
        val barColor = androidx.compose.ui.graphics.Color(0xB0606468)
        val vt = m.vThumb()
        if (vt != null) drawRoundRect(barColor, Offset(size.width - thick - 3f * m.density, vt.first), androidx.compose.ui.geometry.Size(thick, vt.second), androidx.compose.ui.geometry.CornerRadius(thick / 2))
        val ht = m.hThumb()
        if (ht != null) drawRoundRect(barColor, Offset(ht.first, size.height - thick - 3f * m.density), androidx.compose.ui.geometry.Size(ht.second, thick), androidx.compose.ui.geometry.CornerRadius(thick / 2))
    }
}

/** 1 本指=ツール操作、2 本指=拡大縮小・移動、マウス: ホイール=スクロール、Ctrl+ホイール=拡大縮小、中ボタン=移動、右クリック=選択に戻る。 */
private suspend fun PointerInputScope.gestures(m: EditorModel) {
    while (true) {
        awaitPointerEventScope {
            val first = awaitPointerEvent(PointerEventPass.Main)
            // ホイール
            if (first.type == PointerEventType.Scroll) {
                val ch = first.changes.first()
                val dy = ch.scrollDelta.y; val dx = ch.scrollDelta.x
                if (first.keyboardModifiers.isCtrlPressed) {
                    m.setZoomAt(m.zoom * (if (dy < 0) 1.15f else 1f / 1.15f), ch.position.x, ch.position.y)
                } else {
                    val k = 60f * m.density
                    if (first.keyboardModifiers.isShiftPressed) m.panBy(-dy * k, -dx * k) else m.panBy(-dx * k, -dy * k)
                }
                ch.consume()
                return@awaitPointerEventScope
            }
            val down = first.changes.firstOrNull { it.pressed && !it.previousPressed } ?: return@awaitPointerEventScope
            val isMouse = down.type == PointerType.Mouse
            val buttons = first.buttons
            down.consume()

            // マウスの右クリック=選択ツールに戻す / 中ボタン=移動
            if (isMouse && buttons.isSecondaryPressed) {
                if (m.tool != Tool.Select) m.selectTool(Tool.Select)
                waitUp()
                return@awaitPointerEventScope
            }
            if (isMouse && buttons.isTertiaryPressed) {
                var prev = down.position
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Main)
                    val c = e.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    m.panBy(c.position.x - prev.x, c.position.y - prev.y); prev = c.position; c.consume()
                }
                return@awaitPointerEventScope
            }

            // 端のスクロールバーをつかんで動かす
            val strip = 28f * m.density
            val onV = m.vThumb() != null && down.position.x >= m.viewW - strip
            val onH = !onV && m.hThumb() != null && down.position.y >= m.viewH - strip
            if (onV || onH) {
                if (onV) m.dragV(down.position.y) else m.dragH(down.position.x)
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Main)
                    val c = e.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    if (onV) m.dragV(c.position.y) else m.dragH(c.position.x)
                    c.consume()
                }
                return@awaitPointerEventScope
            }

            m.onDown(down.position.x, down.position.y)
            var pinching = false
            var lastC = Offset.Zero; var lastD = 0f
            var lastPos = down.position
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Main)
                val pressed = e.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    if (!pinching) m.onUp(lastPos.x, lastPos.y)
                    e.changes.forEach { it.consume() }
                    break
                }
                if (pressed.size >= 2) {
                    if (!pinching) { pinching = true; m.cancelDrag(); lastC = Offset.Zero; lastD = 0f }
                    val p1 = pressed[0].position; val p2 = pressed[1].position
                    val cen = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)
                    val dist = hypot(p1.x - p2.x, p1.y - p2.y)
                    if (lastD > 0f) {
                        m.panBy(cen.x - lastC.x, cen.y - lastC.y)
                        if (dist > 0f) m.setZoomAt(m.zoom * dist / lastD, cen.x, cen.y)
                    }
                    lastC = cen; lastD = dist
                    e.changes.forEach { it.consume() }
                    continue
                }
                if (pinching) {
                    // 指が 1 本に戻ったら、全部離れるまで何もしない
                    e.changes.forEach { it.consume() }
                    continue
                }
                val c = pressed[0]
                lastPos = c.position
                m.onMove(c.position.x, c.position.y)
                c.consume()
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.waitUp() {
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Main)
        if (e.changes.none { it.pressed }) break
        e.changes.forEach { it.consume() }
    }
}
