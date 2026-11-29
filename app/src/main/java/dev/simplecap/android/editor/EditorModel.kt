package dev.simplecap.android.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.simplecap.android.Prefs
import dev.simplecap.android.model.Doc
import dev.simplecap.android.model.Draw
import dev.simplecap.android.model.ImageOps
import dev.simplecap.android.model.Obj
import dev.simplecap.android.model.ObjType
import dev.simplecap.android.model.PointF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Tool(val emoji: String, val label: String, val hint: String) {
    Select("⬚", "選択", "選択・移動。ダブルタップで文字を編集"),
    Arrow("➡️", "矢印", "ドラッグで矢印"),
    Line("➖", "線", "ドラッグで直線"),
    Rect("⬜", "四角", "ドラッグで四角形"),
    Ellipse("⭕", "楕円", "ドラッグで楕円"),
    Text("🅰️", "文字", "タップした位置に文字を入力"),
    BalloonPointer("💬", "吹出し", "引き出し線つき吹き出し。矢印の先のハンドルで指し先を移動"),
    BalloonArrow("👉", "矢印型", "矢印型の吹き出し。右→左にドラッグすると左向き"),
    Number("🔢", "番号", "タップするたびに 1, 2, 3 … と増える番号"),
    NumberPin("📍", "ピン", "ドラッグした方向に先端が向く番号ピン"),
    Highlight("🖍️", "蛍光", "蛍光ペン"),
    Mosaic("▦", "ぼかし", "モザイク。太さでブロックの大きさを変更"),
    Crop("✂️", "切抜き", "ドラッグした範囲を残す"),
    CutV("↕️", "縦カット", "上下にドラッグした範囲を切り取って上下を詰める"),
    CutH("↔️", "横カット", "左右にドラッグした範囲を切り取って左右を詰める"),
    Fill("🪣", "塗り", "タップした所と似た色の範囲を塗る"),
    ClearColor("🪄", "透明化", "タップした色を透明にする(背景画像)");
}

private class Snap(val base: Bitmap, val objs: List<Obj>, val userBg: Rect)

class TextRequest(val obj: Obj, val isNew: Boolean)

class EditorModel(private val prefs: Prefs) {
    var doc by mutableStateOf<Doc?>(null)
    /** 描き直しの合図。変更のたびに +1。 */
    var rev by mutableIntStateOf(0)
    var tool by mutableStateOf(Tool.Select)
    var selected by mutableStateOf<Obj?>(null)
    var bgSelected by mutableStateOf(false)
    var textRequest by mutableStateOf<TextRequest?>(null)
    var status by mutableStateOf("")

    // 現在のプロパティ(選択がなければ次に描くものに使う)
    var curStroke by mutableIntStateOf(Color.rgb(255, 69, 69))
    var curFill by mutableIntStateOf(Color.TRANSPARENT)
    var curFillAlpha by mutableIntStateOf(0)
    var curWidth by mutableFloatStateOf(4f)
    var curFont by mutableFloatStateOf(28f)
    var curDash by mutableIntStateOf(0)
    var curBoth by mutableStateOf(false)
    var tolerance by mutableIntStateOf(15)

    // 表示
    var zoom by mutableFloatStateOf(1f)
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)
    var viewW = 0
    var viewH = 0
    var density = 1f

    // ドラッグ中の一時表示
    var regionStart: PointF? = null
    var regionEnd: PointF? = null
    private var lastSx = 0f
    private var lastSy = 0f
    private var dragMode = 0         // 0=なし 1=作成 2=移動 3=ハンドル 4=範囲
    private var dragObj: Obj? = null
    private var dragHandle = -1
    private var last = PointF(0f, 0f)
    private var downAt = PointF(0f, 0f)
    private var undoPushed = false
    private var lastTapTime = 0L
    private var lastTapObj: Obj? = null

    private val undoStack = ArrayDeque<Snap>()
    private val redoStack = ArrayDeque<Snap>()

    init { loadToolStyle(Tool.Select) }

    fun touch() { rev++ }

    // ---------------- ドキュメント ----------------
    fun open(d: Doc?) {
        doc = d
        selected = null; bgSelected = false; floatBmp = null; region = null
        undoStack.clear(); redoStack.clear()
        regionStart = null; regionEnd = null
        if (d != null) fitAll()
        touch()
    }

    private fun mark() { doc?.dirty = true; touch() }

    private fun snap(): Snap? {
        val d = doc ?: return null
        return Snap(d.base, d.objs.map { it.clone() }, Rect(d.userBg))
    }

    fun pushUndo() {
        commitFloat()
        val s = snap() ?: return
        undoStack.addLast(s); if (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun restore(s: Snap) {
        val d = doc ?: return
        d.base = s.base; d.objs.clear(); d.objs.addAll(s.objs.map { it.clone() }); d.userBg = Rect(s.userBg)
        selected = null; bgSelected = false; floatBmp = null; region = null
        mark()
    }

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun undo() {
        commitFloat()
        val s = undoStack.removeLastOrNull() ?: return
        snap()?.let { redoStack.addLast(it) }
        restore(s)
    }

    fun redo() {
        commitFloat()
        val s = redoStack.removeLastOrNull() ?: return
        snap()?.let { undoStack.addLast(it) }
        restore(s)
    }

    // ---------------- 表示(座標変換) ----------------
    fun toImage(sx: Float, sy: Float) = PointF((sx - panX) / zoom, (sy - panY) / zoom)

    fun setViewSize(w: Int, h: Int) {
        val first = viewW == 0
        viewW = w; viewH = h
        if (first && doc != null) fitAll()
    }

    fun fitAll() {
        val d = doc ?: return
        if (viewW <= 0 || viewH <= 0) return
        val m = 24f * density
        val z = min((viewW - m) / d.base.width, (viewH - m) / d.base.height)
        setZoomAt(z, viewW / 2f, viewH / 2f, center = true)
    }

    fun setZoomAt(z: Float, sx: Float, sy: Float, center: Boolean = false) {
        val d = doc ?: return
        val nz = z.coerceIn(0.05f, 16f)
        if (center) {
            zoom = nz
            panX = (viewW - d.base.width * nz) / 2f
            panY = (viewH - d.base.height * nz) / 2f
        } else {
            val ix = (sx - panX) / zoom; val iy = (sy - panY) / zoom
            zoom = nz
            panX = sx - ix * nz; panY = sy - iy * nz
        }
        touch()
    }

    fun zoomBy(f: Float) = setZoomAt(zoom * f, viewW / 2f, viewH / 2f)

    fun panBy(dx: Float, dy: Float) { panX += dx; panY += dy; touch() }

    // ---- スクロールバー(画像が表示領域より大きいときだけ) ----
    private fun barPad() = 4f * density

    /** 縦バーのつまみ: (上端, 長さ) を px で。収まっているときは null。 */
    fun vThumb(): Pair<Float, Float>? {
        val d = doc ?: return null
        val ch = d.base.height * zoom
        if (ch <= viewH + 1f || viewH <= 0) return null
        val track = viewH - 2 * barPad()
        val len = maxOf(36f * density, track * viewH / ch).coerceAtMost(track)
        val f = ((-panY) / (ch - viewH)).coerceIn(0f, 1f)
        return (barPad() + (track - len) * f) to len
    }

    fun hThumb(): Pair<Float, Float>? {
        val d = doc ?: return null
        val cw = d.base.width * zoom
        if (cw <= viewW + 1f || viewW <= 0) return null
        val track = viewW - 2 * barPad()
        val len = maxOf(36f * density, track * viewW / cw).coerceAtMost(track)
        val f = ((-panX) / (cw - viewW)).coerceIn(0f, 1f)
        return (barPad() + (track - len) * f) to len
    }

    /** つまみの中心が y に来るようにスクロール。 */
    fun dragV(y: Float) {
        val d = doc ?: return
        val len = vThumb()?.second ?: return
        val ch = d.base.height * zoom
        val track = viewH - 2 * barPad()
        val f = ((y - barPad() - len / 2) / (track - len).coerceAtLeast(1f)).coerceIn(0f, 1f)
        panY = -f * (ch - viewH); touch()
    }

    fun dragH(x: Float) {
        val d = doc ?: return
        val len = hThumb()?.second ?: return
        val cw = d.base.width * zoom
        val track = viewW - 2 * barPad()
        val f = ((x - barPad() - len / 2) / (track - len).coerceAtLeast(1f)).coerceIn(0f, 1f)
        panX = -f * (cw - viewW); touch()
    }

    // ---------------- ツール ----------------
    fun selectTool(t: Tool) {
        clearRegion()
        tool = t
        if (t != Tool.Select) { selected = null; bgSelected = false }
        regionStart = null; regionEnd = null
        loadToolStyle(t)
        touch()
    }

    /** ツールごとに記憶したサイズを呼び出す(PC 版の LoadToolStyle)。 */
    private fun loadToolStyle(t: Tool) {
        val k = "tool.${t.name}"
        if (prefs.int("$k.has", 0) == 1) {
            curWidth = prefs.float("$k.w", curWidth)
            curFont = prefs.float("$k.f", curFont)
            curDash = prefs.int("$k.d", curDash)
        } else {
            when (t) {
                Tool.Highlight -> { curWidth = 0f }
                Tool.Mosaic -> { curWidth = 5f }
                Tool.Number, Tool.NumberPin -> { curFont = 28f }
                else -> if (curWidth == 0f || curWidth == 5f) curWidth = 4f
            }
        }
    }

    private fun saveToolStyle() {
        val k = "tool.${tool.name}"
        prefs.putInt("$k.has", 1); prefs.putFloat("$k.w", curWidth); prefs.putFloat("$k.f", curFont); prefs.putInt("$k.d", curDash)
    }

    fun select(o: Obj?) {
        selected = o; if (o != null) bgSelected = false
        syncFromSelected()
        touch()
    }

    fun selectBg(b: Boolean) { bgSelected = b; if (b) selected = null; touch() }

    // ---- 範囲選択(背景の一部): 何もないところをドラッグ ----
    var region by mutableStateOf<RectF?>(null); private set
    private var floatBmp: Bitmap? = null          // 動かしている最中の中身(元の場所は透明にしてある)
    fun floatBitmap(): Bitmap? = floatBmp
    private var regionFixed = PointF(0f, 0f)

    private fun rf(x: Float) = Math.round(x).toFloat()

    private fun regionRect(a: PointF, b: PointF): RectF {
        val d = doc ?: return RectF()
        val bw = d.base.width.toFloat(); val bh = d.base.height.toFloat()
        return RectF(rf(max(0f, min(a.x, b.x))), rf(max(0f, min(a.y, b.y))), rf(min(bw, max(a.x, b.x))), rf(min(bh, max(a.y, b.y))))
    }

    private fun regionInts(): Rect? {
        val d = doc ?: return null
        val r = region ?: return null
        val l = Math.round(r.left).coerceIn(0, d.base.width - 1); val t = Math.round(r.top).coerceIn(0, d.base.height - 1)
        val rr = Math.round(r.right).coerceIn(l + 1, d.base.width); val bb = Math.round(r.bottom).coerceIn(t + 1, d.base.height)
        return Rect(l, t, rr, bb)
    }

    private fun regionCornerAt(sx: Float, sy: Float): Int {
        val r = region ?: return -1
        val cs = listOf(PointF(r.left, r.top), PointF(r.right, r.top), PointF(r.right, r.bottom), PointF(r.left, r.bottom))
        val rad = 24f * density
        var best = -1; var bd = Float.MAX_VALUE
        for (i in cs.indices) {
            val dx = panX + cs[i].x * zoom - sx; val dy = panY + cs[i].y * zoom - sy
            val dd = dx * dx + dy * dy
            if (dd <= rad * rad && dd < bd) { bd = dd; best = i }
        }
        return best
    }

    /** 動かしていた中身を背景に戻す(確定)。 */
    fun commitFloat() {
        val fb = floatBmp ?: return
        val d = doc ?: return
        floatBmp = null
        val r = region ?: return
        val nb = d.base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(nb).drawBitmap(fb, rf(r.left), rf(r.top), null)
        d.base = nb; d.dirty = true
    }

    fun clearRegion() {
        commitFloat()
        if (region != null) { region = null; touch() }
    }

    private fun clearArea(ir: Rect) {
        val d = doc ?: return
        val nb = d.base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(nb).drawRect(ir, android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) })
        d.base = nb
    }

    private fun liftRegion() {
        val d = doc ?: return
        val ir = regionInts() ?: return
        floatBmp = Bitmap.createBitmap(d.base, ir.left, ir.top, ir.width(), ir.height()).copy(Bitmap.Config.ARGB_8888, false)
        clearArea(ir)
        d.dirty = true
    }

    /** 範囲の中身の画像(背景だけ)。 */
    fun regionBitmap(): Bitmap? {
        commitFloat()
        val d = doc ?: return null
        val ir = regionInts() ?: return null
        return Bitmap.createBitmap(d.base, ir.left, ir.top, ir.width(), ir.height()).copy(Bitmap.Config.ARGB_8888, false)
    }

    /** 範囲を透明にする(Delete)。 */
    fun regionClearPixels() {
        commitFloat(); pushUndo()
        val ir = regionInts() ?: return
        clearArea(ir); mark()
    }

    /** 選択中のレイヤだけを描いた画像(切り取り・コピー用)。 */
    private fun layerBitmap(o: Obj): Bitmap? {
        val d = doc ?: return null
        val b = RectF(o.bounds)
        if (o.type == ObjType.BalloonPointer) b.union(o.p3.x, o.p3.y)
        val pad = if (o.type == ObjType.Image || o.type == ObjType.Mosaic) 0f else o.width / 2f + 12f
        b.inset(-pad, -pad)
        val w = Math.ceil(b.width().toDouble()).toInt().coerceIn(1, 8000)
        val h = Math.ceil(b.height().toDouble()).toInt().coerceIn(1, 8000)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(-b.left, -b.top)
        Draw.draw(o, c, d.base)
        return bmp
    }

    /**
     * 切り取り: 範囲があれば、その中を透明にして画像を返す。範囲がなくレイヤを選んでいれば、そのレイヤを消して画像を返す。
     * どちらもなければ null。
     */
    fun cutBitmap(): Bitmap? {
        if (region != null) {
            val b = regionBitmap() ?: return null
            regionClearPixels()
            return b
        }
        val o = selected ?: return null
        val b = layerBitmap(o) ?: return null
        deleteSelected()
        return b
    }

    /** 範囲を新しいレイヤにする。cut=true なら元の場所は透明にする。 */
    fun regionToLayer(cut: Boolean) {
        val d = doc ?: return
        val bmp = regionBitmap() ?: return
        val ir = regionInts() ?: return
        pushUndo()
        if (cut) clearArea(ir)
        val o = Obj(ObjType.Image)
        o.img = bmp
        o.p1 = PointF(ir.left.toFloat(), ir.top.toFloat()); o.p2 = PointF(ir.right.toFloat(), ir.bottom.toFloat())
        d.objs.add(o); selected = o; region = null; mark()
    }

    // ---- 背景サイズの変更(四隅+四辺のアンカー) ----
    // 0=左上 1=上 2=右上 3=右 4=右下 5=下 6=左下 7=左
    var bgResizing by mutableStateOf(false); private set
    private var bgHandle = -1
    private var bgRectF = RectF()
    private var downSx = 0f
    private var downSy = 0f

    /** 今の背景の範囲(画像座標)。操作中はドラッグ中の矩形。 */
    fun bgRectNow(): RectF {
        if (bgResizing) return RectF(bgRectF)
        val d = doc ?: return RectF()
        return if (d.userBg.isEmpty) RectF(0f, 0f, d.base.width.toFloat(), d.base.height.toFloat()) else RectF(d.userBg)
    }

    fun bgHandlePoints(r: RectF): List<PointF> {
        val cx = (r.left + r.right) / 2f; val cy = (r.top + r.bottom) / 2f
        return listOf(PointF(r.left, r.top), PointF(cx, r.top), PointF(r.right, r.top), PointF(r.right, cy),
            PointF(r.right, r.bottom), PointF(cx, r.bottom), PointF(r.left, r.bottom), PointF(r.left, cy))
    }

    private fun bgHandleAt(sx: Float, sy: Float): Int {
        if (!bgSelected || doc == null) return -1
        val hs = bgHandlePoints(bgRectNow())
        val rad = 24f * density
        var best = -1; var bd = Float.MAX_VALUE
        for (i in hs.indices) {
            val dx = panX + hs[i].x * zoom - sx; val dy = panY + hs[i].y * zoom - sy
            val dd = dx * dx + dy * dy
            if (dd <= rad * rad && dd < bd) { bd = dd; best = i }
        }
        return best
    }

    private fun moveBgResize(p: PointF) {
        var l = bgRectF.left; var t = bgRectF.top; var r = bgRectF.right; var b = bgRectF.bottom
        val px = Math.round(p.x).toFloat(); val py = Math.round(p.y).toFloat()
        if (bgHandle == 0 || bgHandle == 6 || bgHandle == 7) l = min(px, r - 1)
        if (bgHandle == 2 || bgHandle == 3 || bgHandle == 4) r = max(px, l + 1)
        if (bgHandle == 0 || bgHandle == 1 || bgHandle == 2) t = min(py, b - 1)
        if (bgHandle == 4 || bgHandle == 5 || bgHandle == 6) b = max(py, t + 1)
        bgRectF = RectF(l, t, r, b)
    }

    private fun endBgResize() {
        val d = doc ?: return
        bgResizing = false
        val nl = Math.round(bgRectF.left); val nt = Math.round(bgRectF.top)
        val nw = Math.round(bgRectF.right) - nl; val nh = Math.round(bgRectF.bottom) - nt
        val same = nl == 0 && nt == 0 && nw == d.base.width && nh == d.base.height
        if (same || nw < 1 || nh < 1 || nw.toLong() * nh > 20000L * 20000L || nw > 30000 || nh > 30000) { touch(); return }
        pushUndo()
        val nb = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)   // 広げた部分は透明
        Canvas(nb).drawBitmap(d.base, -nl.toFloat(), -nt.toFloat(), null)
        d.base = nb
        d.userBg = Rect()
        for (o in d.objs) o.offset(-nl.toFloat(), -nt.toFloat())
        // 画面上で画像が飛ばないように位置を合わせる
        panX += nl * zoom; panY += nt * zoom
        mark()
    }

    private fun syncFromSelected() {
        val o = selected ?: return
        curStroke = o.stroke; curFill = o.fill
        curFillAlpha = Color.alpha(o.fill) * 100 / 255
        curWidth = o.width; curFont = o.fontSize; curDash = o.dash; curBoth = o.bothEnds
    }

    private var coalesceKey = ""
    private var coalesceTime = 0L
    /** スライダーなど連続する変更を 1 回の取り消しにまとめる。 */
    private fun pushUndoCoalesced(key: String) {
        val now = System.currentTimeMillis()
        if (key != coalesceKey || now - coalesceTime > 800) pushUndo()
        coalesceKey = key; coalesceTime = now
    }

    fun applyProps(stroke: Int? = null, fill: Int? = null, width: Float? = null, font: Float? = null) {
        val o = selected
        if (o != null) pushUndoCoalesced("p" + (stroke != null) + (fill != null) + (width != null) + (font != null))
        if (stroke != null) { curStroke = stroke; o?.stroke = stroke }
        if (fill != null) { curFill = fill; curFillAlpha = Color.alpha(fill) * 100 / 255; o?.fill = fill }
        if (width != null) { curWidth = width; o?.width = width }
        if (font != null) { curFont = font; o?.fontSize = font; if (o != null) Draw.fitText(o) }
        if (o != null) mark() else touch()
        if (width != null || font != null) saveToolStyle()
    }

    fun setFillAlpha(pct: Int) {
        curFillAlpha = pct
        var f = curFill
        if (Color.alpha(f) == 0 && Color.red(f) == 0 && Color.green(f) == 0 && Color.blue(f) == 0) f = Color.WHITE
        applyProps(fill = Color.argb(pct * 255 / 100, Color.red(f), Color.green(f), Color.blue(f)))
    }

    fun applyDash(d: Int) {
        curDash = d
        selected?.let { pushUndo(); it.dash = d; mark() } ?: touch()
        saveToolStyle()
    }

    fun applyBoth(b: Boolean) {
        curBoth = b
        selected?.let { if (it.type == ObjType.Arrow) { pushUndo(); it.bothEnds = b; mark() } } ?: touch()
    }

    // ---------------- 入力(画像座標) ----------------
    private fun tol() = 12f * density / zoom

    private fun newObj(t: Tool, p: PointF): Obj? {
        val type = when (t) {
            Tool.Arrow -> ObjType.Arrow
            Tool.Line -> ObjType.Line
            Tool.Rect -> ObjType.Rect
            Tool.Ellipse -> ObjType.Ellipse
            Tool.BalloonPointer -> ObjType.BalloonPointer
            Tool.BalloonArrow -> ObjType.BalloonArrow
            Tool.NumberPin -> ObjType.NumberPin
            Tool.Highlight -> ObjType.Highlight
            Tool.Mosaic -> ObjType.Mosaic
            else -> return null
        }
        val o = Obj(type)
        o.p1 = p; o.p2 = p; o.p3 = p
        o.stroke = curStroke; o.fill = curFill; o.width = curWidth; o.fontSize = curFont; o.dash = curDash
        o.bothEnds = type == ObjType.Arrow && curBoth
        if (o.isBalloon) { o.stroke = Color.WHITE; if (Color.alpha(o.fill) == 0) o.fill = Color.rgb(255, 69, 69) }
        if (type == ObjType.Highlight) { o.stroke = if (Color.alpha(curStroke) == 255) Color.argb(255, Color.red(curStroke), Color.green(curStroke), Color.blue(curStroke)) else curStroke }
        return o
    }

    /** 指(マウス左ボタン)が触れた。screen 座標。 */
    fun onDown(sx: Float, sy: Float) {
        val d = doc ?: return
        val p = toImage(sx, sy)
        last = p; downAt = p; undoPushed = false; dragMode = 0; dragObj = null
        when (tool) {
            Tool.Select -> {
                downSx = sx; downSy = sy
                val rg = region
                if (rg != null) {
                    val ch = regionCornerAt(sx, sy)
                    if (ch >= 0) {
                        commitFloat()
                        val r = region ?: rg
                        regionFixed = when (ch) { 0 -> PointF(r.right, r.bottom); 1 -> PointF(r.left, r.bottom); 2 -> PointF(r.left, r.top); else -> PointF(r.right, r.top) }
                        dragMode = 10; touch(); return
                    }
                    if (rg.contains(p.x, p.y)) { dragMode = 11; return }
                    clearRegion()   // 範囲の外=確定して選択を外す
                }
                val bh = bgHandleAt(sx, sy)
                if (bh >= 0) {
                    bgRectF = bgRectNow(); bgHandle = bh; bgResizing = true; dragMode = 8
                    touch(); return
                }
                val sel = selected
                if (sel != null) {
                    val hs = sel.handles()
                    for (i in hs.indices) {
                        if (abs(hs[i].x - p.x) <= tol() && abs(hs[i].y - p.y) <= tol()) {
                            dragMode = 3; dragObj = sel; dragHandle = i; return
                        }
                    }
                }
                val hit = d.objs.lastOrNull { it.hitTest(p, tol()) }
                if (hit != null) {
                    select(hit); dragMode = 2; dragObj = hit
                } else {
                    // 何もないところ: タップ=背景を選択(アンカーが出る)。画面の移動は 2 本指
                    selected = null; bgSelected = false
                    dragMode = 7; lastSx = sx; lastSy = sy
                    touch()
                }
            }
            Tool.Text -> {
                // 指を離したときに入力ダイアログを出す(onUp)
                dragMode = 5
            }
            Tool.Number -> {
                pushUndo(); undoPushed = true
                val o = Obj(ObjType.Number)
                o.p1 = p; o.p2 = p
                o.stroke = Color.WHITE; o.fill = if (Color.alpha(curFill) > 0) curFill else Color.rgb(255, 69, 69)
                o.fontSize = curFont
                val next = (d.objs.filter { it.isNumber }.mapNotNull { it.text.toIntOrNull() }.maxOrNull() ?: 0) + 1
                o.text = next.toString()
                d.objs.add(o); selected = o; dragMode = 6; dragObj = o
                mark()
            }
            Tool.Crop, Tool.CutV, Tool.CutH -> {
                dragMode = 4; regionStart = p; regionEnd = p; touch()
            }
            Tool.Fill -> {
                pushUndo()
                val col = if (Color.alpha(curFill) > 0) curFill else curStroke
                d.base = ImageOps.floodFill(d.base, p.x.toInt(), p.y.toInt(), col, tolerance * 255 / 100)
                mark()
            }
            Tool.ClearColor -> {
                if (p.x >= 0 && p.y >= 0 && p.x < d.base.width && p.y < d.base.height) {
                    pushUndo()
                    val key = d.base.getPixel(p.x.toInt(), p.y.toInt())
                    d.base = ImageOps.makeColorTransparent(d.base, key, tolerance * 255 / 100)
                    mark()
                }
            }
            else -> {
                val o = newObj(tool, p) ?: return
                dragMode = 1; dragObj = o
            }
        }
    }

    fun onMove(sx: Float, sy: Float) {
        val d = doc ?: return
        val p = toImage(sx, sy)
        when (dragMode) {
            1 -> {
                val o = dragObj ?: return
                if (!undoPushed && (abs(p.x - downAt.x) > 2 || abs(p.y - downAt.y) > 2)) {
                    pushUndo(); undoPushed = true
                    d.objs.add(o); selected = o
                }
                o.p2 = p
                if (o.type == ObjType.BalloonPointer || o.type == ObjType.BalloonArrow) {
                    val r = o.bounds
                    o.p3 = PointF(r.centerX() + r.width() * 0.6f, r.bottom + 40f)
                }
                mark()
            }
            2 -> {
                val o = dragObj ?: return
                val dx = p.x - last.x; val dy = p.y - last.y
                if (!undoPushed && (abs(p.x - downAt.x) > 2 || abs(p.y - downAt.y) > 2)) { pushUndo(); undoPushed = true }
                if (undoPushed) { o.offset(dx, dy); last = p; mark() }
            }
            3 -> {
                val o = dragObj ?: return
                if (!undoPushed) { pushUndo(); undoPushed = true }
                o.moveHandle(dragHandle, p)
                if (o.type == ObjType.Text) Draw.fitText(o)
                mark()
            }
            7 -> {
                // 何もないところをドラッグ=範囲選択の開始(画面の移動は 2 本指)
                if (abs(sx - downSx) > 10f * density || abs(sy - downSy) > 10f * density) {
                    dragMode = 9; regionStart = downAt; regionEnd = p; bgSelected = false; touch()
                }
            }
            9 -> { regionEnd = p; touch() }
            10 -> {
                val r = regionRect(regionFixed, p)
                if (r.width() >= 1f && r.height() >= 1f) { region = r; touch() }
            }
            11 -> {
                val r = region ?: return
                if (floatBmp == null) {
                    if (abs(p.x - downAt.x) <= tol() && abs(p.y - downAt.y) <= tol()) return
                    pushUndo(); liftRegion()
                }
                val dx = p.x - last.x; val dy = p.y - last.y; last = p
                val w = r.width(); val h = r.height()
                val nl = (r.left + dx).coerceIn(0f, max(0f, d.base.width - w)); val nt = (r.top + dy).coerceIn(0f, max(0f, d.base.height - h))
                region = RectF(nl, nt, nl + w, nt + h); touch()
            }
            8 -> { moveBgResize(p); touch() }
            4 -> { regionEnd = p; touch() }
            6 -> {
                // 番号は置いたあと、ドラッグで位置を微調整できる
                val o = dragObj ?: return
                val dx = p.x - last.x; val dy = p.y - last.y
                o.offset(dx, dy); last = p; mark()
            }
        }
    }

    fun onUp(sx: Float, sy: Float) {
        val d = doc ?: return
        val p = toImage(sx, sy)
        val now = System.currentTimeMillis()
        when (dragMode) {
            1 -> {
                val o = dragObj
                if (o != null && undoPushed) {
                    // 小さすぎる図形は捨てる
                    val r = o.bounds
                    val tiny = (o.isLineType && max(r.width(), r.height()) < 4) || (!o.isLineType && !o.isNumber && (r.width() < 4 || r.height() < 4))
                    if (tiny) { d.objs.remove(o); selected = null; undoStack.removeLastOrNull() }
                    else if (o.isBalloon) {
                        // 吹き出しはドラッグ後にすぐ文字を入れる
                        if (r.width() < 40 || r.height() < 24) {
                            o.p2 = PointF(o.p1.x + 160f, o.p1.y + 70f)
                            o.p3 = PointF(o.p1.x + 100f, o.p1.y + 140f)
                        }
                        textRequest = TextRequest(o, true)
                    } else if (o.type == ObjType.NumberPin && o.text.isEmpty()) {
                        o.text = ((d.objs.filter { it.isNumber }.mapNotNull { it.text.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                    }
                    mark()
                } else if (o != null && o.type == ObjType.NumberPin) {
                    // タップだけでもピンを置く
                    pushUndo()
                    o.p2 = PointF(o.p1.x + 1f, o.p1.y)
                    o.text = ((d.objs.filter { it.isNumber }.mapNotNull { it.text.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                    o.fontSize = curFont
                    d.objs.add(o); selected = o; mark()
                }
            }
            2 -> {
                val o = dragObj
                if (o != null && !undoPushed) {
                    // タップ:ダブルタップで文字編集
                    if (o === lastTapObj && now - lastTapTime < 400 && o.hasText) {
                        textRequest = TextRequest(o, false); lastTapObj = null
                    } else { lastTapObj = o; lastTapTime = now }
                }
            }
            8 -> endBgResize()
            7 -> selectBg(true)   // 動かさずに離した=背景を選ぶ(アンカーが出る)
            9 -> {
                val a = regionStart; val b = regionEnd
                if (a != null && b != null) {
                    val r = regionRect(a, b)
                    if (r.width() >= 4f && r.height() >= 4f) { region = r; selected = null; bgSelected = false }
                    else selectBg(true)
                }
            }
            4 -> applyRegion()
            5 -> {
                if (abs(p.x - downAt.x) < tol() && abs(p.y - downAt.y) < tol()) {
                    val o = Obj(ObjType.Text)
                    o.p1 = downAt; o.stroke = curStroke; o.fill = curFill; o.fontSize = curFont; o.dash = curDash
                    textRequest = TextRequest(o, true)
                }
            }
        }
        dragMode = 0; dragObj = null
        regionStart = null; regionEnd = null
        touch()
    }

    /** 2 本目の指が来たとき: 作りかけの操作を取り消す。 */
    fun cancelDrag() {
        val d = doc
        if (d != null && dragMode == 1 && undoPushed) {
            dragObj?.let { d.objs.remove(it) }; selected = null; undoStack.removeLastOrNull()
        } else if (d != null && (dragMode == 2 || dragMode == 3) && undoPushed) {
            undoStack.removeLastOrNull()?.let { restore(it) }
        }
        if (dragMode == 8) bgResizing = false
        dragMode = 0; dragObj = null; regionStart = null; regionEnd = null
        touch()
    }

    fun isDragging() = dragMode != 0

    fun commitText(req: TextRequest, text: String) {
        val d = doc ?: return
        val o = req.obj
        if (req.isNew) {
            if (text.isEmpty()) { textRequest = null; return }
            if (!d.objs.contains(o)) { if (!undoPushed || o.type == ObjType.Text) pushUndo(); d.objs.add(o) }
        } else pushUndo()
        o.text = text
        if (o.type == ObjType.Text) Draw.fitText(o)
        selected = o
        textRequest = null
        mark()
    }

    fun cancelText(req: TextRequest) {
        val d = doc
        if (req.isNew && d != null && req.obj.isBalloon && req.obj.text.isEmpty()) {
            // 文字なしでも吹き出し自体は残す
        }
        textRequest = null
    }

    // ---------------- 範囲操作 ----------------
    private fun applyRegion() {
        val d = doc ?: return
        val a = regionStart ?: return; val b = regionEnd ?: return
        val bw = d.base.width; val bh = d.base.height
        when (tool) {
            Tool.Crop -> {
                val r = RectF(max(0f, min(a.x, b.x)), max(0f, min(a.y, b.y)), min(bw.toFloat(), max(a.x, b.x)), min(bh.toFloat(), max(a.y, b.y)))
                if (r.width() < 4 || r.height() < 4) return
                pushUndo()
                val x = r.left.toInt(); val y = r.top.toInt(); val w = r.width().toInt(); val h = r.height().toInt()
                d.base = Bitmap.createBitmap(d.base, x, y, w, h)
                for (o in d.objs) o.offset(-x.toFloat(), -y.toFloat())
                d.userBg = Rect()
                fitAll(); mark()
            }
            Tool.CutV -> {
                val y1 = max(0f, min(a.y, b.y)).toInt(); val y2 = min(bh.toFloat(), max(a.y, b.y)).toInt()
                val h = y2 - y1
                if (h < 2 || h >= bh) return
                pushUndo()
                val nb = Bitmap.createBitmap(bw, bh - h, Bitmap.Config.ARGB_8888)
                val c = Canvas(nb)
                if (y1 > 0) c.drawBitmap(Bitmap.createBitmap(d.base, 0, 0, bw, y1), 0f, 0f, null)
                if (y2 < bh) c.drawBitmap(Bitmap.createBitmap(d.base, 0, y2, bw, bh - y2), 0f, y1.toFloat(), null)
                d.base = nb
                fun my(y: Float) = if (y <= y1) y else if (y >= y2) y - h else y1.toFloat()
                for (o in d.objs) { o.p1 = PointF(o.p1.x, my(o.p1.y)); o.p2 = PointF(o.p2.x, my(o.p2.y)); o.p3 = PointF(o.p3.x, my(o.p3.y)) }
                d.userBg = Rect(); fitAll(); mark()
            }
            Tool.CutH -> {
                val x1 = max(0f, min(a.x, b.x)).toInt(); val x2 = min(bw.toFloat(), max(a.x, b.x)).toInt()
                val w = x2 - x1
                if (w < 2 || w >= bw) return
                pushUndo()
                val nb = Bitmap.createBitmap(bw - w, bh, Bitmap.Config.ARGB_8888)
                val c = Canvas(nb)
                if (x1 > 0) c.drawBitmap(Bitmap.createBitmap(d.base, 0, 0, x1, bh), 0f, 0f, null)
                if (x2 < bw) c.drawBitmap(Bitmap.createBitmap(d.base, x2, 0, bw - x2, bh), x1.toFloat(), 0f, null)
                d.base = nb
                fun mx(x: Float) = if (x <= x1) x else if (x >= x2) x - w else x1.toFloat()
                for (o in d.objs) { o.p1 = PointF(mx(o.p1.x), o.p1.y); o.p2 = PointF(mx(o.p2.x), o.p2.y); o.p3 = PointF(mx(o.p3.x), o.p3.y) }
                d.userBg = Rect(); fitAll(); mark()
            }
            else -> {}
        }
    }

    // ---------------- レイヤ ----------------
    fun moveLayer(dir: Int) {
        val d = doc ?: return
        val o = selected ?: return
        val i = d.objs.indexOf(o)
        val j = i + dir
        if (i < 0 || j < 0 || j >= d.objs.size) return
        pushUndo()
        d.objs.removeAt(i); d.objs.add(j, o); mark()
    }

    fun deleteSelected() {
        val d = doc ?: return
        val o = selected ?: return
        pushUndo()
        d.objs.remove(o); selected = null; mark()
    }

    fun toggleVisible(o: Obj) { pushUndo(); o.visible = !o.visible; mark() }

    fun mergeAllLayers() {
        val d = doc ?: return
        if (d.objs.isEmpty()) return
        pushUndo()
        d.base = d.render()
        d.objs.clear(); selected = null; mark()
    }

    /** 貼り付け: 画像を新しいレイヤとして画面の中央に置く。 */
    fun pasteImage(b: Bitmap) {
        val d = doc ?: return
        pushUndo()
        val o = Obj(ObjType.Image)
        o.img = b
        val maxSide = min(d.base.width, d.base.height) / 2f
        var w = b.width.toFloat(); var h = b.height.toFloat()
        if (max(w, h) > maxSide) { val s = maxSide / max(w, h); w *= s; h *= s }
        val c = toImage(viewW / 2f, viewH / 2f)
        val cx = c.x.coerceIn(0f, d.base.width.toFloat()); val cy = c.y.coerceIn(0f, d.base.height.toFloat())
        o.p1 = PointF(cx - w / 2, cy - h / 2); o.p2 = PointF(cx + w / 2, cy + h / 2)
        d.objs.add(o); selected = o; tool = Tool.Select; mark()
    }

    fun hint(): String = tool.hint
}
