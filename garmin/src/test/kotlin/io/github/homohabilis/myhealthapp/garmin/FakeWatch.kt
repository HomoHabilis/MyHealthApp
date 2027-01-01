/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

/** A simulated watch that checks what the phone sends and answers as Gadgetbridge's code expects a watch to. */
class FakeWatch(private val files: Map<WatchFile, ByteArray>, private val packetSize: Int = 20, private val chunkSize: Int = 60) {
    lateinit var toPhone: (ByteArray) -> Unit
    val received = mutableListOf<GfdiMessage>()
    var corruptChunk = -1
    var linkStatus = 0
    var createStatus = 0
    var app: ByteArray? = null

    /** A real Forerunner 255 numbers its messages once both sides are introduced. */
    private var number: Int? = null

    private val decoder = CobsDecoder()
    private var sending: ByteArray? = null
    private var position = 0
    private var crc = 0
    private var chunks = 0

    private fun directory() = Writer().apply {
        // An entry of a type the app does not know must be ignored.
        u16(1).u8(255).u8(245).u32(0).u32(10).u32(0)
        for ((file, content) in files) {
            u16(file.index).u8(file.type.dataType).u8(file.type.subType).u32(0).u32(content.size.toLong()).u32(file.garminDate)
        }
    }.toByteArray()

    fun onPacket(packet: ByteArray) {
        if (packet[0].toInt() == 0) {
            check(packet.size == 13)
            val reader = Reader(packet, 1)
            val type = reader.u8()
            val client = reader.u64()
            when (type) {
                5 -> toPhone(Writer().u8(0).u8(6).u64(client).u16(0).u8(0).toByteArray())
                0 -> {
                    check(reader.u16() == 1)
                    if (linkStatus != 0) return toPhone(Writer().u8(0).u8(1).u64(client).u16(1).u8(linkStatus).toByteArray())
                    toPhone(Writer().u8(0).u8(1).u64(client).u16(1).u8(0).u8(HANDLE).u8(0).toByteArray())
                    send(MessageType.DEVICE_INFORMATION) {
                        u16(150).u16(3992).u32(123456).u16(2024).u16(375)
                        string("Forerunner 255").string("Forerunner 255").string("Forerunner 255")
                    }
                }
            }
            return
        }
        check(packet[0].toInt() == HANDLE)
        decoder.receive(packet.copyOfRange(1, packet.size)).forEach { onMessage(GfdiMessage.parse(it)) }
    }

    private fun onMessage(message: GfdiMessage) {
        received += message
        val reader = message.reader()
        when (message.type) {
            MessageType.CONFIGURATION -> {
                check(reader.u8() == reader.remaining)
                number = 0
            }
            MessageType.SUPPORTED_FILE_TYPES -> answer(message.type) { u8(1).u8(128).u8(32).string("FIT_TYPE_32") }
            MessageType.DOWNLOAD_REQUEST -> {
                val index = reader.u16()
                val content = if (index == 0) directory() else files.entries.firstOrNull { it.key.index == index }?.value
                if (content == null) return answer(message.type) { u8(1).u32(0) }
                sending = content
                position = 0
                crc = 0
                answer(message.type) { u8(0).u32(content.size.toLong()) }
                sendChunk()
            }
            MessageType.CREATE_FILE -> {
                val size = reader.u32().toInt()
                check(reader.u8() == 255 && reader.u8() == 17)
                if (createStatus == 0) app = ByteArray(size)
                answer(message.type) { u8(createStatus).u16(9).u8(255).u8(17).u16(1) }
            }
            MessageType.UPLOAD_REQUEST -> {
                check(reader.u16() == 9 && reader.u32().toInt() == app!!.size)
                answer(message.type) { u8(0).u32(0).u32(app!!.size.toLong()).u16(0) }
            }
            MessageType.FILE_TRANSFER_DATA -> {
                reader.u8()
                val sum = reader.u16()
                val offset = reader.u32().toInt()
                val part = reader.bytes(reader.remaining)
                check(message.payload.size + 6 <= 500)
                part.copyInto(app!!, offset)
                check(Crc16.compute(app!!, 0, offset + part.size) == sum)
                answer(message.type) { u8(0).u32((offset + part.size).toLong()) }
            }
            MessageType.PROTOBUF_RESPONSE -> {
                val id = reader.u16()
                val offset = reader.u32()
                answer(message.type) { u16(id).u32(offset).u8(0).u8(0) }
            }
            MessageType.RESPONSE -> when (reader.u16()) {
                MessageType.DEVICE_INFORMATION -> if (reader.remaining > 1) send(MessageType.CONFIGURATION) { u8(2).u16(0xFFFF) }
                MessageType.FILE_TRANSFER_DATA -> {
                    check(reader.u8() == Status.ACK)
                    if (reader.u8() == 0) {
                        check(reader.u32() == position.toLong()) { "The phone must name the next position" }
                        sendChunk()
                    } else sending = null
                }
            }
        }
    }

    private fun sendChunk() {
        val content = sending ?: return
        if (position == content.size) {
            sending = null
            return
        }
        val chunk = content.copyOfRange(position, minOf(position + chunkSize, content.size))
        crc = Crc16.compute(chunk, initial = crc)
        val offset = position.toLong()
        position += chunk.size
        val sentCrc = if (chunks++ == corruptChunk) crc xor 1 else crc
        val payload: Writer.() -> Unit = { u8(0).u16(sentCrc).u32(offset).bytes(chunk) }
        send(MessageType.FILE_TRANSFER_DATA, payload)
    }

    fun send(type: Int, payload: Writer.() -> Unit) = send(GfdiMessage(type, Writer().apply(payload).toByteArray()))

    private fun answer(type: Int, extra: Writer.() -> Unit) = send(GfdiMessage.response(type, Status.ACK, extra))

    private fun send(message: GfdiMessage) {
        val type = number?.let { 0x8000 or (it shl 8) or (message.type - MessageType.RESPONSE) } ?: message.type
        number = number?.let { (it + 1) % 32 }
        val encoded = CobsEncoder.encode(GfdiMessage(type, message.payload).toBytes())
        for (part in encoded.toList().chunked(packetSize - 1)) toPhone(byteArrayOf(HANDLE.toByte()) + part.toByteArray())
    }

    private companion object {
        const val HANDLE = 0x85 - 0x100 // above 127, to catch sign mistakes
    }
}
