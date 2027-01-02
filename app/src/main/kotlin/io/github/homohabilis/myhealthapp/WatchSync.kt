/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import io.github.homohabilis.myhealthapp.garmin.GarminSession
import io.github.homohabilis.myhealthapp.garmin.HostInfo
import io.github.homohabilis.myhealthapp.garmin.SyncResult
import io.github.homohabilis.myhealthapp.garmin.WatchFile
import java.util.UUID

/**
 * Connects to the watch over Bluetooth and syncs. Afterwards it stays connected while [keepLink] is set, so that
 * the app on the watch can send its entries and fetch insights. Everything runs on its own thread.
 */
@SuppressLint("MissingPermission") // MainActivity asks for the permission before using this class.
class WatchSync(private val context: Context, private val store: HealthStore, private val events: Events) {
    /** Called on the background thread. */
    interface Events {
        fun onStatus(text: String)
        fun onLog(line: String)
        fun onFinished(message: String, success: Boolean)

        /** The app on the watch asks something. Return null if there is no answer right now. */
        fun onAppRequest(request: Any?): Any?
    }

    private val thread = HandlerThread("watch-sync").apply { start() }
    private val handler = Handler(thread.looper)

    private var device: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null
    private var session: GarminSession? = null
    private var output: BluetoothGattCharacteristic? = null
    private var input: BluetoothGattCharacteristic? = null
    private val outbox = ArrayDeque<ByteArray>()
    private var writing = false
    private var discovering = false
    private var packetSize = 20
    private var attempts = 0
    private var waitingForBond = false

    /** An app that waits to be copied to the watch. */
    private var install: ByteArray? = null

    /** The sync is over, and the link stays open only for the app on the watch. */
    private var resting = false

    /** Set while the app is on the screen. */
    @Volatile
    private var keepLink = false

    private val timeout = Runnable { finish("The watch stopped answering. Keep it close and try again.", false) }

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val changed = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            if (!waitingForBond || changed?.address != device?.address) return
            when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                BluetoothDevice.BOND_BONDED -> {
                    waitingForBond = false
                    events.onLog("Paired")
                    connect()
                }
                BluetoothDevice.BOND_NONE -> finish("Pairing did not work. Open \"Pair Phone\" on the watch and try again.", false)
            }
        }
    }

    init {
        context.registerReceiver(
            bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), null, handler, Context.RECEIVER_EXPORTED,
        )
    }

    /** Syncs, or copies [app] to the watch instead. */
    fun start(target: BluetoothDevice, app: ByteArray? = null) = handler.post {
        if (resting && target.address == device?.address && session?.isReady == true) {
            resting = false
            restartTimeout()
            install = app
            events.onStatus(if (app == null) "Looking for new data" else "Copying the app to the watch")
            begin()
            return@post
        }
        if (resting) disconnect()
        if (device != null) return@post
        device = target
        install = app
        attempts = 0
        if (target.bondState == BluetoothDevice.BOND_BONDED) return@post connect()
        waitingForBond = true
        events.onStatus("Pairing. Confirm on the watch and on the phone.")
        restartTimeout(PAIRING_TIMEOUT)
        if (target.bondState == BluetoothDevice.BOND_NONE && !target.createBond()) {
            finish("The phone could not start pairing.", false)
        }
    }

    private fun begin() {
        val session = session ?: return
        val app = install ?: return session.startSync()
        install = null
        // The file is built for this one model, and the watch might not check that before it stores the app.
        if (session.product != FORERUNNER_255) {
            handler.post { finish("The watch app is only made for the Forerunner 255 so far.", false) }
        } else {
            session.install(app)
        }
    }

    /** Nothing is left to do. */
    private fun rest(message: String) {
        if (keepLink) {
            resting = true
            handler.removeCallbacks(timeout)
            events.onFinished(message, true)
        } else {
            // Leaves time to send the last message.
            handler.postDelayed({ finish(message, true) }, FAREWELL_DELAY)
        }
    }

    /** Without it, the watch is released as soon as nothing is being synced, so that other apps can reach it. */
    fun keepLink(keep: Boolean) {
        keepLink = keep
        if (!keep) handler.post {
            if (resting && !keepLink) {
                disconnect()
                events.onLog("Released the watch")
            }
        }
    }

    fun close() {
        handler.post {
            disconnect()
            context.unregisterReceiver(bondReceiver)
            thread.quitSafely()
        }
    }

    private fun connect() {
        attempts++
        events.onStatus("Connecting to the watch")
        restartTimeout(CONNECT_TIMEOUT)
        gatt = device?.connectGatt(
            context, false, callback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
    }

    private fun finish(message: String, success: Boolean) {
        if (device == null) return
        disconnect()
        events.onFinished(message, success)
    }

    private fun disconnect() {
        handler.removeCallbacks(timeout)
        closeGatt()
        waitingForBond = false
        resting = false
        install = null
        device = null
    }

    private fun closeGatt() {
        session = null
        outbox.clear()
        writing = false
        discovering = false
        output = null
        input = null
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    private fun restartTimeout(milliseconds: Long = ANSWER_TIMEOUT) {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, milliseconds)
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, state: Int) {
            if (connection !== gatt) return
            events.onLog("Connection state $state, status $status")
            if (state == BluetoothProfile.STATE_CONNECTED) {
                restartTimeout()
                if (!connection.requestMtu(MTU)) discover(connection)
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && resting) {
                disconnect()
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                val wasTalking = session != null
                closeGatt()
                if (!wasTalking && attempts < MAX_ATTEMPTS) {
                    handler.postDelayed({ if (device != null && gatt == null) connect() }, RETRY_DELAY)
                } else {
                    finish("The connection to the watch was lost. Files that arrived are kept, so you can sync again.", false)
                }
            }
        }

        override fun onMtuChanged(connection: BluetoothGatt, mtu: Int, status: Int) {
            if (connection !== gatt) return
            // A Bluetooth value can hold 512 bytes at most.
            if (status == BluetoothGatt.GATT_SUCCESS) packetSize = (mtu - 3).coerceIn(20, 512)
            events.onLog("Packet size $packetSize")
            session?.maxPacketSize = packetSize
            discover(connection)
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            if (connection !== gatt || input != null) return
            events.onLog("Services found, status $status")
            val service = connection.getService(garminUuid(SERVICE))
            for (id in FIRST_INPUT..LAST_INPUT) {
                val from = service?.getCharacteristic(garminUuid(id)) ?: continue
                val to = service.getCharacteristic(garminUuid(id + OUTPUT_OFFSET)) ?: continue
                input = from
                output = to
                break
            }
            val source = input
            val descriptor = source?.getDescriptor(NOTIFICATION_SETTING)
            if (source == null || descriptor == null) {
                events.onLog("Services: ${connection.services.joinToString { it.uuid.toString() }}")
                return finish("This watch does not offer the sync service this app knows.", false)
            }
            connection.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            connection.setCharacteristicNotification(source, true)
            listen(connection, descriptor)
        }

        override fun onDescriptorWrite(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (connection !== gatt || session != null) return
            if (status != BluetoothGatt.GATT_SUCCESS) return finish("The watch refused to talk (code $status). Pair it again.", false)
            restartTimeout()
            events.onStatus("Greeting the watch")
            session = GarminSession(hostInfo(), ::enqueue, SessionEvents()).also {
                it.maxPacketSize = packetSize
                it.start()
            }
        }

        override fun onCharacteristicChanged(connection: BluetoothGatt, source: BluetoothGattCharacteristic, value: ByteArray) {
            if (connection !== gatt || source.uuid != input?.uuid) return
            val session = session ?: return
            val before = session.bytesMoved
            session.onPacket(value)
            // Not on every packet: a watch that waits for an answer repeats its messages forever.
            // And not after the last one, when nothing more is expected.
            if (gatt != null && !resting && session.bytesMoved != before) restartTimeout()
        }

        override fun onCharacteristicWrite(connection: BluetoothGatt, target: BluetoothGattCharacteristic, status: Int) {
            if (connection !== gatt) return
            writing = false
            if (status == BluetoothGatt.GATT_SUCCESS) writeNext() else finish("Sending to the watch failed (code $status).", false)
        }
    }

    /** The packet size can be reported more than once per connection, so this must start only one search. */
    private fun discover(connection: BluetoothGatt) {
        if (discovering) return
        discovering = true
        if (!connection.discoverServices()) finish("Could not look up the watch's services.", false)
    }

    /** Tries again while Android is busy with another request. The timeout ends it if that never clears. */
    private fun listen(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor) {
        if (connection !== gatt) return
        when (val code = connection.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
            BluetoothStatusCodes.SUCCESS -> events.onLog("Listening to the watch")
            BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY ->
                handler.postDelayed({ listen(connection, descriptor) }, LISTEN_RETRY_DELAY)
            else -> finish("Could not listen to the watch (code $code).", false)
        }
    }

    private fun enqueue(packet: ByteArray) {
        outbox += packet
        writeNext()
    }

    /** Android accepts one write at a time. */
    private fun writeNext() {
        if (writing) return
        val connection = gatt ?: return
        val target = output ?: return
        val packet = outbox.firstOrNull() ?: return
        val noAnswer = target.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (noAnswer) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        when (val code = connection.writeCharacteristic(target, packet, type)) {
            BluetoothStatusCodes.SUCCESS -> {
                outbox.removeFirst()
                writing = true
            }
            BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY -> handler.postDelayed(::writeNext, BUSY_DELAY)
            else -> {
                events.onLog("Write refused, code $code")
                // Not directly: the session may be in the middle of handling a message.
                handler.post { finish("Sending to the watch failed (code $code).", false) }
            }
        }
    }

    private fun hostInfo(): HostInfo {
        val name = context.getSystemService(BluetoothManager::class.java)!!.adapter?.name
        return HostInfo(name ?: Build.MODEL, Build.MANUFACTURER, Build.DEVICE)
    }

    private inner class SessionEvents : GarminSession.Listener {
        override fun onReady(watchName: String) {
            restartTimeout()
            events.onStatus(if (install == null) "Looking for new data on $watchName" else "Copying the app to $watchName")
            begin()
        }

        override fun onLinkRefused(inUse: Boolean) {
            val message =
                if (inUse) "Another app is holding the watch. In Android's settings, take the \"Nearby devices\" permission away " +
                    "from Garmin Connect, turn Bluetooth off and on, and try again."
                else "The watch did not let this app in."
            handler.post { finish(message, false) }
        }

        override fun wants(file: WatchFile) = !store.has(file)

        override fun onProgress(done: Int, total: Int, file: WatchFile, percent: Int) =
            events.onStatus("File ${done + 1} of $total, $percent%")

        override fun onFile(file: WatchFile, content: ByteArray) {
            events.onLog("${file.type}, ${content.size} bytes")
            try {
                store.save(file, content)
            } catch (e: Vault.NoScreenLockException) {
                handler.post { finish("Set a screen lock on the phone first. The encryption depends on it.", false) }
            } catch (e: Exception) {
                events.onLog("Storing failed: ${e.javaClass.simpleName}")
                handler.post { finish("Could not store a file: ${e.message}", false) }
            }
        }

        override fun onSyncFinished(result: SyncResult) {
            val damaged = if (result.damaged > 0) ", ${result.damaged} unreadable" else ""
            rest("Synced: ${result.received} new, ${result.skipped} already here$damaged.")
        }

        override fun onInstallProgress(percent: Int) = events.onStatus("Copying the app to the watch, $percent%")

        override fun onInstalled(problem: String?) {
            if (problem == null) rest("The watch has the app. Look for MyHealthApp in its list of apps.")
            else handler.post { finish("$problem. Nothing was installed.", false) }
        }

        override fun onSyncFailed(reason: String) {
            handler.post { finish("$reason. Files that arrived are kept, so you can sync again.", false) }
        }

        override fun onAppRequest(request: Any?): Any? = events.onAppRequest(request)

        override fun onLog(line: String) = events.onLog(line)
    }

    private companion object {
        const val SERVICE = 0x2800
        const val FIRST_INPUT = 0x2810
        const val LAST_INPUT = 0x2814
        const val OUTPUT_OFFSET = 0x10
        val NOTIFICATION_SETTING: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val MTU = 515
        const val FORERUNNER_255 = 3992
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY = 1_000L
        const val BUSY_DELAY = 10L
        const val LISTEN_RETRY_DELAY = 100L
        const val FAREWELL_DELAY = 500L
        const val ANSWER_TIMEOUT = 30_000L
        const val CONNECT_TIMEOUT = 45_000L
        const val PAIRING_TIMEOUT = 90_000L

        fun garminUuid(id: Int): UUID = UUID.fromString("6a4e%04x-667b-11e3-949a-0800200c9a66".format(id))
    }
}
