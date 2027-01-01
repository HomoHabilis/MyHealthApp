/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/** How the phone introduces itself to the watch. */
data class HostInfo(val bluetoothName: String, val manufacturer: String, val model: String)

data class SyncResult(val received: Int, val skipped: Int, val damaged: Int)

/**
 * Speaks Garmin's "multi-link" Bluetooth protocol with one connected watch and downloads its health files.
 *
 * It never tells the watch to archive or delete a file, so Garmin Connect can still collect everything later.
 * The class does no Bluetooth itself: [send] receives each packet to write, and [onPacket] takes each
 * notification. All calls must come from one thread. Use a new instance for every connection.
 */
class GarminSession(
    private val host: HostInfo,
    private val send: (ByteArray) -> Unit,
    private val listener: Listener,
    private val now: () -> Instant = Instant::now,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    interface Listener {
        /** The watch finished its introduction and [startSync] may be called. */
        fun onReady(watchName: String)

        /** The watch does not let this app in. [inUse] means that another app, such as Garmin Connect, holds the link. */
        fun onLinkRefused(inUse: Boolean)

        /** Return false for files that are already stored with the same size. */
        fun wants(file: WatchFile): Boolean
        fun onProgress(done: Int, total: Int, file: WatchFile, percent: Int)
        fun onFile(file: WatchFile, content: ByteArray)
        fun onSyncFinished(result: SyncResult)
        fun onSyncFailed(reason: String)

        /** The app is on the watch, or [problem] says why not. */
        fun onInstalled(problem: String?) = Unit
        fun onInstallProgress(percent: Int) = Unit

        /** Our app on the watch asks something. Return the answer, or null if there is none right now. */
        fun onAppRequest(request: Any?): Any? = null

        /** Protocol steps for troubleshooting. Never contains health data. */
        fun onLog(line: String)
    }

    /** Largest packet the connection accepts, which is the negotiated MTU minus 3. */
    var maxPacketSize = 20

    /** Grows with every new part of a file, in either direction. If it stands still, the transfer is stuck even if the watch keeps talking. */
    var bytesMoved = 0L
        private set

    val isSyncing get() = sync != null
    val isReady get() = ready && gfdiHandle != 0

    /** Garmin's number for the model, known once the watch is ready. */
    var product = 0
        private set

    private class Download(val file: WatchFile?) {
        var content: ByteArray? = null
        var position = 0
        var crc = 0
        var lastPercent = -1
    }

    private class Sync {
        val queue = ArrayDeque<WatchFile>()
        var current: Download? = Download(null)
        var total = 0
        var received = 0
        var skipped = 0
        var damaged = 0
    }

    private class Upload(val content: ByteArray) {
        var position = 0
        var crc = 0
        var lastPercent = -1
    }

    private var upload: Upload? = null
    private val decoder = CobsDecoder()
    private var gfdiHandle = 0
    private var ready = false
    private var watchName = "Garmin watch"
    private var sync: Sync? = null

    /** Messages that arrive or leave in parts, by their number. */
    private val arriving = HashMap<Int, ByteArray>()
    private val leaving = HashMap<Int, ByteArray>()

    /** Call once notifications are enabled. */
    fun start() {
        log("Closing old links")
        send(linkRequest(LINK_CLOSE_ALL_REQUEST) { u16(0) })
    }

    fun startSync() {
        check(ready) { "The watch is not ready" }
        if (sync != null || upload != null) return
        sync = Sync()
        log("Requesting the file list")
        requestDownload(0)
    }

    /** Copies an app (a .prg file) to the watch, which then installs it by itself. */
    fun install(app: ByteArray) {
        check(ready) { "The watch is not ready" }
        if (sync != null || upload != null) return
        upload = Upload(app)
        log("Offering an app of ${app.size} bytes")
        write(MessageType.CREATE_FILE) {
            u32(app.size.toLong()).u8(APP_DATA_TYPE).u8(APP_SUB_TYPE)
            u16(0).u8(0).u8(0).u16(0xFFFF).u16(0).u64(Random.nextLong())
        }
    }

    fun onPacket(packet: ByteArray) {
        if (packet.isEmpty()) return
        try {
            val handle = packet[0].toInt() and 0xFF
            when {
                handle == 0 -> onLinkManagement(Reader(packet, 1))
                handle == gfdiHandle -> decoder.receive(packet.copyOfRange(1, packet.size)).forEach(::onRawMessage)
                else -> log("Ignored a packet for link $handle")
            }
        } catch (e: ProtocolException) {
            log("Ignored a packet: ${e.message}")
        }
    }

    private fun onLinkManagement(reader: Reader) {
        val type = reader.u8()
        if (reader.u64() != CLIENT_ID) return
        when (type) {
            LINK_CLOSE_ALL_RESPONSE -> {
                gfdiHandle = 0
                decoder.reset()
                log("Opening the message link")
                send(linkRequest(LINK_REGISTER_REQUEST) { u16(SERVICE_GFDI).u8(0) })
            }
            LINK_REGISTER_RESPONSE -> {
                val service = reader.u16()
                val status = reader.u8()
                if (service != SERVICE_GFDI) return
                if (status != 0) {
                    log("The watch refused the message link (status $status)")
                    listener.onLinkRefused(inUse = status == LINK_IN_USE)
                    return
                }
                gfdiHandle = reader.u8()
                log("Message link open")
            }
            LINK_CLOSE_RESPONSE -> if (reader.u16() == SERVICE_GFDI) {
                gfdiHandle = 0
                ready = false
                failSync("The watch closed the link")
                endInstall("The watch closed the link")
            }
        }
    }

    private fun onRawMessage(raw: ByteArray) {
        try {
            onMessage(GfdiMessage.parse(raw))
        } catch (e: ProtocolException) {
            log("Ignored a message: ${e.message}")
        }
    }

    private fun onMessage(message: GfdiMessage) {
        val reader = message.reader()
        when (message.type) {
            MessageType.RESPONSE -> onResponse(reader)
            MessageType.DEVICE_INFORMATION -> onDeviceInformation(reader)
            MessageType.CONFIGURATION -> onConfiguration()
            MessageType.CURRENT_TIME_REQUEST -> onTimeRequest(reader.u32())
            MessageType.FILE_TRANSFER_DATA -> onFileData(reader)
            MessageType.AUTH_NEGOTIATION -> {
                val unknown = reader.u8()
                val flags = reader.u32()
                log("The watch asked to negotiate authentication (flags $flags)")
                respond(message.type) { u8(0).u8(unknown).u32(flags) }
            }
            MessageType.NOTIFICATION_SUBSCRIPTION -> {
                val enable = reader.u8()
                // This app does not forward phone notifications.
                respond(message.type) { u8(NOTIFICATIONS_DISABLED).u8(enable).u8(0) }
            }
            MessageType.PROTOBUF_REQUEST, MessageType.PROTOBUF_RESPONSE -> onProtobuf(message.type, reader)
            MUSIC_CAPABILITIES -> respond(message.type) { u8(0) }
            in PLAIN_ACK -> respond(message.type)
            else -> log("Unhandled message type ${message.type}")
        }
    }

    /**
     * Web requests of our own watch app get an answer. Weather, calendar and similar services are turned down,
     * because this app does not offer them.
     */
    private fun onProtobuf(type: Int, reader: Reader) {
        val id = reader.u16()
        val offset = reader.u32()
        fun acknowledge(kept: Boolean) = respond(type) {
            u16(id).u32(offset).u8(if (kept) 0 else PROTOBUF_DISCARDED).u8(if (kept) 0 else PROTOBUF_UNKNOWN_MESSAGE)
        }
        if (type != MessageType.PROTOBUF_REQUEST) return acknowledge(kept = false)
        val total = reader.u32()
        val part = reader.bytes(reader.u32().coerceIn(-1, Int.MAX_VALUE.toLong()).toInt())
        val before = if (offset == 0L) ByteArray(0) else arriving[id]
        if (before == null || before.size.toLong() != offset || total > MAX_REQUEST || (offset == 0L && !AppRequest.mayStart(part))) {
            arriving -= id
            return acknowledge(kept = false)
        }
        val data = before + part
        if (data.size < total) {
            if (arriving.size >= MAX_ARRIVING) arriving.clear()
            arriving[id] = data
            return acknowledge(kept = true)
        }
        arriving -= id
        val request = try {
            AppRequest.parse(data)
        } catch (e: ProtocolException) {
            null
        }
        if (request == null || !request.url.startsWith(APP_ADDRESS)) return acknowledge(kept = false)
        if (offset == 0L) respond(type) else acknowledge(kept = true)
        log("The watch app asked with ${request.body.size} bytes${if (request.wantsCompression) ", compression allowed" else ""}")
        val answer = try {
            listener.onAppRequest(MonkeyValue.decode(request.body))
        } catch (e: ProtocolException) {
            log("Cannot read what the watch app sent: ${e.message}, starts with ${request.body.take(4).joinToString("") { "%02x".format(it) }}")
            null
        }
        val content = request.answer(answer)
        log("Answering the watch app with ${content.size} bytes${if (answer == null) ", without data" else ""}")
        if (leaving.size >= MAX_ARRIVING) leaving.clear()
        leaving[id] = content
        sendPart(id, 0)
    }

    private fun sendPart(id: Int, offset: Int) {
        val content = leaving[id] ?: return
        if (offset >= content.size) {
            leaving -= id
            return
        }
        val part = content.copyOfRange(offset, minOf(offset + PROTOBUF_PART, content.size))
        write(MessageType.PROTOBUF_RESPONSE) { u16(id).u32(offset.toLong()).u32(content.size.toLong()).u32(part.size.toLong()).bytes(part) }
    }

    private fun onDeviceInformation(reader: Reader) {
        val protocol = reader.u16()
        product = reader.u16()
        reader.u32() // unit number: identifies the watch, so it is not logged
        val software = reader.u16()
        val maxMessage = reader.u16()
        reader.string()
        watchName = reader.string()
        log("$watchName, product $product, firmware ${software / 100}.%02d, protocol $protocol, messages up to $maxMessage".format(software % 100))
        // This is also the acknowledgement. A separate one would be a second answer to the same message.
        respond(MessageType.DEVICE_INFORMATION) {
            u16(OUR_PROTOCOL).u16(0xFFFF).u32(0xFFFFFFFFL).u16(OUR_SOFTWARE).u16(0xFFFF)
            string(host.bluetoothName).string(host.manufacturer).string(host.model)
            u8(if (protocol / 100 == 1) 1 else 0)
        }
    }

    private fun onConfiguration() {
        respond(MessageType.CONFIGURATION)
        write(MessageType.CONFIGURATION) { u8(CAPABILITY_BYTES).bytes(ByteArray(CAPABILITY_BYTES) { -1 }) }
        systemEvent(SystemEvent.TIME_UPDATED)
        write(MessageType.DEVICE_SETTINGS) {
            u8(3)
            for (setting in listOf(SETTING_AUTO_UPLOAD, SETTING_WEATHER, SETTING_WEATHER_ALERTS)) u8(setting).u8(1).u8(0)
        }
        systemEvent(SystemEvent.SYNC_READY)
        write(MessageType.SUPPORTED_FILE_TYPES)
    }

    private fun onTimeRequest(reference: Long) {
        val instant = now()
        val rules = zone.rules
        val next = rules.nextTransition(instant)
        val afterNext = next?.let { rules.nextTransition(it.instant) }
        fun garmin(at: Instant?) = at?.let { GarminTime.fromEpochSeconds(it.epochSecond) } ?: 0L
        respond(MessageType.CURRENT_TIME_REQUEST) {
            u32(reference)
            u32(garmin(instant))
            u32(rules.getOffset(instant).totalSeconds.toLong())
            u32(garmin(next?.instant))
            u32(garmin(afterNext?.instant))
        }
    }

    private fun onResponse(reader: Reader) {
        val original = reader.u16()
        val status = reader.u8()
        when (original) {
            MessageType.SUPPORTED_FILE_TYPES -> {
                log("The watch is ready (status $status)")
                if (!ready) {
                    ready = true
                    listener.onReady(watchName)
                }
            }
            MessageType.DOWNLOAD_REQUEST -> {
                if (status != Status.ACK) return failSync("The watch refused the download (status $status)")
                val downloadStatus = reader.u8()
                onDownloadAccepted(downloadStatus, reader.u32())
            }
            MessageType.CREATE_FILE -> {
                if (upload == null) return
                val result = if (status == Status.ACK) reader.u8() else -1
                if (result != 0) return endInstall(
                    when (result) {
                        NO_SPACE, NO_SPACE_FOR_TYPE -> "There is no space left on the watch"
                        NO_SLOTS -> "The watch already holds as many apps as it can"
                        else -> "The watch does not take apps this way (status $status, $result)"
                    },
                )
                val index = reader.u16()
                write(MessageType.UPLOAD_REQUEST) { u16(index).u32(upload!!.content.size.toLong()).u32(0).u16(0) }
            }
            MessageType.UPLOAD_REQUEST -> {
                if (upload == null) return
                val result = if (status == Status.ACK) reader.u8() else -1
                if (result != 0) return endInstall("The watch refused the app (status $status, $result)")
                sendAppPart(reader.u32())
            }
            MessageType.FILE_TRANSFER_DATA -> {
                if (upload == null) return
                val result = if (status == Status.ACK) reader.u8() else -1
                val offset = if (status == Status.ACK) reader.u32() else -1
                // Like Gadgetbridge, this counts an app that arrived in full, whatever else the watch says.
                if (result != 0 && offset < upload!!.content.size) return endInstall("The copy was interrupted (status $status, $result)")
                sendAppPart(offset)
            }
            MessageType.PROTOBUF_RESPONSE -> {
                if (reader.remaining < 8) return // the short form, for answers that fit into one part
                val id = reader.u16()
                val offset = reader.u32()
                val kept = reader.u8()
                val code = reader.u8()
                if (status == Status.ACK && kept == 0 && code == 0) return sendPart(id, offset.toInt() + PROTOBUF_PART)
                leaving -= id
                log("The watch did not take the answer (status $status, $kept, $code)")
            }
            else -> if (status != Status.ACK) log("Message $original answered with status $status")
        }
    }

    private fun onDownloadAccepted(downloadStatus: Int, size: Long) {
        val sync = sync ?: return
        val download = sync.current ?: return
        if (downloadStatus != 0) {
            if (download.file == null) return failSync("The watch did not share its file list (status $downloadStatus)")
            log("${download.file.type} file unavailable (status $downloadStatus)")
            sync.damaged++
            return downloadNext(sync)
        }
        if (size > MAX_FILE_SIZE) return failSync("The watch announced a file of $size bytes")
        download.content = ByteArray(size.toInt())
        if (size == 0L) onDownloadComplete(sync, download)
    }

    private fun onFileData(reader: Reader) {
        reader.u8() // flags
        val crc = reader.u16()
        val offset = reader.u32()
        val data = reader.bytes(reader.remaining)
        val sync = sync
        val download = sync?.current
        val content = download?.content
        if (sync == null || download == null || content == null) return answerData(TRANSFER_ABORT, offset)

        if (offset + data.size <= download.position) return answerData(TRANSFER_OK, offset + data.size) // a repeat
        if (offset != download.position.toLong() || download.position + data.size > content.size) {
            answerData(TRANSFER_ABORT, offset)
            return failSync("A part of a file went missing")
        }
        val running = Crc16.compute(data, initial = download.crc)
        if (running != crc) {
            answerData(TRANSFER_ABORT, offset)
            return failSync("A part of a file arrived damaged")
        }
        data.copyInto(content, download.position)
        download.position += data.size
        download.crc = running
        bytesMoved += data.size
        // Names the next expected position. Some watches repeat the same part forever if it is this part's own.
        answerData(TRANSFER_OK, offset + data.size)

        download.file?.let { file ->
            val percent = (download.position * 100L / content.size).toInt()
            if (percent / 10 != download.lastPercent / 10 || download.lastPercent < 0) {
                download.lastPercent = percent
                listener.onProgress(sync.received + sync.damaged, sync.total, file, percent)
            }
        }
        if (download.position == content.size) onDownloadComplete(sync, download)
    }

    private fun onDownloadComplete(sync: Sync, download: Download) {
        val content = download.content!!
        val file = download.file
        if (file == null) {
            val files = try {
                WatchFile.parseDirectory(content)
            } catch (e: ProtocolException) {
                return failSync("Unreadable file list: ${e.message}")
            }
            val (wanted, known) = files.partition(listener::wants)
            // Newest first, with the large activity files last, so an interrupted sync still helps.
            sync.queue += wanted.sortedWith(compareBy<WatchFile> { it.type == FileType.ACTIVITY }.thenByDescending { it.garminDate })
            sync.total = sync.queue.size
            sync.skipped = known.size
            log("${files.size} health files on the watch, ${wanted.size} to download")
        } else if (FitFile.isIntact(content)) {
            sync.received++
            listener.onFile(file, content)
        } else {
            sync.damaged++
            log("${file.type} file of ${content.size} bytes failed its check")
        }
        downloadNext(sync)
    }

    private fun downloadNext(sync: Sync) {
        val next = sync.queue.removeFirstOrNull()
        if (next == null) {
            this.sync = null
            systemEvent(SystemEvent.SYNC_COMPLETE)
            listener.onSyncFinished(SyncResult(sync.received, sync.skipped, sync.damaged))
            return
        }
        sync.current = Download(next)
        requestDownload(next.index)
    }

    /** The watch names the position it expects next, which is the end once it has everything. */
    private fun sendAppPart(offset: Long) {
        val upload = upload ?: return
        if (offset != upload.position.toLong()) return endInstall("A part of the app went missing")
        if (upload.position == upload.content.size) {
            systemEvent(SystemEvent.SYNC_COMPLETE)
            return endInstall(null)
        }
        val part = upload.content.copyOfRange(upload.position, minOf(upload.position + APP_PART, upload.content.size))
        upload.crc = Crc16.compute(part, initial = upload.crc)
        write(MessageType.FILE_TRANSFER_DATA) { u8(0).u16(upload.crc).u32(offset).bytes(part) }
        upload.position += part.size
        bytesMoved += part.size
        val percent = (upload.position * 100L / upload.content.size).toInt()
        if (percent / 10 != upload.lastPercent / 10 || upload.lastPercent < 0) {
            upload.lastPercent = percent
            listener.onInstallProgress(percent)
        }
    }

    private fun endInstall(problem: String?) {
        if (upload == null) return
        upload = null
        log(if (problem == null) "The watch has the app" else "Install failed: $problem")
        listener.onInstalled(problem)
    }

    private fun failSync(reason: String) {
        if (sync == null) return
        sync = null
        log("Sync failed: $reason")
        listener.onSyncFailed(reason)
    }

    private fun requestDownload(index: Int) =
        write(MessageType.DOWNLOAD_REQUEST) { u16(index).u32(0).u8(REQUEST_NEW).u16(0).u32(0) }

    private fun answerData(transferStatus: Int, offset: Long) =
        respond(MessageType.FILE_TRANSFER_DATA) { u8(transferStatus).u32(offset) }

    private fun systemEvent(event: Int) = write(MessageType.SYSTEM_EVENT) { u8(event).u8(0) }

    private fun respond(to: Int, extra: Writer.() -> Unit = {}) = write(GfdiMessage.response(to, Status.ACK, extra))

    private fun write(type: Int, payload: Writer.() -> Unit = {}) = write(GfdiMessage(type, Writer().apply(payload).toByteArray()))

    private fun write(message: GfdiMessage) {
        if (gfdiHandle == 0) return log("Dropped message ${message.type}: the link is closed")
        val encoded = CobsEncoder.encode(message.toBytes())
        val chunk = maxPacketSize - 1
        for (start in encoded.indices step chunk) {
            val part = encoded.copyOfRange(start, minOf(start + chunk, encoded.size))
            send(byteArrayOf(gfdiHandle.toByte()) + part)
        }
    }

    private fun linkRequest(type: Int, extra: Writer.() -> Unit) =
        Writer().u8(0).u8(type).u64(CLIENT_ID).apply(extra).toByteArray().copyOf(LINK_REQUEST_SIZE)

    private fun log(line: String) = listener.onLog(line)

    private companion object {
        const val CLIENT_ID = 2L
        const val LINK_REQUEST_SIZE = 13
        const val LINK_REGISTER_REQUEST = 0
        const val LINK_REGISTER_RESPONSE = 1
        const val LINK_CLOSE_RESPONSE = 3
        const val LINK_IN_USE = 3 // status of a register response
        const val LINK_CLOSE_ALL_REQUEST = 5
        const val LINK_CLOSE_ALL_RESPONSE = 6
        const val SERVICE_GFDI = 1

        // The values Gadgetbridge introduces itself with, which watches are known to accept.
        const val OUR_PROTOCOL = 150
        const val OUR_SOFTWARE = 7791
        const val CAPABILITY_BYTES = 13

        const val SETTING_AUTO_UPLOAD = 6
        const val SETTING_WEATHER = 7
        const val SETTING_WEATHER_ALERTS = 8
        const val NOTIFICATIONS_DISABLED = 1
        const val PROTOBUF_DISCARDED = 1
        const val PROTOBUF_UNKNOWN_MESSAGE = 201
        const val PROTOBUF_PART = 375
        const val MAX_REQUEST = 64 * 1024
        const val MAX_ARRIVING = 8

        /** Names ending in .invalid exist nowhere, so nothing leaves the phone if another app gets this request. */
        const val APP_ADDRESS = "https://myhealthapp.invalid/"
        const val REQUEST_NEW = 1
        const val TRANSFER_OK = 0
        const val TRANSFER_ABORT = 2
        const val MAX_FILE_SIZE = 64L * 1024 * 1024

        const val APP_DATA_TYPE = 255
        const val APP_SUB_TYPE = 17
        const val APP_PART = 487 // makes a message of 500 bytes, as in Gadgetbridge
        const val NO_SPACE = 2
        const val NO_SLOTS = 4
        const val NO_SPACE_FOR_TYPE = 5

        const val MUSIC_CAPABILITIES = 5042

        /** Weather, system events, find my phone, music control. */
        val PLAIN_ACK = setOf(5014, MessageType.SYSTEM_EVENT, 5039, 5040, 5041)
    }
}
