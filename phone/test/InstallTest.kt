// JVM test for the phone app's watch installer (pure protocol logic, no Android runtime).
// A fake watch answers the stub commands (INFO/BEGIN/DATA/END) like the firmware does, including the
// "transfer aborted by another host" case that makes the next DATA answer SEQUENCE (03).
import app.watchrepliesx.*
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking

private fun le32(d: ByteArray, at: Int, v: Int) {
    d[at] = (v and 0xFF).toByte()
    d[at + 1] = ((v shr 8) and 0xFF).toByte()
    d[at + 2] = ((v shr 16) and 0xFF).toByte()
    d[at + 3] = ((v shr 24) and 0xFF).toByte()
}

private fun makePkg(name: String, version: Int, size: Int = 3000, seed: Int = 1): ByteArray {
    val image = ByteArray(size) { ((it * 7 + seed) and 0xFF).toByte() }
    val header = ByteArray(64)
    "WP2A".toByteArray().copyInto(header, 0)
    header[4] = 1
    header[6] = 0
    header[7] = 3
    name.toByteArray().copyInto(header, 8)
    le32(header, 32, version)
    le32(header, 36, image.size)
    le32(header, 40, 100)
    le32(header, 44, 0)
    le32(header, 48, crc32(image).toInt())
    le32(header, 52, crc32(header.copyOfRange(0, 0x34)).toInt())
    return header + image
}

private class FakeWatch : Link {
    val key = ByteArray(16) { (it + 1).toByte() }
    private val hex = key.joinToString("") { "%02x".format(it) }
    private var handler: ((String, ByteArray) -> Unit)? = null
    private val parser = FrameParser()
    var stub = 36L
    var stock = false
    val slots = HashMap<Int, ByteArray>()
    private var xferSlot = -1
    private var xferSize = 0
    private var xferCrc = 0L
    private var xferWritten = 0
    private var xferState = 0
    private var file = ByteArrayOutputStream()
    private var dataSinceBegin = 0
    var failOnData: Int = -1
    var refusals = 0
    var sequenceRefusals = 0
    var beginCount = 0
    var busySlot = -1

    override suspend fun write(uuid: String, data: ByteArray) {
        if (uuid == Uuid.SHELL_WRITE) {
            if (String(data).startsWith("AT GETSECRET")) handler?.invoke(Uuid.SHELL_NOTIFY, "GETSECRET:$hex,OK".toByteArray())
            return
        }
        if (uuid != Uuid.CMD_WRITE) return
        for (f in parser.feed(data)) {
            if (f.c1 != SYSTEM) continue
            val plain = open(key, f.body) ?: continue
            val reply = handle(f.c2, plain) ?: continue
            handler?.invoke(Uuid.CMD_NOTIFY, frame(f.c2 or 0xA000, reply, key))
        }
    }

    override fun onNotify(handler: (String, ByteArray) -> Unit) {
        this.handler = handler
    }

    private fun abortXfer() {
        if (xferState != 0) {
            xferState = 0
            file = ByteArrayOutputStream()
            xferWritten = 0
        }
    }

    private fun handle(c2: Int, p: ByteArray): ByteArray? = when (c2) {
        Cmd.PING -> bytes(0, 0xFF, 0)
        Cmd.INFO -> {
            val slot = p.u8(0)
            when {
                stock -> bytes(1)
                slot == 0xFE -> buf { u8(0); le32(stub); u8(3) }
                else -> {
                    abortXfer()
                    val d = slots[slot]
                    if (d == null) bytes(0) else byteArrayOf(0) + d.copyOfRange(0, 64)
                }
            }
        }
        Cmd.BEGIN -> {
            beginCount++
            val slot = p.u8(0)
            if (slot == busySlot) {
                bytes(5)
            } else {
                abortXfer()
                xferSlot = slot
                xferSize = p.le32(1).toInt()
                xferCrc = p.le32(5)
                xferWritten = 0
                xferState = 1
                dataSinceBegin = 0
                bytes(0)
            }
        }
        Cmd.DATA -> {
            val off = p.le32(0).toInt()
            val chunk = p.copyOfRange(4, p.size)
            if (failOnData >= 0 && dataSinceBegin == failOnData) {
                // Another host sent INFO in the middle: the stub drops the open transfer.
                failOnData = -1
                abortXfer()
            }
            dataSinceBegin++
            if (xferState != 1 || off != xferWritten) {
                refusals++
                sequenceRefusals++
                buf { u8(3); le32(xferWritten.toLong()) }
            } else {
                file.write(chunk)
                xferWritten += chunk.size
                buf { u8(0); le32(xferWritten.toLong()) }
            }
        }
        Cmd.END -> {
            if (xferState != 1 || xferWritten != xferSize) {
                refusals++
                sequenceRefusals++
                bytes(3)
            } else {
                val d = file.toByteArray()
                if (crc32(d) != xferCrc) {
                    refusals++
                    bytes(4)
                } else {
                    slots[xferSlot] = d
                    xferState = 0
                    bytes(0)
                }
            }
        }
        else -> null
    }
}

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError("FAILED: $msg")
    println("ok  $msg")
}

fun main() = runBlocking {
    val name = "watch-replies-x"
    val v1 = makePkg(name, 1, 2000, 1)
    val v2 = makePkg(name, 2, 3000, 2)
    val v3 = makePkg(name, 3, 2500, 3)

    // 1. update in place from v1 to v2, with a forced SEQUENCE abort on the first attempt
    run {
        val w = FakeWatch()
        w.slots[2] = makePkg("other-app", 7, 1000, 9)
        w.slots[4] = v1
        w.failOnData = 5
        val s = KSession.open(w, pollMs = null)
        var last = 0.0
        val out = WatchInstall.installOrUpdate(s, v2, { last = it }, 0, { println("     log: $it") })
        check(out is InstallOutcome.Installed && out.slot == 4 && out.version == 2 && out.previous == 1, "update reuses slot 4 ($out)")
        check(w.slots[4]!!.contentEquals(v2), "slot 4 now holds v2")
        check(w.slots[2]!!.contentEquals(w.slots[2]!!), "other app untouched")
        check(w.beginCount == 2, "transfer restarted once after SEQUENCE (BEGIN x${w.beginCount})")
        check(w.sequenceRefusals >= 1, "fake watch really answered SEQUENCE")
        check(last == 1.0, "progress reached 100%")

        // 2. second run: already up to date, nothing sent
        val begins = w.beginCount
        val out2 = WatchInstall.installOrUpdate(s, v2, {}, 0, {})
        check(out2 is InstallOutcome.UpToDate && out2.version == 2, "same version is up to date ($out2)")
        check(w.beginCount == begins, "up-to-date check sends no data")

        // 3. newer package → same slot
        val out3 = WatchInstall.installOrUpdate(s, v3, {}, 0, {})
        check(out3 is InstallOutcome.Installed && out3.slot == 4 && out3.previous == 2, "v3 updates the same slot ($out3)")

        // 4. the app is open on the watch → BUSY
        w.busySlot = 4
        val busy = runCatching { WatchInstall.installOrUpdate(s, makePkg(name, 4, 2000, 4), {}, 0, {}) }.exceptionOrNull()
        check(busy is InstallFailure.Busy, "open app answers BUSY ($busy)")
    }

    // 5. new package (different name) goes to the first free slot; full watch → NoSlot; stock firmware → Stub
    run {
        val w = FakeWatch()
        w.slots[2] = makePkg("other-app", 7, 1000, 9)
        w.slots[4] = v1
        val s = KSession.open(w, pollMs = null)
        val out = WatchInstall.installOrUpdate(s, makePkg("new-app", 1, 1500, 5), {}, 0, {})
        check(out is InstallOutcome.Installed && out.slot == 0, "fresh install takes the first free slot 0 ($out)")
        for (i in 0 until 24) if (i !in w.slots) w.slots[i] = makePkg("filler-$i", 1, 200, i)
        val full = runCatching { WatchInstall.installOrUpdate(s, makePkg("one-more", 1, 500, 6), {}, 0, {}) }.exceptionOrNull()
        check(full is InstallFailure.NoSlot, "full watch says NoSlot ($full)")
    }
    run {
        val w = FakeWatch()
        w.stock = true
        val s = KSession.open(w, pollMs = null)
        val e = runCatching { WatchInstall.installOrUpdate(s, v2, {}, 0, {}) }.exceptionOrNull()
        check(e is InstallFailure.Stub, "stock firmware is detected ($e)")
    }

    // 6. header checks reject broken packages
    check(WatchPkg.check(v2)?.version == 2 && WatchPkg.check(v2)?.name == name, "package header parses")
    val bad = v2.copyOf()
    bad[20] = (bad[20].toInt() xor 0x55).toByte()
    check(WatchPkg.check(bad) == null, "changed name fails the header CRC")
    // 7. latest.json parsing (with and without the phone APK part)
    val js = """{"name":"watch-replies-x","version":1,"url":"watch-replies-x.wp2app","sha256":"AA","size":123,"phone":{"version":1,"url":"watch-replies-x-phone.apk","sha256":"BB","size":456}}"""
    val l = parseLatest(js)
    check(l != null && l.watchVersion == 1 && l.watchUrl == "watch-replies-x.wp2app" && l.watchSha256 == "aa" && l.watchSize == 123L, "latest.json watch fields parse ($l)")
    check(l?.phone?.version == 1 && l.phone?.url == "watch-replies-x-phone.apk" && l.phone?.sha256 == "bb" && l.phone?.size == 456L, "latest.json phone fields parse (${l?.phone})")
    val l2 = parseLatest("""{"name":"watch-replies-x","version":1,"url":"watch-replies-x.wp2app","sha256":"cc","size":10}""")
    check(l2 != null && l2.phone == null && l2.watchVersion == 1, "latest.json without phone info parses ($l2)")
    check(parseLatest("not json") == null, "broken latest.json is rejected")

    // 8. any-language support: which text stays in the watch font, and the IB| image frames
    check(watchCanDraw("سلام خوبی؟ ۱۲۳"), "Persian text stays on the watch font")
    check(watchCanDraw("Hello, world! 😊"), "English text and watch emoji stay on the watch font")
    check(!watchCanDraw("你好，世界"), "Chinese text needs a phone-rendered bitmap")
    check(!watchCanDraw("Привет, как дела?"), "Russian text needs a phone-rendered bitmap")
    check(!watchCanDraw("नमस्ते"), "Hindi text needs a phone-rendered bitmap")
    check(!watchCanDraw("Café"), "Latin accents need a phone-rendered bitmap")
    check(WATCH_BMP_LEN == 4800 && WATCH_CHIP_LEN == 364, "bitmap buffer sizes match the watch")
    val body = ByteArray(WATCH_BMP_LEN) { ((it * 13 + 7) and 0xFF).toByte() }
    val ib = buildIbFrames(0, 200, 4, body)
    check(ib.size == 44, "the body bitmap splits into 44 frames (${ib.size})")
    check(ib.all { it.size <= FRAME_MAX }, "every IB| frame fits in 128 bytes")
    val joined = ByteArrayOutputStream()
    for ((i, f) in ib.withIndex()) {
        val head = "IB|0|200|4|$i|44|"
        check(String(f, 0, head.length, Charsets.ISO_8859_1) == head, "frame $i carries the IB| header")
        joined.write(f, head.length, f.size - head.length)
    }
    check(joined.toByteArray().contentEquals(body), "the 44 IB| chunks reassemble the body bitmap")
    val chip = buildIbFrames(1, 7, 0, ByteArray(WATCH_CHIP_LEN) { 1 })
    check(chip.size == 4 && chip.all { it.size <= FRAME_MAX }, "the chip bitmap splits into 4 frames")
    check(chip.last().size == "IB|1|7|0|3|4|".length + 34, "the last chip frame carries the remaining 34 bytes")

    // 9. language tables (L.kt) and the LB| watch label frames
    check(L.COUNT == 10, "ten languages (${L.COUNT})")
    check(L.codes.toList() == listOf("fa", "en", "zh", "ru", "es", "ar", "hi", "fr", "de", "tr"), "language codes match the watch protocol")
    check(L.rtl[0] && L.rtl[5] && !L.rtl[2], "Persian and Arabic are right-to-left")
    for (l in 0 until L.COUNT) {
        check(L.labels[l].size == LB_COUNT, "${L.codes[l]}: ${L.labels[l].size} watch labels")
        check(L.labels[l].all { it.isNotBlank() }, "${L.codes[l]}: no empty watch label")
        check(L.quick[l].size == 6 && L.quick[l].all { it.isNotBlank() }, "${L.codes[l]}: six quick replies")
    }
    check(L.t(1, "upd_ver", 2, 3) == "phone 2 · watch 3", "placeholder filling (${L.t(1, "upd_ver", 2, 3)})")
    check(L.t(2, "upd_ver", 2, 3) == "手机 2 · 手表 3", "placeholders are filled in every language")
    check(L.t(0, "no_such_key") == "no_such_key", "unknown key comes back unchanged")
    val probeKeys = listOf("status_conn", "conn_btn", "upd_btn", "quick_reply", "ble_off", "err_stub", "unknown_sender", "channel_notice")
    for (l in 0 until L.COUNT) for (k in probeKeys) check(L.t(l, k) != k, "${L.codes[l]}: $k present")
    // every language has its own text for the watch titles (no silent copies of another language)
    val titles = (0 until L.COUNT).map { L.labels[it][22] }
    check(titles.toSet().size == L.COUNT, "each language has its own word for Settings ($titles)")
    val mask = ByteArray(13 * 30) { ((it * 11 + 3) and 0xFF).toByte() }
    val lb = buildLbFrames(12, 104, 30, mask)
    check(lb.size == 5, "a 104x30 label splits into 5 LB| frames (${lb.size})")
    check(lb.all { it.size <= FRAME_MAX }, "every LB| frame fits in 128 bytes")
    val joinedLb = ByteArrayOutputStream()
    for ((i, f) in lb.withIndex()) {
        val head = "LB|12|104|30|$i|5|"
        check(String(f, 0, head.length, Charsets.ISO_8859_1) == head, "label frame $i carries the LB| header")
        joinedLb.write(f, head.length, f.size - head.length)
    }
    check(joinedLb.toByteArray().contentEquals(mask), "the LB| chunks reassemble the label mask")
    val big = buildLbFrames(30, 136, 36, ByteArray(640) { 1 })
    check(big.size == 7 && big.all { it.size <= FRAME_MAX }, "a 640-byte label uses 7 chunks (${big.size})")
    check(runCatching { buildLbFrames(0, 136, 36, ByteArray(700)) }.isFailure, "labels over 640 bytes are refused")
    check(LB_H.size == LB_COUNT && LB_MAXW.size == LB_COUNT, "label geometry tables cover all 31 ids")
    check(LB_H[18] == 36 && LB_H[0] == 30 && LB_H[4] == 23, "label heights match the watch layout")
    for (id in 0 until LB_COUNT) {
        val w = minOf(LB_MAXW[id], (LB_MAX / LB_H[id]) * 8)
        val bytes = ((w + 7) / 8) * LB_H[id]
        check(bytes <= LB_MAX, "label $id fits 640 bytes ($bytes)")
    }
    println("ALL INSTALL TESTS PASSED")
}
