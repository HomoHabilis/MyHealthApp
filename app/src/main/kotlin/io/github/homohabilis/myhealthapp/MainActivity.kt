/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.homohabilis.myhealthapp.garmin.Activity as Sport
import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.Night
import java.io.File
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.regex.Pattern

class MainActivity : Activity(), WatchSync.Events {
    private lateinit var vault: Vault
    private lateinit var store: HealthStore
    private lateinit var sync: WatchSync
    private val reader = Executors.newSingleThreadExecutor()
    private val log = ArrayDeque<String>()
    private var visible = false

    private lateinit var status: TextView
    private lateinit var syncButton: Button
    private lateinit var results: LinearLayout

    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = Vault(applicationContext)
        store = HealthStore(File(filesDir, "watch"), vault)
        sync = WatchSync(applicationContext, store, this)
        setRecentsScreenshotEnabled(false) // keeps health data out of the recent apps screen
        setContentView(buildScreen())
        onLog("MyHealthApp ${packageManager.getPackageInfo(packageName, 0).versionName}, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}")
    }

    override fun onStart() {
        super.onStart()
        visible = true
        showStoredData()
    }

    override fun onStop() {
        super.onStop()
        visible = false
        results.removeAllViews()
        vault.forgetKeys()
    }

    override fun onDestroy() {
        super.onDestroy()
        sync.close()
        reader.shutdown()
    }

    private fun buildScreen(): View {
        val padding = (20 * resources.displayMetrics.density).toInt()
        status = text("Disable Garmin Connect, then connect your watch.")
        syncButton = Button(this).apply {
            setText(if (savedAddress() == null) "Connect watch" else "Sync now")
            setOnClickListener { onSyncPressed() }
        }
        val otherWatch = Button(this).apply {
            text = "Choose another watch"
            setOnClickListener { withBluetooth(::chooseWatch) }
        }
        val shareLog = Button(this).apply {
            text = "Share technical log"
            setOnClickListener { shareLog() }
        }
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            for (view in listOf(text("MyHealthApp", 26f, bold = true), status, syncButton, results, otherWatch, shareLog)) addView(view)
        }
        return ScrollView(this).apply {
            addView(column)
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom)
                insets
            }
        }
    }

    // Connecting

    private var afterPermission: (() -> Unit)? = null

    private fun onSyncPressed() = withBluetooth {
        val address = savedAddress()
        if (address == null) chooseWatch() else startSync(bluetooth().getRemoteDevice(address))
    }

    private fun withBluetooth(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            afterPermission = action
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_PERMISSION)
        } else if (!bluetooth().isEnabled) {
            status.text = "Turn on Bluetooth and try again."
        } else {
            action()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val action = afterPermission
        afterPermission = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) action?.let(::withBluetooth)
        else status.text = "The app needs the \"Nearby devices\" permission to reach the watch."
    }

    /** Uses a watch that is already paired with the phone, or lets Android search for one. */
    @SuppressLint("MissingPermission")
    private fun chooseWatch() {
        val paired = bluetooth().bondedDevices.filter { WATCH_NAME.matcher(it.name.orEmpty()).matches() }
        val saved = savedAddress()
        if (saved == null) paired.firstOrNull()?.let { return startSync(it) }

        status.text = "Searching. On the watch, open the menu, then Phone, then Pair Phone."
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothLeDeviceFilter.Builder().setNamePattern(WATCH_NAME).build())
            .build()
        getSystemService(CompanionDeviceManager::class.java)!!.associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(chooser: IntentSender) =
                startIntentSenderForResult(chooser, REQUEST_WATCH, null, 0, 0, 0)

            override fun onFailure(error: CharSequence?) {
                status.text = "No watch chosen."
                onLog("Search ended: $error")
            }
        })
    }

    @Deprecated("The replacement needs an extra library")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_WATCH) return
        val chosen = data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
        val device = chosen?.associatedDevice?.bleDevice?.device
            ?: chosen?.deviceMacAddress?.let { bluetooth().getRemoteDevice(it.toString().uppercase()) }
        if (resultCode == RESULT_OK && device != null) startSync(device) else status.text = "No watch chosen."
    }

    private fun startSync(device: BluetoothDevice) {
        settings.edit().putString(WATCH_ADDRESS, device.address).apply()
        syncButton.isEnabled = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sync.start(device)
    }

    private fun savedAddress() = settings.getString(WATCH_ADDRESS, null)
    private fun bluetooth() = getSystemService(BluetoothManager::class.java)!!.adapter

    // Events from the sync thread

    override fun onStatus(text: String) = runOnUiThread { status.text = text }

    override fun onLog(line: String) {
        val time = LocalTime.now().truncatedTo(ChronoUnit.SECONDS)
        synchronized(log) {
            log += "$time $line"
            if (log.size > MAX_LOG_LINES) log.removeFirst()
        }
    }

    override fun onFinished(message: String, success: Boolean) {
        onLog(message)
        runOnUiThread {
            status.text = message
            syncButton.isEnabled = true
            syncButton.text = "Sync now"
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            showStoredData()
        }
    }

    private fun shareLog() {
        val text = synchronized(log) { log.joinToString("\n") }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    // Showing data

    private fun showStoredData() {
        if (reader.isShutdown) return
        reader.execute {
            val loaded = runCatching { store.load() }
            runOnUiThread {
                loaded.onSuccess(::show).onFailure {
                    onLog("Reading stored data failed: ${it.javaClass.simpleName}")
                    status.text = "Could not read the stored data."
                }
            }
        }
    }

    private fun show(data: HealthData) {
        results.removeAllViews()
        if (!visible) return // the answer can arrive after the app left the screen
        section("Nights", data.nights.take(SHOWN).map(::describe))
        section("Days", data.days.take(SHOWN).map(::describe))
        section("Activities", data.activities.take(SHOWN).map(::describe))
    }

    private fun section(title: String, entries: List<Pair<String, String>>) {
        if (entries.isEmpty()) return
        results.addView(text(title, 20f, bold = true))
        for ((heading, details) in entries) {
            results.addView(text(heading, bold = true))
            results.addView(text(details))
        }
    }

    private fun describe(night: Night): Pair<String, String> = night.date.format(DATE) to listOfNotNull(
        "Asleep ${night.asleep.pretty()}",
        night.score?.let { "score $it" },
        night.averageHeartRate?.let { "heart rate $it (lowest ${night.lowestHeartRate})" },
        night.hrv?.let { "HRV $it ms" },
        night.deep?.let { "deep ${it.pretty()}" },
        night.rem?.let { "REM ${it.pretty()}" },
    ).joinToString(", ")

    private fun describe(day: Day): Pair<String, String> = day.date.format(DATE) to listOfNotNull(
        day.steps?.let { "%,d steps".format(it) },
        day.restingHeartRate?.let { "resting heart rate $it" },
        day.averageStress?.let { "stress $it" },
        day.bodyBatteryHigh?.let { "Body Battery ${day.bodyBatteryLow} to $it" },
    ).joinToString(", ")

    private fun describe(sport: Sport): Pair<String, String> =
        sport.start.atZone(ZoneId.systemDefault()).format(DATE_TIME) to listOfNotNull(
            SPORTS[sport.sport] ?: "Sport ${sport.sport ?: "unknown"}",
            sport.duration?.pretty(),
            sport.distanceMeters?.takeIf { it > 0 }?.let { "%.1f km".format(it / 1000) },
            sport.averageHeartRate?.let { "heart rate $it" },
        ).joinToString(", ")

    private fun Duration.pretty() = if (toHours() > 0) "${toHours()} h ${toMinutesPart()} min" else "${toMinutes()} min"

    private fun text(content: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        text = content
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (if (bold) 12 else 4) * resources.displayMetrics.density.toInt(), 0, 0)
    }

    private companion object {
        const val REQUEST_PERMISSION = 1
        const val REQUEST_WATCH = 2
        const val WATCH_ADDRESS = "watch-address"
        const val MAX_LOG_LINES = 1000
        const val SHOWN = 14
        val WATCH_NAME: Pattern = Pattern.compile("(?i).*forerunner.*")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        val SPORTS = mapOf(
            0 to "Workout", 1 to "Running", 2 to "Cycling", 4 to "Fitness equipment", 5 to "Swimming",
            10 to "Training", 11 to "Walking", 13 to "Skiing", 15 to "Rowing", 17 to "Hiking",
        )
    }
}
