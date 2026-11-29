package dev.simplecap.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * キャプチャの保存場所。PC 版にあった「保存先フォルダ」「Sync フォルダ」の設定は Android 版では持たず、
 * アプリ専用の外部ストレージ(Android/data/<アプリ>/files/SimpleCap)に固定する。権限は不要。
 */
object Library {
    fun dir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "SimpleCap")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun newPngFile(ctx: Context): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return File(dir(ctx), "$stamp.png")
    }

    fun newMp4File(ctx: Context): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return File(dir(ctx), "$stamp.mp4")
    }

    fun isVideo(f: File) = f.extension.equals("mp4", true)

    /** 古い順(PC 版と同じ、名前の昇順)。画像(png)とビデオ(mp4)。 */
    fun list(ctx: Context): List<File> =
        (dir(ctx).listFiles { f -> f.isFile && (f.extension.equals("png", true) || isVideo(f)) } ?: emptyArray())
            .sortedBy { it.name.lowercase() }

    fun scapOf(png: File) = File(png.parentFile, png.nameWithoutExtension + ".scap")

    /** ムービーの編集データ(区間)。mp4 と同じ名前の .vedit。 */
    fun veditOf(mp4: File) = File(mp4.parentFile, mp4.nameWithoutExtension + ".vedit")

    /** ムービーの注釈。mp4 と同じ名前の .vann。 */
    fun vannOf(mp4: File) = File(mp4.parentFile, mp4.nameWithoutExtension + ".vann")

    fun delete(png: File) {
        png.delete()
        if (isVideo(png)) { veditOf(png).delete(); vannOf(png).delete() } else scapOf(png).delete()
    }

    fun rename(png: File, newBase: String): File? {
        val safe = newBase.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (safe.isEmpty()) return null
        val ext = png.extension.ifEmpty { "png" }
        val dst = File(png.parentFile, "$safe.$ext")
        if (dst.exists() && dst.absolutePath != png.absolutePath) return null
        if (!png.renameTo(dst)) return null
        val s = scapOf(png)
        if (!isVideo(png) && s.exists()) s.renameTo(scapOf(dst))
        if (isVideo(png)) {
            val v = veditOf(png); if (v.exists()) v.renameTo(veditOf(dst))
            val a = vannOf(png); if (a.exists()) a.renameTo(vannOf(dst))
        }
        return dst
    }

    /** 一覧用の縮小画像。 */
    fun thumb(png: File, maxSide: Int): Bitmap? {
        if (isVideo(png)) return try {
            val r = android.media.MediaMetadataRetriever()
            r.setDataSource(png.path)
            val b = r.getFrameAtTime(0)
            r.release()
            b?.let { val k = maxSide.toFloat() / maxOf(it.width, it.height); Bitmap.createScaledBitmap(it, (it.width * k).toInt().coerceAtLeast(1), (it.height * k).toInt().coerceAtLeast(1), true) }
        } catch (_: Throwable) { null }
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(png.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= maxSide && o.outHeight / (s * 2) >= maxSide) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            BitmapFactory.decodeFile(png.path, o2)
        } catch (_: Throwable) {
            null
        }
    }

    /** 表示名:「日付 + 名前」。 */
    fun displayName(png: File): String {
        val n = png.nameWithoutExtension
        val m = Regex("^(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})_(.*)$").find(n) ?: return n
        val (y, mo, d, h, mi, _, rest) = m.destructured
        val tail = if (rest.matches(Regex("\\d{3}"))) "" else " $rest"
        return "$y/$mo/$d $h:$mi$tail"
    }
}

/** 設定(SharedPreferences)。PC 版の settings.ini に相当。 */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("simplecap", Context.MODE_PRIVATE)
    fun int(k: String, d: Int) = sp.getInt(k, d)
    fun putInt(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    fun putBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    fun str(k: String, d: String) = sp.getString(k, d) ?: d
    fun putStr(k: String, v: String) = sp.edit().putString(k, v).apply()
    fun float(k: String, d: Float) = sp.getFloat(k, d)
    fun putFloat(k: String, v: Float) = sp.edit().putFloat(k, v).apply()
}
