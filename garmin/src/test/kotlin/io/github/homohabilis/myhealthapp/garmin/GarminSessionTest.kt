/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GarminSessionTest {
    private fun fit(value: Long) = FitBuilder().record(0, Triple(0, FitBuilder.ENUM, value)).build()

    private val monitor = WatchFile(10, FileType.MONITOR, fit(32).size.toLong(), 1_100_000_000)
    private val sleep = WatchFile(11, FileType.SLEEP, fit(49).size.toLong(), 1_100_050_000)
    private val run = WatchFile(12, FileType.ACTIVITY, 0, 1_100_090_000)
    private val bigRun = FitBuilder().apply { repeat(400) { record(20, Triple(3, FitBuilder.UINT8, 100L + it % 50)) } }.build()

    private inner class Phone(watch: FakeWatch, val stored: Set<String> = emptySet(), packetSize: Int = 20) : GarminSession.Listener {
        val files = mutableListOf<Pair<WatchFile, ByteArray>>()
        val log = mutableListOf<String>()
        var ready: String? = null
        var result: SyncResult? = null
        var failure: String? = null
        var refusedInUse: Boolean? = null
        // Packets are queued, as over real Bluetooth, so answers never arrive in the middle of a call.
        private val inbox = ArrayDeque<() -> Unit>()
        val session = GarminSession(
            HostInfo("Pixel", "Google", "Pixel 11 Pro"),
            { packet -> check(packet.size <= packetSize); inbox += { watch.onPacket(packet) } },
            this,
            { Instant.parse("2026-12-31T12:00:00Z") },
            ZoneId.of("Europe/Madrid"),
        ).also { it.maxPacketSize = packetSize }

        init {
            watch.toPhone = { packet -> inbox += { session.onPacket(packet) } }
        }

        fun run(action: GarminSession.() -> Unit) = apply {
            session.action()
            while (inbox.isNotEmpty()) inbox.removeFirst()()
        }

        override fun onReady(watchName: String) { ready = watchName }
        override fun onLinkRefused(inUse: Boolean) { refusedInUse = inUse }
        override fun wants(file: WatchFile) = file.key !in stored
        override fun onProgress(done: Int, total: Int, file: WatchFile, percent: Int) = Unit
        override fun onFile(file: WatchFile, content: ByteArray) { files += file to content }
        override fun onSyncFinished(result: SyncResult) { this.result = result }
        override fun onSyncFailed(reason: String) { failure = reason }
        override fun onLog(line: String) { log += line }
        var asked: Any? = null
        val installs = mutableListOf<String?>()
        override fun onInstalled(problem: String?) { installs += problem }
        var answer: Any? = null
        override fun onAppRequest(request: Any?): Any? { asked = request; return answer }
    }

    private fun watch() = FakeWatch(mapOf(run to bigRun, monitor to fit(32), sleep to fit(49)))

    @Test
    fun `connects and introduces itself`() {
        val watch = watch()
        val phone = Phone(watch).run { start() }
        assertEquals("Forerunner 255", phone.ready)
        val answers = watch.received.filter { it.type == MessageType.RESPONSE }.map { it.payload }
        val introduction = answers.single { Reader(it).u16() == MessageType.DEVICE_INFORMATION } // once, not twice
        val reader = Reader(introduction)
        assertEquals(MessageType.DEVICE_INFORMATION, reader.u16())
        assertEquals(Status.ACK, reader.u8())
        assertEquals(150, reader.u16())
        reader.bytes(2 + 4 + 2 + 2)
        assertEquals(listOf("Pixel", "Google", "Pixel 11 Pro"), List(3) { reader.string() })
        assertEquals(1, reader.u8())
        assertFalse(phone.log.any { "123456" in it }) // the unit number stays out of the log
    }

    @Test
    fun `reports that another app holds the watch`() {
        val phone = Phone(watch().apply { linkStatus = 3 }).run { start() }
        assertEquals(true, phone.refusedInUse)
        assertEquals(null, phone.ready)
        assertEquals(false, Phone(watch().apply { linkStatus = 4 }).run { start() }.refusedInUse)
    }

    @Test
    fun `downloads every file, activities last`() {
        val phone = Phone(watch()).run { start() }.run { startSync() }
        assertEquals(SyncResult(received = 3, skipped = 0, damaged = 0), phone.result)
        assertEquals(listOf(11, 10, 12), phone.files.map { it.first.index })
        assertArrayEquals(bigRun, phone.files.last().second)
    }

    @Test
    fun `works with large packets`() {
        val watch = FakeWatch(mapOf(run to bigRun), packetSize = 512, chunkSize = 480)
        val phone = Phone(watch, packetSize = 512).run { start() }.run { startSync() }
        assertArrayEquals(bigRun, phone.files.single().second)
    }

    @Test
    fun `never archives or deletes files on the watch`() {
        val watch = watch()
        Phone(watch).run { start() }.run { startSync() }
        assertTrue(watch.received.none { it.type == 5008 })
    }

    @Test
    fun `skips stored files`() {
        val phone = Phone(watch(), stored = setOf(run.key, sleep.key)).run { start() }.run { startSync() }
        assertEquals(SyncResult(received = 1, skipped = 2, damaged = 0), phone.result)
    }

    @Test
    fun `stops when a part arrives damaged, and can sync again`() {
        val watch = watch().apply { corruptChunk = 5 }
        val phone = Phone(watch).run { start() }.run { startSync() }
        assertEquals("A part of a file arrived damaged", phone.failure)
        assertNull(phone.result)
        phone.files.clear()
        phone.run { startSync() }
        assertEquals(3, phone.result?.received)
    }

    @Test
    fun `reports a file that is not valid FIT and continues`() {
        val watch = FakeWatch(mapOf(monitor to ByteArray(200) { 7 }, sleep to fit(49)))
        val phone = Phone(watch).run { start() }.run { startSync() }
        assertEquals(SyncResult(received = 1, skipped = 0, damaged = 1), phone.result)
    }

    @Test
    fun `answers the time with the next clock changes`() {
        val watch = watch()
        val phone = Phone(watch).run { start() }
        phone.run { watch.send(MessageType.CURRENT_TIME_REQUEST) { u32(77) } }
        val reader = watch.received.last().reader()
        assertEquals(MessageType.CURRENT_TIME_REQUEST, reader.u16())
        reader.u8()
        assertEquals(77, reader.u32())
        assertEquals(Instant.parse("2026-12-31T12:00:00Z"), GarminTime.toInstant(reader.u32()))
        assertEquals(3600, reader.u32())
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), GarminTime.toInstant(reader.u32()))
        assertEquals(Instant.parse("2027-10-31T01:00:00Z"), GarminTime.toInstant(reader.u32()))
    }

    @Test
    fun `reads numbered message types`() {
        // Recorded from a Forerunner 255 with firmware 29.52.
        val expected = mapOf(33332 to MessageType.CURRENT_TIME_REQUEST, 34091 to MessageType.PROTOBUF_REQUEST,
            36644 to MessageType.NOTIFICATION_SUBSCRIPTION, 37892 to MessageType.FILE_TRANSFER_DATA)
        for ((field, type) in expected) assertEquals(type, GfdiMessage.parse(GfdiMessage(field, ByteArray(0)).toBytes()).type)
    }

    @Test
    fun `survives garbage`() {
        val phone = Phone(watch()).run { start() }
        phone.run {
            onPacket(byteArrayOf())
            onPacket(byteArrayOf(0))
            onPacket(byteArrayOf(0x85.toByte(), 0, 5, 1, 2, 0))
            onPacket(byteArrayOf(9, 1, 2))
            startSync()
        }
        assertEquals(3, phone.result?.received)
    }

    @Test
    fun `copies an app to the watch`() {
        for (size in listOf(1, 487, 20_716)) {
            val app = ByteArray(size) { (it * 7).toByte() }
            val watch = watch()
            val phone = Phone(watch).run { start() }.run { install(app) }
            assertEquals(listOf(null), phone.installs)
            assertArrayEquals(app, watch.app)
            assertEquals(3992, phone.session.product)
            phone.run { startSync() }
            assertEquals(3, phone.result?.received)
        }
    }

    @Test
    fun `says why an app was not installed`() {
        val phone = Phone(watch().apply { createStatus = 2 }).run { start() }.run { install(ByteArray(10)) }
        assertEquals(listOf<String?>("There is no space left on the watch"), phone.installs)
    }

    /** A web request as the watch sends it, by the field numbers that Gadgetbridge documents. */
    private fun webRequest(url: String, body: ByteArray): ByteArray {
        fun field(number: Int, content: ByteArray): ByteArray {
            val size = content.size
            val length = if (size < 128) byteArrayOf(size.toByte()) else byteArrayOf((size and 127 or 128).toByte(), (size shr 7).toByte())
            return byteArrayOf((number * 8 + 2).toByte()) + length + content
        }
        return field(2, field(1, field(1, url.toByteArray()) + byteArrayOf(16, 3) + field(4, body)))
    }

    private fun Phone.receive(watch: FakeWatch, id: Int, message: ByteArray, partSize: Int) = run {
        for (start in message.indices step partSize) {
            val part = message.copyOfRange(start, minOf(start + partSize, message.size))
            watch.send(MessageType.PROTOBUF_REQUEST) { u16(id).u32(start.toLong()).u32(message.size.toLong()).u32(part.size.toLong()).bytes(part) }
        }
    }

    private val asked = mapOf("v" to 1, "add" to List(30) { listOf(1_798_767_308 + it, 0, 250) })

    @Test
    fun `answers the watch app in parts`() {
        val watch = watch()
        val phone = Phone(watch).run { start() }
        phone.answer = mapOf("added" to List(300) { it })
        phone.receive(watch, 7, webRequest("https://myhealthapp.invalid/watch", MonkeyValue.encode(asked)), 375)
        assertEquals(asked, phone.asked)

        val parts = watch.received.filter { it.type == MessageType.PROTOBUF_RESPONSE }.map { it.reader() }
        assertTrue(parts.size > 3)
        var whole = ByteArray(0)
        for (reader in parts) {
            assertEquals(7, reader.u16())
            assertEquals(whole.size.toLong(), reader.u32())
            reader.u32()
            whole += reader.bytes(reader.u32().toInt())
        }
        // Ends with the encoded value and the mark that it is not compressed.
        val value = MonkeyValue.encode(phone.answer)
        assertArrayEquals(value + byteArrayOf(40, 0), whole.copyOfRange(whole.size - value.size - 2, whole.size))
        assertFalse(phone.log.any { "250" in it })
    }

    @Test
    fun `says so when there is no answer, and turns down other requests`() {
        val watch = watch()
        val phone = Phone(watch).run { start() }
        phone.receive(watch, 8, webRequest("https://myhealthapp.invalid/watch", MonkeyValue.encode(mapOf("v" to 1))), 375)
        // Service 2, response 2, status 100, web status 503.
        assertArrayEquals(byteArrayOf(18, 9, 18, 7, 8, 100, 16, 0xF7.toByte(), 3, 40, 0), watch.received.last().payload.drop(14).toByteArray())

        phone.asked = null
        phone.receive(watch, 9, webRequest("https://example.com/", MonkeyValue.encode(asked)), 375)
        phone.receive(watch, 10, byteArrayOf(66, 1, 0), 375)
        assertNull(phone.asked)
        val refusal = watch.received.last().reader()
        assertEquals(listOf(MessageType.PROTOBUF_REQUEST, 0, 10, 0L, 1, 100),
            listOf<Any>(refusal.u16(), refusal.u8(), refusal.u16(), refusal.u32(), refusal.u8(), refusal.u8()))
    }
}
