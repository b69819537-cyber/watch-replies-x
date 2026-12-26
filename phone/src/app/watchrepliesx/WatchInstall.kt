// Installing and updating the watch app over the same Bluetooth link the companion already holds, and updating the
// phone app itself from the download page.
// The watch stub takes the commands INFO, BEGIN, DATA..., END (cmf-watch-sdk docs/abi-1.4.md, src/wp2apps/install.py):
// a package with the same name replaces the app in its own slot, so updating never needs a fresh install.
// The package itself travels inside the APK (assets/watch-replies-x.wp2app); when the download page offers a newer
// one (latest.json), that one is fetched and used instead. The same file names the newer phone APK under "phone".
package app.watchrepliesx

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.delay

/** Header facts of a WP2A package. */
data class PkgInfo(val name: String, val version: Int, val kind: Int)

/** What the watch reports about its app slots. */
data class WatchApps(val stub: Long, val slots: Int, val installed: Map<Int, PkgInfo>)

/** Phone app part of latest.json (absent on old servers). */
data class PhoneMeta(val version: Int, val url: String, val sha256: String, val size: Long)

/** The server's latest.json: the watch package plus, when present, the phone APK. */
data class Latest(
    val watchVersion: Int,
    val watchUrl: String,
    val watchSha256: String,
    val watchSize: Long,
    val phone: PhoneMeta?,
)

/** State of the one-button update (watch + phone), shared between the update thread and the screen. */
object Upd {
    const val WATCH_PENDING = 0
    const val WATCH_WORKING = 1
    const val WATCH_DONE = 2
    const val WATCH_SAME = 3
    const val WATCH_ERROR = 4
    const val WATCH_NOT_CONNECTED = 5
    const val PHONE_PENDING = 0
    const val PHONE_DOWNLOADING = 1
    const val PHONE_PROMPT = 2
    const val PHONE_SAME = 3
    const val PHONE_ERROR = 4
    const val PHONE_OFFLINE = 5
    const val PHONE_NEED_PERM = 6
    @Volatile var running = false
    @Volatile var watchPhase = WATCH_PENDING
    @Volatile var watchVer = 0
    @Volatile var watchErr = ""
    @Volatile var phonePhase = PHONE_PENDING
    @Volatile var phoneErr = ""
    @Volatile var pct = 0
    @Volatile var pendingPerm = false

    fun reset() {
        watchPhase = WATCH_PENDING
        watchVer = 0
        watchErr = ""
        phonePhase = PHONE_PENDING
        phoneErr = ""
        pct = 0
    }
}

sealed class InstallFailure(message: String) : Exception(message) {
    class Busy : InstallFailure("busy")
    class Refused(val status: Int) : InstallFailure("refused $status")
    class Stub : InstallFailure("stub")
    class NoSlot : InstallFailure("noslot")
    class Message(m: String) : InstallFailure(m)
}

sealed class InstallOutcome {
    data class Installed(val slot: Int, val version: Int, val previous: Int?) : InstallOutcome()
    data class UpToDate(val version: Int) : InstallOutcome()
}

fun sha256Hex(d: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(d).joinToString("") { "%02x".format(it) }

fun resolveSiteUrl(url: String): String = if (url.startsWith("http")) url else "${WatchPkg.SITE}/${url.trimStart('/')}"

/** GET `url`; returns the body, or null on any network error. Reports 0..100 through `onPct` when the length is known. */
fun httpGet(url: String, timeoutMs: Int, onPct: ((Int) -> Unit)? = null): ByteArray? {
    var c: HttpURLConnection? = null
    return try {
        c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
        }
        if (c.responseCode != 200) {
            null
        } else {
            val total = c.contentLengthLong
            c.inputStream.use { ins ->
                val out = ByteArrayOutputStream(if (total in 1..8_000_000) total.toInt() else 16_384)
                val buf = ByteArray(16_384)
                var got = 0L
                var last = -1
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    if (onPct != null && total > 0) {
                        val p = ((got * 100) / total).toInt().coerceIn(0, 100)
                        if (p != last) {
                            last = p
                            onPct(p)
                        }
                    }
                }
                out.toByteArray()
            }
        }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { c?.disconnect() }
    }
}

/** Parses latest.json without a JSON library (also runs in the JVM install test). */
fun parseLatest(text: String): Latest? {
    val phoneBlock = Regex("\"phone\"\\s*:\\s*\\{[^}]*\\}").find(text)?.value ?: ""
    val top = text.replace(phoneBlock, "")
    fun str(src: String, key: String): String? = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(src)?.groupValues?.get(1)
    fun num(src: String, key: String): Long? = Regex("\"$key\"\\s*:\\s*(\\d+)").find(src)?.groupValues?.get(1)?.toLongOrNull()
    val wv = num(top, "version")?.toInt() ?: return null
    val wu = str(top, "url") ?: return null
    val ws = str(top, "sha256")?.lowercase() ?: return null
    var phone: PhoneMeta? = null
    if (phoneBlock.isNotEmpty()) {
        val pv = num(phoneBlock, "version")?.toInt() ?: return null
        val pu = str(phoneBlock, "url") ?: return null
        val ps = str(phoneBlock, "sha256")?.lowercase() ?: return null
        phone = PhoneMeta(pv, pu, ps, num(phoneBlock, "size") ?: 0)
    }
    return Latest(wv, wu, ws, num(top, "size") ?: 0, phone)
}

object WatchPkg {
    const val ASSET = "watch-replies-x.wp2app"
    const val SITE = "https://watch-replies-x-bwjo9u.freebuff.site"
    private const val HEADER = 64

    fun parseHeader(d: ByteArray): PkgInfo? {
        if (d.size < HEADER) return null
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "WP2A") return null
        val nameBytes = d.copyOfRange(8, 32)
        val zero = nameBytes.indexOf(0)
        val name = String(nameBytes, 0, if (zero < 0) 24 else zero, Charsets.UTF_8)
        return PkgInfo(name, d.le32(32).toInt(), d.u8(6))
    }

    /** Header plus the header CRC (0x34 over bytes 0..0x34) and the size fields. */
    fun check(d: ByteArray): PkgInfo? {
        val h = parseHeader(d) ?: return null
        if (d.size < HEADER) return null
        if (d.le32(52) != crc32(d.copyOfRange(0, 0x34))) return null
        val size = d.le32(36)
        val relocs = d.le32(44)
        if (size < 0 || relocs < 0 || HEADER + size + 4 * relocs > d.size) return null
        return h
    }

    fun bundled(ctx: Context): ByteArray = ctx.assets.open(ASSET).use { it.readBytes() }

    /** latest.json from the site, or null when offline / invalid. */
    fun latest(): Latest? {
        val meta = httpGet("$SITE/latest.json?t=${System.currentTimeMillis()}", 4000) ?: return null
        return parseLatest(String(meta, Charsets.UTF_8))
    }

    /** Newer watch package from the site (sha256, size and header checked), or null. */
    fun fetchNewer(latest: Latest, localVer: Int): ByteArray? {
        if (latest.watchVersion <= localVer) return null
        val pkg = httpGet(resolveSiteUrl(latest.watchUrl), 25000) ?: return null
        if (latest.watchSha256.isNotEmpty() && sha256Hex(pkg) != latest.watchSha256) return null
        if (latest.watchSize > 0 && pkg.size.toLong() != latest.watchSize) return null
        val h = check(pkg) ?: return null
        return if (h.version > localVer) pkg else null
    }

    /** The bundled package, or a newer one from the download page when online. Never throws; empty when missing. */
    fun candidate(ctx: Context, latest: Latest? = latest()): ByteArray {
        val local = runCatching { bundled(ctx) }.getOrNull() ?: return ByteArray(0)
        val localVer = parseHeader(local)?.version ?: 0
        val remote = if (latest != null) fetchNewer(latest, localVer) else null
        return remote ?: local
    }

    /** Spoken version of the bundled package for the screen (0 when the asset is missing). */
    fun bundledVersion(ctx: Context): Int = runCatching { parseHeader(bundled(ctx))?.version ?: 0 }.getOrDefault(0)
}

/** Updating the phone app itself: download the APK from the site and hand it to Android's own installer dialog. */
object PhoneUpdate {
    const val ACTION_RESULT = "app.watchrepliesx.INSTALL_RESULT"
    @Volatile var installing = false
    @Volatile var lastStatus = -1
    @Volatile var lastMessage = ""

    fun appVersion(ctx: Context): Int =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt() }.getOrDefault(0)

    /** True when Android lets this app open its package installer (the "install unknown apps" switch). */
    fun canInstall(ctx: Context): Boolean = runCatching { ctx.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** Downloads the APK and checks its size, sha256 and zip magic; returns the saved file. */
    fun download(ctx: Context, meta: PhoneMeta, progress: (Int) -> Unit): File {
        val data = httpGet(resolveSiteUrl(meta.url), 45000, progress) ?: throw InstallFailure.Message("net")
        if (meta.size > 0 && data.size.toLong() != meta.size) throw InstallFailure.Message("size")
        if (sha256Hex(data) != meta.sha256) throw InstallFailure.Message("sha")
        if (data.size < 4 || data[0] != 'P'.code.toByte() || data[1] != 'K'.code.toByte()) throw InstallFailure.Message("apk")
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val tmp = File(dir, "watch-replies-x-phone.apk.tmp")
        val file = File(dir, "watch-replies-x-phone.apk")
        tmp.writeBytes(data)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            file.writeBytes(data)
            tmp.delete()
        }
        return file
    }

    /** Opens a PackageInstaller session and commits it; Android shows its own "update this app?" dialog. */
    fun startInstall(ctx: Context, apk: File) {
        val pi = ctx.getSystemService(PackageInstaller::class.java) ?: throw IllegalStateException("installer")
        runCatching { for (s in pi.mySessions) if (s.isActive) pi.abandonSession(s.sessionId) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { ins -> ins.copyTo(out) }
                    session.fsync(out)
                }
                val cb = Intent(ctx, InstallReceiver::class.java).setAction(ACTION_RESULT)
                val pending = PendingIntent.getBroadcast(ctx, 7, cb, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pending.intentSender)
            }
            installing = true
            lastStatus = PackageInstaller.STATUS_PENDING_USER_ACTION
            lastMessage = ""
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            installing = false
            lastStatus = PackageInstaller.STATUS_FAILURE
            lastMessage = e.message ?: "install"
            throw e
        }
    }
}

/** Receives the installer's answers: first the confirmation dialog to open, then success or failure. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                val ok = confirm != null && runCatching {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                }.isSuccess
                if (!ok) {
                    PhoneUpdate.installing = false
                    PhoneUpdate.lastStatus = PackageInstaller.STATUS_FAILURE
                    PhoneUpdate.lastMessage = "confirm"
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                PhoneUpdate.installing = false
                PhoneUpdate.lastStatus = status
                PhoneUpdate.lastMessage = ""
            }
            else -> {
                PhoneUpdate.installing = false
                PhoneUpdate.lastStatus = status
                PhoneUpdate.lastMessage = msg
            }
        }
    }
}

object WatchInstall {
    private const val CHUNK = 128
    private const val ATTEMPTS = 4

    /** One stub request: OK body, or an InstallFailure (BUSY, Refused(status), ...). LATER waits and retries. */
    private suspend fun call(s: KSession, c2: Int, payload: ByteArray): ByteArray {
        var waits = 0
        while (true) {
            val r = s.call(c2, payload)
            if (r.isEmpty()) throw InstallFailure.Refused(0xFF)
            val st = r.u8(0)
            if (st == Status.OK.code) return r.copyOfRange(1, r.size)
            if (st == Status.BUSY.code) throw InstallFailure.Busy()
            if (st == Status.LATER.code && r.size >= 5 && waits < 8) {
                waits++
                delay(r.le32(1).coerceIn(10, 3000))
                continue
            }
            throw InstallFailure.Refused(st)
        }
    }

    /** Stub version, slot count and the headers of the apps on the watch. Throws InstallFailure.Stub on stock firmware. */
    suspend fun probe(s: KSession): WatchApps {
        val r = s.call(Cmd.INFO, bytes(0xFE), 5000)
        if (r.size < 6 || r.u8(0) != Status.OK.code) throw InstallFailure.Stub()
        val stub = r.le32(1)
        val slots = if (stub >= 29) 24 else if (stub >= 8) 16 else 8
        val installed = sortedMapOf<Int, PkgInfo>()
        for (slot in 0 until slots) {
            val a = s.call(Cmd.INFO, bytes(slot))
            if (a.isNotEmpty() && a.u8(0) == Status.OK.code && a.size >= 1 + 64) {
                WatchPkg.parseHeader(a.copyOfRange(1, 1 + 64))?.let { installed[slot] = it }
            }
        }
        return WatchApps(stub, slots, installed)
    }

    /**
     * Installs `pkg` into the slot of the app with the same name, else the first free slot. When that slot already
     * holds the same or a newer version nothing is sent. A transfer that gets out of step (the stub aborts an open
     * transfer when another host sends INFO, so DATA/END answer SEQUENCE) is restarted from BEGIN, up to 4 times.
     */
    suspend fun installOrUpdate(
        s: KSession,
        pkg: ByteArray,
        progress: (Double) -> Unit,
        lang: Int = 0,
        log: (String) -> Unit = {},
    ): InstallOutcome {
        val info = WatchPkg.check(pkg) ?: throw InstallFailure.Message("badpkg")
        if (info.kind != 0) throw InstallFailure.Message("notanapp")
        val apps = probe(s)
        val same = apps.installed.entries.firstOrNull { it.value.kind == 0 && it.value.name == info.name }
        if (same != null && same.value.version >= info.version) return InstallOutcome.UpToDate(same.value.version)
        val slot = same?.key ?: (0 until apps.slots).firstOrNull { it !in apps.installed } ?: throw InstallFailure.NoSlot()
        log(L.t(lang, "log_install_begin", info.name, info.version, slot))
        var attempt = 1
        while (true) {
            try {
                upload(s, slot, pkg, progress)
                return InstallOutcome.Installed(slot, info.version, same?.value?.version)
            } catch (e: Exception) {
                val retryable = e is WireError.Timeout || (e is InstallFailure.Refused && e.status in setOf(2, 3, 4))
                if (!retryable || attempt >= ATTEMPTS) throw e
                log(L.t(lang, "log_install_retry", attempt, e.message))
                attempt++
                progress(0.0)
                delay(600)
            }
        }
    }

    private suspend fun upload(s: KSession, slot: Int, data: ByteArray, progress: (Double) -> Unit) {
        call(s, Cmd.BEGIN, buf { u8(slot); le32(data.size.toLong()); le32(crc32(data)) })
        var off = 0
        while (off < data.size) {
            val end = minOf(off + CHUNK, data.size)
            val r = call(s, Cmd.DATA, buf { le32(off.toLong()); add(data.copyOfRange(off, end)) })
            if (r.size < 4 || r.le32(0) != end.toLong()) throw InstallFailure.Refused(3)
            off = end
            progress(off.toDouble() / data.size)
        }
        call(s, Cmd.END, bytes(0))
    }
}

/**
 * Frames the phone sends to the watch on connect and after every CMD:SYNC: theme, vibration, the chosen language
 * (`LANG|<id>`) and the six quick replies of that language. A quick reply in a language the watch fonts cannot draw
 * also gets a chip bitmap (slots 0..5).
 */
fun settingsFrames(): List<ByteArray> {
    val out = ArrayList<ByteArray>()
    val lang = Settings.lang.coerceIn(0, L.COUNT - 1)
    val code = L.codes[lang]
    out += ("SET|${Settings.theme}|${if (Settings.vib) 1 else 0}").toByteArray(Charsets.UTF_8)
    out += ("LANG|$lang").toByteArray(Charsets.UTF_8)
    for (i in 0..5) {
        val text = utf8Cut(Settings.quick(lang, i), 44).replace("|", " ").replace("\n", " ")
        out += ("Q|$code|$i|$text").toByteArray(Charsets.UTF_8)
        out += chipImageFrames(i, text)
    }
    return out
}
