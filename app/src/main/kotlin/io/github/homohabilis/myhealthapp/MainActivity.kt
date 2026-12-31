/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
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
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.homohabilis.myhealthapp.garmin.Activity as Sport
import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.Night
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.regex.Pattern
import kotlin.math.roundToInt

class MainActivity : Activity(), WatchSync.Events {
    private lateinit var vault: Vault
    private lateinit var store: HealthStore
    private lateinit var journal: Journal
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
        journal = Journal(File(filesDir, "journal"), vault)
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
        status = text("Stop Garmin Connect from using Bluetooth, then connect your watch.")
        syncButton = Button(this).apply {
            setText(if (savedAddress() == null) "Connect watch" else "Sync now")
            setOnClickListener { onSyncPressed() }
        }
        val logging = LinearLayout(this).apply {
            for ((name, action) in listOf("Water" to ::logWater, "Drink" to ::logDrink, "Pressure" to ::logBloodPressure)) {
                val button = Button(this@MainActivity).apply {
                    text = name
                    setOnClickListener { action() }
                }
                addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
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
            for (view in listOf(status, syncButton, text("Log now", 20f, bold = true), logging, results, otherWatch, shareLog)) addView(view)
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

    // Logging by hand

    private fun logWater() {
        val sizes = listOf(150, 250, 330, 500, 750)
        AlertDialog.Builder(this).setTitle("Water")
            .setItems(sizes.map { "$it ml" }.toTypedArray()) { _, index -> log(Entry.Water(sizes[index])) }
            .show()
    }

    private fun logDrink() {
        AlertDialog.Builder(this).setTitle("Alcoholic drink")
            .setItems(DRINKS.map { (drink, size) -> "${drink.name}, $size (${drink.grams.roundToInt()} g alcohol)" }.toTypedArray()) { _, index ->
                log(DRINKS[index].first)
            }
            .show()
    }

    private fun logBloodPressure() {
        val fields = listOf("Upper (systolic)", "Lower (diastolic)", "Pulse (optional)").map { label ->
            EditText(this).apply {
                hint = label
                inputType = InputType.TYPE_CLASS_NUMBER
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = (24 * resources.displayMetrics.density).toInt()
            setPadding(side, 0, side, 0)
            fields.forEach(::addView)
        }
        val dialog = AlertDialog.Builder(this).setTitle("Blood pressure").setView(form)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).show()
        // Set here, so that a mistake keeps the dialog open.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val (upper, lower, pulse) = fields.map { it.text.toString() }
            val value = Entry.bloodPressure(upper.toIntOrNull(), lower.toIntOrNull(), pulse.toIntOrNull())
            if (value == null) {
                fields[0].error = "Please check these numbers"
            } else {
                log(value)
                dialog.dismiss()
            }
        }
    }

    private fun log(value: Entry.Value) = changeJournal { journal.add(value) }

    private fun changeJournal(change: () -> Unit) {
        reader.execute {
            runCatching(change).onFailure {
                onLog("Changing an entry failed: ${it.javaClass.simpleName}")
                onStatus(if (it is Vault.NoScreenLockException) "Set a screen lock on the phone first. The encryption depends on it." else "Could not save the entry.")
            }
        }
        showStoredData()
    }

    private fun edit(entry: Entry) {
        val zone = ZoneId.systemDefault()
        AlertDialog.Builder(this).setTitle(describe(entry))
            .setPositiveButton("Change time") { _, _ ->
                val clock = entry.time.atZone(zone).toLocalTime()
                TimePickerDialog(this, { _, hour, minute ->
                    changeJournal { journal.save(entry.at(LocalTime.of(hour, minute), Instant.now(), zone)) }
                }, clock.hour, clock.minute, DateFormat.is24HourFormat(this)).show()
            }
            .setNegativeButton("Delete") { _, _ -> changeJournal { journal.delete(entry) } }
            .setNeutralButton("Close", null)
            .show()
    }

    // Showing data

    private fun showStoredData() {
        if (reader.isShutdown) return
        reader.execute {
            val loaded = runCatching { store.load() to journal.load() }
            runOnUiThread {
                loaded.onSuccess { (data, entries) -> show(data, entries) }.onFailure {
                    onLog("Reading stored data failed: ${it.javaClass.simpleName}")
                    status.text = "Could not read the stored data."
                }
            }
        }
    }

    private fun show(data: HealthData, entries: List<Entry>) {
        results.removeAllViews()
        if (!visible) return // the answer can arrive after the app left the screen
        val zone = ZoneId.systemDefault()
        if (entries.isNotEmpty()) results.addView(text("Logged", 20f, bold = true))
        for (entry in entries.take(SHOWN)) {
            results.addView(text("${entry.time.atZone(zone).format(DATE_TIME)}: ${describe(entry)}").apply {
                minHeight = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                setOnClickListener { edit(entry) }
            })
        }
        if (entries.isNotEmpty()) results.addView(text("Tap an entry to change its time or delete it.", 14f))
        val drinks = entries.filter { it.value is Entry.Alcohol }.groupBy { it.night(zone) }
        section("Nights", data.nights.take(SHOWN).map { describe(it, drinks[it.date].orEmpty()) })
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

    private fun describe(entry: Entry) = when (val value = entry.value) {
        is Entry.Water -> "${value.milliliters} ml water"
        is Entry.Alcohol -> "${value.name}, ${value.grams.roundToInt()} g alcohol"
        is Entry.BloodPressure -> "${value.systolic}/${value.diastolic}" + value.pulse?.let { ", pulse $it" }.orEmpty()
    }

    private fun describe(night: Night, drinks: List<Entry>): Pair<String, String> = night.date.format(DATE) to listOfNotNull(
        "Asleep ${night.asleep.pretty()}",
        night.score?.let { "score $it" },
        night.averageHeartRate?.let { "heart rate $it (lowest ${night.lowestHeartRate})" },
        night.hrv?.let { "HRV $it ms" },
        night.deep?.let { "deep ${it.pretty()}" },
        night.rem?.let { "REM ${it.pretty()}" },
        // Nothing is said about nights without logged drinks: they may only have been forgotten.
        drinks.takeIf { it.isNotEmpty() }?.let { list ->
            val grams = list.sumOf { (it.value as Entry.Alcohol).grams }.roundToInt()
            "$grams g alcohol before, last at ${list.maxOf { it.time }.atZone(ZoneId.systemDefault()).format(TIME)}"
        },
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

    /** The plain text colour is hard to read in the dark theme. */
    private val textColor by lazy {
        val colors = theme.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
        colors.getColorStateList(0).also { colors.recycle() }
    }

    private fun text(content: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        text = content
        textSize = size
        setTextColor(textColor)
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
        val TIME: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        val DRINKS = listOf(
            Entry.drink("Small beer", 250, 5.0) to "250 ml at 5%",
            Entry.drink("Large beer", 500, 5.0) to "500 ml at 5%",
            Entry.drink("Wine", 150, 12.5) to "150 ml at 12.5%",
            Entry.drink("Sparkling wine", 120, 12.0) to "120 ml at 12%",
            Entry.drink("Shot", 40, 40.0) to "40 ml at 40%",
            Entry.drink("Cocktail or long drink", 50, 40.0) to "50 ml of spirit at 40%",
        )
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        val SPORTS = mapOf(
            0 to "Workout", 1 to "Running", 2 to "Cycling", 4 to "Fitness equipment", 5 to "Swimming",
            10 to "Training", 11 to "Walking", 13 to "Skiing", 15 to "Rowing", 17 to "Hiking",
        )
    }
}
