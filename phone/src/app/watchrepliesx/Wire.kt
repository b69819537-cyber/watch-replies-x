// Wire protocol of the watch stub (port of FMC Companion's wire/Bytes.kt, wire/Frame.kt and wire/Session.kt;
// FMC Companion is MIT licensed: https://github.com/fmctools/companion). See cmf-watch-sdk docs/abi-1.1.md.
package app.watchrepliesx

import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.channels.Channel as Queue
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.le16(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
fun ByteArray.le32(i: Int): Long = le16(i).toLong() or (le16(i + 2).toLong() shl 16)
fun ByteArray.be16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)

fun hexOrNull(s: String): ByteArray? {
    if (s.length % 2 != 0) return null
    return ByteArray(s.length / 2) { i ->
        val hi = Character.digit(s[2 * i], 16)
        val lo = Character.digit(s[2 * i + 1], 16)
        if (hi < 0 || lo < 0) return null
        ((hi shl 4) or lo).toByte()
    }
}

fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

class Buf {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun le16(v: Int) = apply { out.write(v); out.write(v shr 8) }
    fun le32(v: Long) = apply { le16(v.toInt()); le16((v shr 16).toInt()) }
    fun be16(v: Int) = apply { out.write(v shr 8); out.write(v) }
    fun add(b: ByteArray) = apply { out.write(b) }
    fun build(): ByteArray = out.toByteArray()
}

fun buf(block: Buf.() -> Unit): ByteArray = Buf().apply(block).build()

// ---- stub frames: header F5, length, c1, 1, 1, c2 (big endian); body sealed as plain || crc32le, PKCS7, AES-128-CBC ----

const val SYSTEM = 0xFFFF
private val IV = bytes(0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x5A)
private val plainReplies = setOf(0x0048)

fun crc32(d: ByteArray): Long = CRC32().apply { update(d) }.value

private fun aes(mode: Int, key: ByteArray, input: ByteArray): ByteArray? {
    if (key.size != 16) return null
    return try {
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
            doFinal(input)
        }
    } catch (_: GeneralSecurityException) {
        null
    }
}

fun seal(key: ByteArray, plain: ByteArray): ByteArray =
    requireNotNull(aes(Cipher.ENCRYPT_MODE, key, plain + buf { le32(crc32(plain)) }))

fun open(key: ByteArray, cipher: ByteArray): ByteArray? {
    if (cipher.isEmpty() || cipher.size % 16 != 0) return null
    val body = aes(Cipher.DECRYPT_MODE, key, cipher) ?: return null
    if (body.size < 4) return null
    val plain = body.copyOf(body.size - 4)
    return if (crc32(plain) == body.le32(body.size - 4)) plain else null
}

fun channelKey(secretHex: String): ByteArray? = if (secretHex.length == 32) hexOrNull(secretHex) else null

fun frame(c2: Int, payload: ByteArray, key: ByteArray?): ByteArray {
    val body = if (key != null) seal(key, payload) else payload + buf { le32(crc32(payload)) }
    return buf { u8(0xF5); be16(body.size); be16(SYSTEM); be16(1); be16(1); be16(c2); add(body) }
}

class RawFrame(val c1: Int, val c2: Int, val body: ByteArray)

class FrameParser {
    private var buf = ByteArray(0)

    fun feed(data: ByteArray): List<RawFrame> {
        buf += data
        val out = mutableListOf<RawFrame>()
        while (true) {
            val start = buf.indexOf(0xF5.toByte())
            if (start < 0) {
                buf = ByteArray(0)
                break
            }
            buf = buf.copyOfRange(start, buf.size)
            if (buf.size < 11) break
            val length = buf.be16(1)
            val c1 = buf.be16(3)
            val c2 = buf.be16(9)
            val size = if (c1 == SYSTEM && c2 in plainReplies) length - 4 else length
            if (buf.size < 11 + size) break
            out += RawFrame(c1, c2, buf.copyOfRange(11, 11 + size))
            buf = buf.copyOfRange(11 + size, buf.size)
        }
        return out
    }
}

// ---- session over the GATT link ----

object Uuid {
    const val SHELL_WRITE = "77D4FF01-2FE2-2334-0D35-9CCD078F529C"
    const val SHELL_NOTIFY = "77D4FF02-2FE2-2334-0D35-9CCD078F529C"
    const val CMD_WRITE = "0000FFF2-0000-1000-8000-00805F9B34FB"
    const val CMD_NOTIFY = "0000FFF1-0000-1000-8000-00805F9B34FB"
}

interface Link {
    suspend fun write(uuid: String, data: ByteArray)
    fun onNotify(handler: (String, ByteArray) -> Unit)
}

object Cmd {
    const val INFO = 0x90A0
    const val BEGIN = 0x90A1
    const val DATA = 0x90A2
    const val END = 0x90A3
    const val DELETE = 0x90A4
    const val MSG = 0x90A5
    const val PING = 0x90A7
    const val EVENT = 0xB0A6
}

enum class Status {
    OK, BAD_REQUEST, IO, SEQUENCE, CRC, BUSY, INVALID, NO_APP, FULL, PAUSED, LATER;
    val code get() = ordinal
}

sealed class WireError(message: String) : Exception(message) {
    data class Timeout(val what: String) : WireError(what)
    data object NoApp : WireError("no app running on the watch")
    data class Refused(val status: Int) : WireError("refused (%02X)".format(status))
}

private fun <T> Queue<T>.drain() {
    while (tryReceive().isSuccess) {
    }
}

private suspend fun <T> Queue<T>.next(timeoutMs: Long): T? =
    if (timeoutMs <= 0) tryReceive().getOrNull() else withTimeoutOrNull(timeoutMs) { receive() }

class KSession private constructor(private val link: Link, val key: ByteArray, private val pollMs: Long?) {
    private val frames = Queue<Pair<Int, ByteArray>>(Queue.UNLIMITED)
    private val events = Queue<ByteArray>(Queue.UNLIMITED)
    private val parser = FrameParser()

    companion object {
        /** Reads the pairing secret from the watch shell (AT GETSECRET), subscribes and registers with one PING. */
        suspend fun open(link: Link, secretHex: String? = null, pollMs: Long? = 250): KSession {
            val shell = Queue<ByteArray>(Queue.UNLIMITED)
            val holder = java.util.concurrent.atomic.AtomicReference<KSession?>()
            link.onNotify { uuid, value ->
                when (uuid.uppercase()) {
                    Uuid.SHELL_NOTIFY -> shell.trySend(value)
                    Uuid.CMD_NOTIFY -> holder.get()?.feed(value)
                }
            }
            var secret = secretHex
            var tries = 0
            while (secret == null) {
                tries++
                link.write(Uuid.SHELL_WRITE, "AT GETSECRET\r\n".toByteArray())
                var reply = ""
                while (listOf("OK", "ERROR", "FAIL").none { reply.contains(it) }) {
                    val d = shell.next(6000) ?: break
                    reply += String(d)
                }
                val t = reply.trim()
                if (t.startsWith("GETSECRET:") && t.endsWith(",OK")) {
                    secret = t.removePrefix("GETSECRET:").removeSuffix(",OK")
                } else if (tries == 3) {
                    throw WireError.Timeout("no pairing secret from the watch shell")
                }
            }
            val key = channelKey(secret) ?: throw WireError.Refused(0xFF)
            val s = KSession(link, key, pollMs)
            holder.set(s)
            s.ping()
            return s
        }
    }

    @Synchronized
    internal fun feed(value: ByteArray) {
        for (f in parser.feed(value)) {
            if (f.c1 != SYSTEM) continue
            // frames of another host (Nothing X, the stock session) do not open with K: dropped where they are read
            if (f.c2 == Cmd.EVENT) events.trySend(f.body) else frames.trySend(f.c2 to f.body)
        }
    }

    private suspend fun request(c2: Int, payload: ByteArray, timeoutMs: Long = 6000): ByteArray {
        frames.drain()
        link.write(Uuid.CMD_WRITE, frame(c2, payload, key))
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            val pair = if (left > 0) frames.next(left) else null
            if (pair == null) throw WireError.Timeout("no reply to %04X".format(c2))
            val (got, body) = pair
            if (got == (c2 or 0xA000)) open(key, body)?.let { return it }
        }
    }

    /** One raw stub request (INFO, BEGIN, DATA, END, DELETE); the plain reply body. */
    suspend fun call(c2: Int, payload: ByteArray, timeoutMs: Long = 6000): ByteArray = request(c2, payload, timeoutMs)

    /** (running slot, flags): bit 0 ABI 1.1 app, bit 1 paused. */
    suspend fun ping(): Pair<Int, Int> {
        val r = request(Cmd.PING, bytes(0))
        if (r.size != 3 || r.u8(0) != Status.OK.code) throw WireError.Refused(r.firstOrNull()?.toInt()?.and(0xFF) ?: 0xFF)
        return r.u8(1) to r.u8(2)
    }

    /** One message (1..128 bytes) to the running app; FULL and PAUSED are retried for 10 s. */
    suspend fun send(data: ByteArray) {
        val deadline = System.currentTimeMillis() + 10_000
        var delayMs = 20L
        while (true) {
            val r = request(Cmd.MSG, bytes(0xFF) + data)
            val s = if (r.isEmpty()) 0xFF else r.u8(0)
            when (s) {
                Status.OK.code -> return
                Status.NO_APP.code -> throw WireError.NoApp
                Status.FULL.code, Status.PAUSED.code -> {
                    if (System.currentTimeMillis() + delayMs >= deadline) throw WireError.Refused(s)
                    delay(delayMs)
                    delayMs = minOf(delayMs * 2, 500)
                }
                else -> throw WireError.Refused(s)
            }
        }
    }

    /**
     * Next EVENT of the app (slot, data); pings every `poll` ms while it waits, because a stub sends queued EVENTs
     * only on host frames (a stub with kick sends them at once too, so a fast poll only makes an upload on an older
     * stub fast as well).
     */
    suspend fun recvFrom(timeoutMs: Long, poll: Long? = pollMs): Pair<Int, ByteArray> {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) throw WireError.Timeout("no message")
            val body = events.next(poll?.let { minOf(it, left) } ?: left)
            if (body != null) {
                val plain = open(key, body)
                if (plain != null && plain.size >= 3) return plain.u8(1) to plain.copyOfRange(2, plain.size)
                continue
            }
            if (poll != null) runCatching { ping() }
        }
    }
}
