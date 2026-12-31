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
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.regex.Pattern
import org.json.JSONObject

/**
 * Connects the screens, which are a web page inside the app (assets/ui), to the watch and the encrypted storage.
 * The page is never loaded from anywhere else, and the app has no internet permission.
 */
class MainActivity : Activity(), WatchSync.Events {
    private lateinit var vault: Vault
    private lateinit var store: HealthStore
    private lateinit var journal: Journal
    private lateinit var sync: WatchSync
    private lateinit var page: WebView
    private val reader = Executors.newSingleThreadExecutor()
    private val log = ArrayDeque<String>()
    private var visible = false
    private var pageReady = false
    private var unlocking = false
    private var unlockDeclined = false
    private var status = "" to false

    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = Vault(applicationContext)
        store = HealthStore(SealedFolder(File(filesDir, "watch"), vault, ::onLog))
        journal = Journal(SealedFolder(File(filesDir, "journal"), vault, ::onLog))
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
        if (!unlocking) unlockDeclined = false // asks again the next time the app opens
        run("App.clear()")
        vault.forgetKeys()
    }

    override fun onDestroy() {
        super.onDestroy()
        sync.close()
        reader.shutdown()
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
        fun chooseWatch() = runOnUiThread { if (!status.second) withBluetooth(this@MainActivity::chooseWatch) }

        @JavascriptInterface
        fun shareLog() = runOnUiThread { this@MainActivity.shareLog() }

        @JavascriptInterface
        fun addEntry(json: String) = changeJournal { journal.add(HealthJson.readEntry(JSONObject(json))) }

        @JavascriptInterface
        fun changeTime(id: String, clock: String) = changeJournal {
            val entry = journal.load().first { it.id == id }
            journal.save(entry.at(LocalTime.parse(clock), Instant.now(), ZoneId.systemDefault()))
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
        if (requestCode != REQUEST_WATCH) return
        val chosen = data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
        val device = chosen?.associatedDevice?.bleDevice?.device
            ?: chosen?.deviceMacAddress?.let { bluetooth().getRemoteDevice(it.toString().uppercase()) }
        if (resultCode == RESULT_OK && device != null) startSync(device) else setStatus("No watch chosen.")
    }

    private fun startSync(device: BluetoothDevice) {
        settings.edit().putString(WATCH_ADDRESS, device.address).apply()
        setStatus("Connecting to the watch", busy = true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sync.start(device)
    }

    private fun savedAddress() = settings.getString(WATCH_ADDRESS, null)
    private fun bluetooth() = getSystemService(BluetoothManager::class.java)!!.adapter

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
            val loaded = runCatching { HealthJson.write(store.load(), journal.load()).put("waiting", journal.waiting).toString() }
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
        const val WATCH_ADDRESS = "watch-address"
        const val MAX_LOG_LINES = 1000
        const val LIGHT_BARS =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val WATCH_NAME: Pattern = Pattern.compile("(?i).*forerunner.*")
    }
}
