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
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.security.keystore.UserNotAuthenticatedException
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import io.github.homohabilis.myhealthapp.garmin.HealthData
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects the screens, which are a web page inside the app (assets/ui), to the watch and the encrypted storage.
 * The page is never loaded from anywhere else, and the app has no internet permission.
 */
class MainActivity : Activity(), WatchSync.Events {
    private lateinit var vault: Vault
    private lateinit var store: HealthStore
    private lateinit var journal: Journal
    private lateinit var desk: WatchDesk
    private lateinit var sync: WatchSync
    private lateinit var page: WebView
    private val reader = Executors.newSingleThreadExecutor()
    private val importer = Executors.newSingleThreadExecutor()

    /** What the page shows, kept only while the app is on the screen. */
    @Volatile
    private var shown: HealthData? = null
    private val log = ArrayDeque<String>()
    @Volatile
    private var visible = false
    private var pageReady = false
    private var unlocking = false
    private var unlockDeclined = false
    private var status = "" to false

    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = Vault(applicationContext)
        store = HealthStore(SealedFolder(File(filesDir, "watch"), vault, ::onLog), SealedFolder(File(filesDir, "history"), vault, ::onLog))
        journal = Journal(SealedFolder(File(filesDir, "journal"), vault, ::onLog))
        desk = WatchDesk(journalForWatch, ::onLog)
        sync = WatchSync(applicationContext, store, this)
        setRecentsScreenshotEnabled(false) // keeps health data out of the recent apps screen
        setContentView(buildScreen())
        onLog("MyHealthApp ${packageManager.getPackageInfo(packageName, 0).versionName}, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}")
    }

    override fun onStart() {
        super.onStart()
        visible = true
        sync.keepLink(true)
        showStoredData()
    }

    override fun onStop() {
        super.onStop()
        visible = false
        sync.keepLink(false)
        desk.tips = null
        if (!unlocking) unlockDeclined = false // asks again the next time the app opens
        run("App.clear()")
        shown = null
        vault.forgetKeys()
    }

    override fun onDestroy() {
        super.onDestroy()
        sync.close()
        reader.shutdown()
        importer.shutdownNow()
        page.destroy()
    }

    @Deprecated("The replacement needs an extra library")
    override fun onBackPressed() {
        if (!pageReady) return finish()
        page.evaluateJavascript("App.back()") { used -> if (used != "true") finish() }
    }

    @SuppressLint("SetJavaScriptEnabled") // The page is part of the app.
    private fun buildScreen(): View {
        WebView.setWebContentsDebuggingEnabled(false)
        page = WebView(this).apply {
            setBackgroundColor(getColor(R.color.plane))
            overScrollMode = View.OVER_SCROLL_NEVER
            this.settings.javaScriptEnabled = true
            this.settings.allowContentAccess = false
            this.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            this.settings.textZoom = (100 * resources.configuration.fontScale).toInt().coerceAtMost(130)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            addJavascriptInterface(Phone(), "Phone")
            loadUrl("file:///android_asset/ui/index.html")
        }
        val dark = resources.configuration.isNightModeActive
        window.insetsController?.setSystemBarsAppearance(if (dark) 0 else LIGHT_BARS, LIGHT_BARS)
        return FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.plane))
            addView(page)
            setOnApplyWindowInsetsListener { view, insets ->
                val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                val bars = insets.getInsets(types)
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        }
    }

    /** What the page can ask for. Calls arrive on a background thread. */
    private inner class Phone {
        @JavascriptInterface
        fun ready() = runOnUiThread {
            pageReady = true
            setStatus(status.first.ifEmpty { if (savedAddress() == null) "No watch connected yet" else "" }, status.second)
            showStoredData()
        }

        @JavascriptInterface
        fun retry() = runOnUiThread {
            unlockDeclined = false
            showStoredData()
        }

        @JavascriptInterface
        fun sync() = runOnUiThread { if (!status.second) onSyncPressed() }

        @JavascriptInterface
        fun installWatchApp() = runOnUiThread { if (!status.second) onInstallPressed() }

        @JavascriptInterface
        fun chooseWatch() = runOnUiThread { if (!status.second) withBluetooth(this@MainActivity::chooseWatch) }

        /** Answers at once, on the page's own thread. */
        @JavascriptInterface
        fun details(date: String): String = shown?.let { HealthJson.details(it, LocalDate.parse(date)).toString() } ?: "{}"

        @JavascriptInterface
        fun chooseExport() = runOnUiThread { if (!status.second) this@MainActivity.chooseExport() }

        @JavascriptInterface
        fun requestExport() = runOnUiThread { open(Intent(Intent.ACTION_VIEW, Uri.parse(GARMIN_ACCOUNT))) }

        @JavascriptInterface
        fun shareLog() = runOnUiThread { this@MainActivity.shareLog() }

        @JavascriptInterface
        fun addEntry(json: String) = changeJournal { journal.add(HealthJson.readEntry(JSONObject(json))) }

        @JavascriptInterface
        fun changeTime(id: String, clock: String) = changeJournal {
            val entry = journal.load().first { it.id == id }
            journal.save(entry.at(LocalTime.parse(clock), Instant.now(), ZoneId.systemDefault()))
        }

        /** The insights that the watch app shows, as the page found them. */
        @JavascriptInterface
        fun setWatchTips(json: String) {
            if (visible) desk.tips = WatchDesk.plain(JSONArray(json)) as List<*>
        }

        @JavascriptInterface
        fun deleteEntry(id: String) = changeJournal { journal.delete(id) }
    }

    private fun run(script: String) {
        if (pageReady) page.evaluateJavascript(script, null)
    }

    private fun setStatus(text: String, busy: Boolean = false) {
        status = text to busy
        run("App.setStatus(${JSONObject.quote(text)}, $busy)")
    }

    // Connecting

    private var afterPermission: (() -> Unit)? = null

    private fun onSyncPressed() = withBluetooth {
        val address = savedAddress()
        if (address == null) chooseWatch() else startSync(bluetooth().getRemoteDevice(address))
    }

    private fun onInstallPressed() = withBluetooth {
        val address = savedAddress()
        if (address == null) setStatus("Connect your watch first, with the sync button.")
        else startSync(bluetooth().getRemoteDevice(address), assets.open(WATCH_APP).use { it.readBytes() })
    }

    private fun withBluetooth(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            afterPermission = action
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_PERMISSION)
        } else if (!bluetooth().isEnabled) {
            setStatus("Turn on Bluetooth and try again.")
        } else {
            action()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val action = afterPermission
        afterPermission = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) action?.let(::withBluetooth)
        else setStatus("The app needs the \"Nearby devices\" permission to reach the watch.")
    }

    /** Uses a watch that is already paired with the phone, or lets Android search for one. */
    @SuppressLint("MissingPermission")
    private fun chooseWatch() {
        val paired = bluetooth().bondedDevices.filter { WATCH_NAME.matcher(it.name.orEmpty()).matches() }
        val saved = savedAddress()
        if (saved == null) paired.firstOrNull()?.let { return startSync(it) }

        setStatus("Searching. On the watch, open the menu, then Phone, then Pair Phone.")
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothLeDeviceFilter.Builder().setNamePattern(WATCH_NAME).build())
            .build()
        getSystemService(CompanionDeviceManager::class.java)!!.associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(chooser: IntentSender) =
                startIntentSenderForResult(chooser, REQUEST_WATCH, null, 0, 0, 0)

            override fun onFailure(error: CharSequence?) {
                setStatus("No watch chosen.")
                onLog("Search ended: $error")
            }
        })
    }

    @Deprecated("The replacement needs an extra library")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_EXPORT && resultCode == RESULT_OK && data != null) {
            val several = data.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
            importExport(several ?: listOfNotNull(data.data))
        }
        if (requestCode != REQUEST_WATCH) return
        val chosen = data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
        val device = chosen?.associatedDevice?.bleDevice?.device
            ?: chosen?.deviceMacAddress?.let { bluetooth().getRemoteDevice(it.toString().uppercase()) }
        if (resultCode == RESULT_OK && device != null) startSync(device) else setStatus("No watch chosen.")
    }

    private fun startSync(device: BluetoothDevice, app: ByteArray? = null) {
        settings.edit().putString(WATCH_ADDRESS, device.address).apply()
        setStatus("Connecting to the watch", busy = true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sync.start(device, app)
    }

    private fun savedAddress() = settings.getString(WATCH_ADDRESS, null)
    private fun bluetooth() = getSystemService(BluetoothManager::class.java)!!.adapter

    // Importing

    private fun chooseExport() = open(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
        REQUEST_EXPORT,
    )

    private fun open(intent: Intent, request: Int = -1) = try {
        startActivityForResult(intent, request)
    } catch (e: ActivityNotFoundException) {
        setStatus("No app on this phone can open that.")
    }

    private fun importExport(files: List<Uri>) {
        if (status.second || files.isEmpty()) return
        setStatus("Opening the Garmin file", busy = true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        importer.execute {
            val message = try {
                readExport(files)
            } catch (e: Throwable) { // also running out of memory, which must not close the app
                onLog("Import failed: ${e.javaClass.simpleName} ${e.stackTrace.firstOrNull { line -> packageName in line.className }}")
                when (e) {
                    is UserNotAuthenticatedException -> "Unlock the app and choose the file again."
                    is Vault.NoScreenLockException -> "Set a screen lock on the phone first. The encryption depends on it."
                    is OutOfMemoryError -> "This file is too large for the phone's memory. Nothing was changed."
                    is IOException -> "Could not read the file to its end. Nothing was changed."
                    else -> "The import failed. Nothing was changed."
                }
            }
            runOnUiThread {
                setStatus(message)
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                showStoredData()
            }
        }
    }

    private fun readExport(files: List<Uri>): String {
        store.loadHistory() // finds out now, not after minutes of work, whether the app has to be unlocked
        val export = GarminExport(ZoneId.systemDefault()) { count -> onStatus("Reading Garmin history, %,d files so far. Keep the app open.".format(count)) }
        for (file in files) (contentResolver.openInputStream(file) ?: throw IOException("No content")).use { export.add(it.buffered()) }
        onStatus("Putting your history together")
        val data = export.result()
        onLog("Import: ${export.used} files used, ${export.damaged} damaged${if (export.cutOff) ", cut off" else ""}, ${data.days.size} days, ${data.curves.size} curves, ${data.nights.size} nights, ${data.activities.size} activities")
        for ((problem, count) in export.problems.entries.sortedByDescending { it.value }.take(MAX_PROBLEMS)) onLog("Import: $problem, $count times")
        export.damagedFiles.forEach { onLog("Could not read $it") }
        val detailed = data.curves.mapTo(HashSet()) { it.date }
        val bare = data.days.filter { (it.steps ?: 0) > 0 && it.date !in detailed }.map { it.date }
        if (detailed.isNotEmpty()) onLog("Import: details from ${detailed.min()} to ${detailed.max()}, days with steps but without details: ${bare.groupingBy { it.year }.eachCount().toSortedMap()}, the newest ${bare.maxOrNull()}")
        if (export.training.isNotEmpty()) onLog("Import: training values: ${export.training.entries.joinToString { "${it.key} x${it.value}" }}")
        export.fieldNames.forEach { (kind, fields) -> onLog("Fields in $kind: $fields") }
        if (export.oddities.isNotEmpty()) onLog("Import: unusual but read: ${export.oddities.entries.joinToString { "${it.key} x${it.value}" }}")
        if (export.unused.isNotEmpty()) onLog("Import: not used: ${export.unused.entries.take(MAX_KINDS).joinToString { "${it.key} x${it.value}" }}")
        val first = (data.days.map { it.date } + data.nights.map { it.date }).minOrNull()
        if (first == null && data.activities.isEmpty()) return "No health data in this file. Choose the ZIP file that Garmin sent you."
        store.saveHistory(data)
        val result = "Imported %,d days, %,d nights and %,d activities.".format(data.days.size, data.nights.size, data.activities.size)
        return if (export.cutOff) "$result The file ends too early, so download it again to get the rest." else result
    }

    // Events from the sync thread

    override fun onStatus(text: String) = runOnUiThread { setStatus(text, busy = true) }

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
            setStatus(message)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            showStoredData()
        }
    }

    private val journalForWatch = object : WatchDesk.Store {
        override fun save(entry: Entry) = journal.save(entry)
        override fun holds(id: String) = journal.holds(id)
        override fun delete(id: String) = journal.delete(id)
        override fun load() = try {
            journal.load()
        } catch (e: UserNotAuthenticatedException) {
            null
        }
    }

    /** Runs where the journal is also read and changed, so that the two never get in each other's way. */
    override fun onAppRequest(request: Any?): Any? = try {
        reader.submit(Callable {
            desk.answer(request, Instant.now(), ZoneId.systemDefault()).also { if (desk.changes > 0) runOnUiThread(::showStoredData) }
        }).get(WATCH_PATIENCE, TimeUnit.SECONDS)
    } catch (e: Exception) { // also when the app is just closing: the watch keeps its entries and asks again
        onLog("Answering the watch app failed: ${(e.cause ?: e).javaClass.simpleName}")
        null
    }

    private fun shareLog() {
        val text = synchronized(log) { log.joinToString("\n") }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    // Data

    private fun changeJournal(change: () -> Unit) = runOnUiThread {
        if (reader.isShutdown) return@runOnUiThread
        reader.execute {
            runCatching(change).onFailure {
                onLog("Changing an entry failed: ${it.javaClass.simpleName}")
                val message = when (it) {
                    is Vault.NoScreenLockException -> "Set a screen lock on the phone first. The encryption depends on it."
                    is UserNotAuthenticatedException -> "Unlock the app and try again."
                    else -> "Could not save the entry."
                }
                runOnUiThread { setStatus(message, status.second) }
            }
        }
        showStoredData()
    }

    private fun showStoredData() {
        if (reader.isShutdown || !pageReady || !visible) return
        reader.execute {
            val loaded = runCatching {
                val data = store.load()
                shown = if (visible) data else null
                HealthJson.write(data, journal.load()).put("waiting", journal.waiting).toString()
            }
            runOnUiThread {
                // The answer can arrive after the app left the screen.
                if (visible) loaded.onSuccess { run("App.setData($it)") }.onFailure {
                    if (it is UserNotAuthenticatedException) return@onFailure askToUnlock()
                    onLog("Reading stored data failed: ${it.javaClass.simpleName} ${it.stackTrace.firstOrNull { line -> packageName in line.className }}")
                    run("App.setProblem('error')")
                }
            }
        }
    }

    /** Asks once by itself. After that, the page offers a button. */
    private fun askToUnlock() {
        run("App.setProblem('locked')")
        if (unlocking || unlockDeclined) return
        unlocking = true
        BiometricPrompt.Builder(this)
            .setTitle("Unlock MyHealthApp")
            .setSubtitle("Your health data is encrypted")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocking = false
                    showStoredData()
                }

                override fun onAuthenticationError(code: Int, message: CharSequence?) {
                    onLog("Unlocking ended with code $code")
                    unlocking = false
                    unlockDeclined = true
                }
            })
    }

    private companion object {
        const val REQUEST_PERMISSION = 1
        const val REQUEST_WATCH = 2
        const val REQUEST_EXPORT = 3
        const val GARMIN_ACCOUNT = "https://www.garmin.com/account/datamanagement/"
        const val WATCH_ADDRESS = "watch-address"
        const val WATCH_APP = "watch/MyHealthApp.prg"
        const val WATCH_PATIENCE = 20L
        const val MAX_PROBLEMS = 8
        const val MAX_KINDS = 80
        const val MAX_LOG_LINES = 1000
        const val LIGHT_BARS =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val WATCH_NAME: Pattern = Pattern.compile("(?i).*forerunner.*")
    }
}
