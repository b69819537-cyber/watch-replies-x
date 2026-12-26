// Renders text the watch fonts cannot draw (Chinese, Japanese, Korean, Hindi, Russian, Thai, ...) with the
// phone's own system fonts into 1-bit bitmaps for the watch. Persian, English and the watch's emoji stay text.
// Sender names the watch cannot draw are transliterated to Latin letters instead.
// The watch UI of every language except Persian and English is drawn here too (LB| label frames).
package app.watchrepliesx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils

private const val THRESH = 104

/**
 * Sender name for the watch: unchanged when the watch can draw it every character, else a Latin
 * transliteration (for example "Иван" -> "Ivan", "王小明" -> "Wang Xiao Ming").
 */
fun watchName(s: String): String {
    if (s.isEmpty() || watchCanDraw(s)) return s
    var t = s
    try {
        t = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(s)
    } catch (_: Throwable) {
        try {
            t = android.icu.text.Transliterator.getInstance("Any-Latin").transliterate(s)
        } catch (_: Throwable) {
        }
    }
    t = t.replace("|", " ").replace("\n", " ").replace("\r", " ").trim()
    if (!watchCanDraw(t)) {
        val sb = StringBuilder(t.length)
        for (ch in t) sb.append(if (watchCanDraw(ch.toString())) ch else ' ')
        t = sb.toString().replace(Regex(" +"), " ").trim()
    }
    return t.ifEmpty { "?" }
}

/** Image frames for a message body (320x120 px, at most 4 lines), or none when the watch can draw the text. */
fun msgImageFrames(id: Int, text: String): List<ByteArray> {
    if (text.isEmpty() || watchCanDraw(text)) return emptyList()
    val (bits, lines) = renderMask(text, WATCH_BMP_W, WATCH_BMP_H, 20f, 4, false, 6f, 2f)
    return buildIbFrames(IB_KIND_MSG, id, lines, bits)
}

/** Image frames for a quick-reply chip label (104x28 px, one line), or none when the watch can draw it. */
fun chipImageFrames(slot: Int, text: String): List<ByteArray> {
    if (text.isEmpty() || watchCanDraw(text)) return emptyList()
    val (bits, _) = renderMask(text, WATCH_CHIP_W, WATCH_CHIP_H, 20f, 1, true, 0f, 0f)
    return buildIbFrames(IB_KIND_CHIP, slot, 0, bits)
}

/** Heights of the watch UI labels by id (0..30), as the watch lays them out. */
val LB_H = intArrayOf(30, 30, 30, 30, 23, 23, 30, 30, 30, 30, 23, 30, 30, 30, 30, 30, 23, 23, 36, 23, 30, 23, 36, 23, 30, 23, 23, 23, 23, 23, 23)

/** Widest width the watch has room for, by label id (the 640-byte mask limit can make it narrower). */
val LB_MAXW = intArrayOf(176, 130, 300, 300, 320, 242, 326, 326, 326, 326, 320, 310, 110, 74, 110, 80, 320, 78, 260, 320, 300, 320, 260, 280, 120, 66, 66, 300, 300, 200, 200)

/** Image frames for watch UI label `id` of language `lang` (2..9), drawn with Android's fonts as a 1-bit mask. */
fun labelImageFrames(lang: Int, id: Int): List<ByteArray> {
    if (lang !in 2 until L.COUNT || id !in 0 until L.labels[lang].size) return emptyList()
    val text = L.labels[lang][id]
    val h = LB_H[id]
    val capPx = ((LB_MAX / h) * 8).coerceAtMost(255)
    val maxW = minOf(LB_MAXW[id], capPx)
    val base = when (h) {
        36 -> 25f
        30 -> 20f
        else -> 15f
    }
    val bold = h != 30
    // Shrink the font until the one-line label fits `maxW`; the mask is ellipsized when even the smallest size is too wide.
    var size = base
    while (true) {
        val tp = labelPaint(size, bold)
        val asked = Math.ceil(tp.measureText(text).toDouble()).toInt() + 2
        if (asked <= maxW || size <= 11f) {
            val w = asked.coerceIn(1, maxW)
            return buildLbFrames(id, w, h, labelMask(text, w, h, tp))
        }
        size -= 1f
    }
}

private fun labelPaint(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size
    color = Color.WHITE
    typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    textAlign = Paint.Align.CENTER
}

/** One-line label centred in `w` x `h`, ellipsized when even the smallest font size is too wide. */
private fun labelMask(text: String, w: Int, h: Int, tp: TextPaint): ByteArray {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val fm = tp.fontMetrics
    val baseline = (h - (fm.descent - fm.ascent)) / 2f - fm.ascent
    val shown = if (tp.measureText(text) > w) {
        TextUtils.ellipsize(text, tp, (w - 2).toFloat().coerceAtLeast(1f), TextUtils.TruncateAt.END).toString()
    } else {
        text
    }
    canvas.drawText(shown, w / 2f, baseline, tp)
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    bmp.recycle()
    val rowBytes = (w + 7) / 8
    val bits = ByteArray(rowBytes * h)
    for (y in 0 until h) {
        val yo = y * w
        val bo = y * rowBytes
        for (x in 0 until w) {
            if (((px[yo + x] ushr 24) and 0xFF) >= THRESH) {
                val bi = bo + (x shr 3)
                bits[bi] = (bits[bi].toInt() or (1 shl (7 - (x and 7)))).toByte()
            }
        }
    }
    return bits
}

/**
 * Draws `text` with Android's fonts and wraps it like the watch's 20 px body font (30 px lines).
 * Returns a 1-bit mask (MSB first) of `w` x `h` pixels and the number of text lines it holds.
 */
private fun renderMask(
    text: String,
    w: Int,
    h: Int,
    size: Float,
    maxLines: Int,
    center: Boolean,
    gap: Float,
    padX: Float,
): Pair<ByteArray, Int> {
    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = Color.WHITE
        typeface = Typeface.DEFAULT
    }
    val layoutWidth = (w - 2 * padX).toInt().coerceAtLeast(1)
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, layoutWidth)
        .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setIncludePad(false)
        .setLineSpacing(gap, 1f)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
    val lines = layout.lineCount.coerceIn(1, maxLines)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    if (padX > 0f) canvas.translate(padX, 0f)
    layout.draw(canvas)
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)
    bmp.recycle()
    val rowBytes = w / 8
    val bits = ByteArray(rowBytes * h)
    for (y in 0 until h) {
        val yo = y * w
        val bo = y * rowBytes
        for (x in 0 until w) {
            val a = (px[yo + x] ushr 24) and 0xFF
            if (a >= THRESH) {
                val bi = bo + (x shr 3)
                bits[bi] = (bits[bi].toInt() or (1 shl (7 - (x and 7)))).toByte()
            }
        }
    }
    return bits to lines
}
