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
    }

    private fun watch() = FakeWatch(mapOf(run to bigRun, monitor to fit(32), sleep to fit(49)))

    @Test
    fun `connects and introduces itself`() {
        val watch = watch()
        val phone = Phone(watch).run { start() }
        assertEquals("Forerunner 255", phone.ready)
        val introduction = watch.received.filter { it.type == MessageType.RESPONSE }.map { it.payload }.first { it.size > 3 }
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
        assertEquals(Instant.parse("2027-10-31T01:00:00Z"), GarminTime.toInstant(reader.u32()))
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), GarminTime.toInstant(reader.u32()))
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
}
