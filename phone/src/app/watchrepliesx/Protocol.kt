// Message frames (phone -> watch). Protocol: ANDROID_COMPANION.md in this repository.
// Protocol: ANDROID_COMPANION.md in this repository.
package app.watchrepliesx


const val FRAME_MAX = 128

// ---- phone-rendered text bitmaps (for languages the watch fonts cannot draw) ----
const val IB_CHUNK = 110
const val IB_KIND_MSG = 0
const val IB_KIND_CHIP = 1
const val WATCH_BMP_W = 320
const val WATCH_BMP_H = 120
const val WATCH_BMP_ROW = 40
const val WATCH_BMP_LEN = WATCH_BMP_ROW * WATCH_BMP_H
const val WATCH_CHIP_W = 104
const val WATCH_CHIP_H = 28
const val WATCH_CHIP_ROW = 13
const val WATCH_CHIP_LEN = WATCH_CHIP_ROW * WATCH_CHIP_H

// ---- phone-rendered UI labels (languages the watch fonts cannot draw) ----
const val LB_CHUNK = 96
const val LB_MAX = 640
const val LB_SLOTS = 8
const val LB_MAX_CHUNKS = 8
const val LB_COUNT = 31

// Mirrors the watch fonts and shaping (replies-x/src/device.rs, tools/gen_font.mjs).
private const val WATCH_ARABIC = "ءآأؤإئابتثجچحخدذرزژسشصضطظعغفقکگلمنوهیةكيى"
private const val WATCH_EXTRA = "،؛؟٪ـ…«»·•۰۱۲۰۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩"
private const val WATCH_EMOJI = "☕☺⚡✨❤🌹🎉👌👍👏💔💪💯🔥😀😁😂😅😇😉😊😍😎😘😡😢😬😭😱😴🙄🙏🤔🤗🤝🤣🤦🤷🥰🥳🥺"

/** True when the watch's built-in fonts and shaping can draw every character of [s]. */
fun watchCanDraw(s: String): Boolean {
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        i += Character.charCount(cp)
        if (cp in 0x20..0x7E) continue
        if (cp == 0x0A || cp == 0x0D || cp == 0x09 || cp == 0xA0) continue
        if (cp == 0x200C || cp == 0x200D || cp == 0x200E || cp == 0x200F || cp == 0xFEFF) continue
        if (cp in 0x064B..0x065F || cp == 0x0670 || cp in 0x06D6..0x06ED) continue
        if (cp in 0xFE00..0xFE0F) continue
        if (cp >= 0x1F000) continue // emoji the watch does not have are skipped, like before
        if (cp > 0xFFFF) return false
        val ch = cp.toChar()
        if (WATCH_ARABIC.indexOf(ch) >= 0 || WATCH_EXTRA.indexOf(ch) >= 0 || WATCH_EMOJI.indexOf(ch) >= 0) continue
        return false
    }
    return true
}

/**
 * Splits one bitmap into `IB|kind|slot|meta|idx|total|chunk` frames, each at most 128 bytes:
 * kind 0 = message body (slot = message id, meta = text lines), kind 1 = quick-reply chip (slot = 0..5).
 */
fun buildIbFrames(kind: Int, slot: Int, meta: Int, data: ByteArray): List<ByteArray> {
    val total = (data.size + IB_CHUNK - 1) / IB_CHUNK
    require(total in 1..64) { "bitmap of ${data.size} bytes needs $total frames" }
    val out = ArrayList<ByteArray>(total)
    for (idx in 0 until total) {
        val from = idx * IB_CHUNK
        val to = minOf(data.size, from + IB_CHUNK)
        val head = "IB|$kind|$slot|$meta|$idx|$total|".toByteArray(Charsets.UTF_8)
        val f = ByteArray(head.size + (to - from))
        System.arraycopy(head, 0, f, 0, head.size)
        System.arraycopy(data, from, f, head.size, to - from)
        out += f
    }
    return out
}

/**
 * Splits a UI label mask (1 bit per pixel, `(w+7)/8` bytes per row) into `LB|id|w|h|idx|total|chunk` frames,
 * each at most 128 bytes (chunk 96 bytes, at most 8 frames).
 */
fun buildLbFrames(id: Int, w: Int, h: Int, data: ByteArray): List<ByteArray> {
    val total = (data.size + LB_CHUNK - 1) / LB_CHUNK
    require(w in 1..255 && h in 1..48 && data.size <= LB_MAX && total in 1..LB_MAX_CHUNKS) {
        "label $id: ${w}x$h = ${data.size} bytes needs $total frames"
    }
    val out = ArrayList<ByteArray>(total)
    for (idx in 0 until total) {
        val from = idx * LB_CHUNK
        val to = minOf(data.size, from + LB_CHUNK)
        val head = "LB|$id|$w|$h|$idx|$total|".toByteArray(Charsets.UTF_8)
        val f = ByteArray(head.size + (to - from))
        System.arraycopy(head, 0, f, 0, head.size)
        System.arraycopy(data, from, f, head.size, to - from)
        out += f
    }
    return out
}

/** The longest prefix of `s` that fits in `maxBytes` UTF-8 bytes, never cutting a character. */
fun utf8Cut(s: String, maxBytes: Int): String {
    if (s.toByteArray(Charsets.UTF_8).size <= maxBytes) return s
    var n = 0
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val b = when {
            cp < 0x80 -> 1
            cp < 0x800 -> 2
            cp < 0x10000 -> 3
            else -> 4
        }
        if (n + b > maxBytes) break
        n += b
        i += Character.charCount(cp)
    }
    return s.substring(0, i)
}

/**
 * Splits a notification into `M|id|idx|total|...` frames of at most 128 bytes each (1..6 frames):
 * the first frame is `M|id|0|total|app|sender|chunk`, the rest `M|id|idx|total|chunk`.
 */
fun buildMessageFrames(id: Int, app: String, sender: String, text: String): List<ByteArray> {
    val app0 = app.replace("|", " ").trim().ifEmpty { "sms" }
    val sender0 = sender.replace("|", " ").trim().ifEmpty { "?" }
    val txt = utf8Cut(text, 640)
    for (nameBytes in intArrayOf(47, 24, 12)) {
        val a = utf8Cut(app0, 23)
        val s = utf8Cut(sender0, nameBytes)
        for (total in 1..6) {
            val firstHead = "M|$id|0|$total|$a|$s|"
            val nextHead = "M|$id|$total|$total|"
            val firstCap = FRAME_MAX - firstHead.toByteArray(Charsets.UTF_8).size
            val nextCap = FRAME_MAX - nextHead.toByteArray(Charsets.UTF_8).size
            if (firstCap < 24 || nextCap < 24) continue
            val chunks = ArrayList<String>()
            var rest = txt
            var cap = firstCap
            while (rest.isNotEmpty() && chunks.size < total) {
                val part = utf8Cut(rest, cap)
                chunks += part
                rest = rest.substring(part.length)
                cap = nextCap
            }
            if (rest.isNotEmpty()) continue
            while (chunks.size < total) chunks += ""
            val out = chunks.mapIndexed { idx, chunk ->
                val head = if (idx == 0) firstHead else "M|$id|$idx|$total|"
                (head + chunk).toByteArray(Charsets.UTF_8)
            }
            if (out.all { it.size <= FRAME_MAX }) return out
        }
    }
    return listOf(("M|$id|0|1|sms|?|" + utf8Cut(txt, 100)).toByteArray(Charsets.UTF_8))
}

