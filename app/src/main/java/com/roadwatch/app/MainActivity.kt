package com.roadwatch.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: RoiOverlayView
    private lateinit var statusText: TextView
    private lateinit var statsText: TextView
    private lateinit var logText: TextView
    private lateinit var btnStart: MaterialButton
    private lateinit var btnRoi: MaterialButton
    private lateinit var blackout: View

    private lateinit var settings: AppSettings
    private lateinit var log: EventLog
    private lateinit var sms: SmsAlerter
    private lateinit var snapshots: SnapshotStore

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var detector: VehicleDetector? = null
    private var analyzer: FrameAnalyzer? = null
    private var camera: Camera? = null

    private var monitoring = false
    private var batteryPct = -1
    private var batteryTempC = 0f
    private var thermalStatus = PowerManager.THERMAL_STATUS_NONE
    private var lowBatteryNotified = false
    private var lastThermalSmsAt = 0L

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (REQUIRED_PERMISSIONS.all { res[it] == true || granted(it) }) onPermissionsGranted()
        else showError("Camera and SMS permissions are required.\n\nRoadWatch needs the camera to watch the road and SMS to send alerts. Grant both in app settings.")
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = AppSettings.load(this)
        requestedOrientation = if (settings.landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.preview)
        overlay = findViewById(R.id.overlay)
        statusText = findViewById(R.id.status)
        statsText = findViewById(R.id.stats)
        logText = findViewById(R.id.log)
        btnStart = findViewById(R.id.btnStart)
        btnRoi = findViewById(R.id.btnRoi)
        blackout = findViewById(R.id.blackout)

        // FILL_CENTER + a shared ViewPort means the analysis crop == exactly what's on screen,
        // so the ROI drawn on the overlay maps 1:1 onto the analyzed frame.
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE

        log = EventLog(this)
        log.listener = { lines -> logText.text = lines.take(12).joinToString("\n") }
        sms = SmsAlerter(applicationContext, log)
        snapshots = SnapshotStore(this)
        installCrashLogger()

        overlay.roi = settings.roi
        overlay.onRoiChanged = { r ->
            settings = settings.copy(roi = r).also { it.save(this) }
            analyzer?.settings = settings
        }

        btnStart.setOnClickListener { setMonitoring(!monitoring) }
        btnRoi.setOnClickListener {
            overlay.editing = !overlay.editing
            btnRoi.text = if (overlay.editing) "Done" else "Edit zone"
        }
        findViewById<MaterialButton>(R.id.btnTest).setOnClickListener {
            log.add("Sending test SMS…")
            sms.send(settings.recipients(), "RoadWatch test message – alerts are working.")
        }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnBlackout).setOnClickListener { setBlackout(true) }
        blackout.setOnClickListener { setBlackout(false) }
        findViewById<MaterialButton>(R.id.btnOpenAppSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        logText.text = log.recent().take(12).joinToString("\n")
        if (REQUIRED_PERMISSIONS.all(::granted)) onPermissionsGranted()
        else permissionLauncher.launch(REQUIRED_PERMISSIONS)
    }

    override fun onResume() {
        super.onResume()
        val fresh = AppSettings.load(this)
        if (fresh.landscape != settings.landscape) {
            settings = fresh
            requestedOrientation = if (fresh.landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            return // activity will be recreated
        }
        settings = fresh
        overlay.roi = settings.roi
        analyzer?.settings = settings
        applyZoom()
        applyBrightness()
        // Coming back after the permission screen in system settings.
        if (findViewById<View>(R.id.errorPanel).visibility == View.VISIBLE && REQUIRED_PERMISSIONS.all(::granted)) {
            findViewById<View>(R.id.errorPanel).visibility = View.GONE
            onPermissionsGranted()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(batteryReceiver) }
        getSystemService(PowerManager::class.java).removeThermalStatusListener(thermalListener)
        sms.close()
        analysisExecutor.execute { detector?.close() }
        analysisExecutor.shutdown()
    }

    // ------------------------------------------------------------------ setup

    private var initialized = false

    private fun onPermissionsGranted() {
        if (initialized) return
        initialized = true
        statusText.text = "Loading model…"
        analysisExecutor.execute {
            try {
                detector = VehicleDetector(applicationContext, settings.scoreThreshold)
                runOnUiThread {
                    log.add("Model loaded (${VehicleDetector.MODEL_FILE})")
                    previewView.post { startCamera() }
                }
            } catch (e: Exception) {
                runOnUiThread { showError("Could not load the AI model:\n${e.message}") }
            }
        }
        ContextCompat.registerReceiver(this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(PowerManager::class.java).addThermalStatusListener(ContextCompat.getMainExecutor(this), thermalListener)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val rotation = previewView.display?.rotation ?: 0

                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        // High-res frames so a small ROI crop still has enough pixels for the model.
                        ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build()

                val preview = Preview.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
                    .setTargetRotation(rotation)
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }

                val a = FrameAnalyzer(detector!!, settings, ::onFrameResult, ::onAlert)
                a.enabled = monitoring
                analyzer = a
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { it.setAnalyzer(analysisExecutor, a) }

                val group = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(analysis)
                    .apply { previewView.viewPort?.let { setViewPort(it) } }
                    .build()

                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
                applyZoom()
                statusText.text = "Ready"
                log.add("Camera started")

                // Resume automatically if the app was monitoring when it was last closed/crashed.
                if (getPreferences(MODE_PRIVATE).getBoolean(KEY_MONITORING, false)) setMonitoring(true)
            } catch (e: Exception) {
                showError("Camera failed to start:\n${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun applyZoom() {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value
        val z = settings.zoomRatio.coerceIn(state?.minZoomRatio ?: 1f, state?.maxZoomRatio ?: 1f)
        cam.cameraControl.setZoomRatio(z)
    }

    // ------------------------------------------------------------------ monitoring

    private fun setMonitoring(on: Boolean) {
        if (on && settings.recipients().isEmpty()) log.add("Warning: no phone number set (Settings)")
        monitoring = on
        analyzer?.enabled = on
        getPreferences(MODE_PRIVATE).edit().putBoolean(KEY_MONITORING, on).apply()
        btnStart.text = if (on) "Stop" else "Start"
        statusText.text = if (on) "Scanning…" else "Stopped"
        statusText.setTextColor(Color.WHITE)
        if (!on) overlay.showDetections(emptyList(), false)
        if (on && overlay.editing) btnRoi.performClick()
        log.add(if (on) "Monitoring started" else "Monitoring stopped")
        applyBrightness()
    }

    private fun onFrameResult(r: FrameResult) = runOnUiThread {
        if (!monitoring) return@runOnUiThread
        val (text, color) = when (val d = r.decision) {
            Decision.Clear -> "Clear" to Color.rgb(129, 199, 132)
            is Decision.Pending -> "Vehicle? ${d.seen}/${d.needed}" to Color.rgb(255, 213, 79)
            is Decision.Cooldown -> "Vehicle · cooldown ${d.remainingMs / 1000}s" to Color.rgb(255, 183, 77)
            is Decision.Alert -> "ALERT SENT" to Color.rgb(239, 83, 80)
        }
        statusText.text = text
        statusText.setTextColor(color)
        overlay.showDetections(r.detections, r.decision is Decision.Alert)
        statsText.text = buildString {
            append(if (r.mode == Mode.DAY) "Day (AI)" else "Night (headlights)")
            append(" · ${r.inferenceMs} ms · light ${r.meanLuma.toInt()}")
            append("\nBattery ${batteryPct}% ${"%.0f".format(batteryTempC)}°C · thermal ${thermalName(thermalStatus)}")
            append(" · zoom ${camera?.cameraInfo?.zoomState?.value?.zoomRatio?.let { "%.1fx".format(it) } ?: "-"}")
        }
    }

    /** Called on the analysis thread; [roi] is only valid during this call. */
    private fun onAlert(best: Detection, roi: Bitmap, all: List<Detection>) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val text = settings.messageTemplate
            .replace("{label}", best.label)
            .replace("{score}", (best.score * 100).toInt().toString())
            .replace("{time}", time)
        log.add("ALERT: ${best.label} ${(best.score * 100).toInt()}% → SMS")
        sms.send(settings.recipients(), text)
        if (settings.saveSnapshots) snapshots.save(roi, all)?.let { log.add("Saved ${it.name}") }
    }

    // ------------------------------------------------------------------ power, heat, screen

    private fun applyBrightness() {
        val lp = window.attributes
        lp.screenBrightness = when {
            blackout.visibility == View.VISIBLE -> 0f
            monitoring && settings.dimScreen -> 0.01f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = lp
    }

    private fun setBlackout(on: Boolean) {
        blackout.visibility = if (on) View.VISIBLE else View.GONE
        applyBrightness()
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            batteryPct = if (level >= 0) level * 100 / scale else -1
            batteryTempC = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (batteryPct in 0..15 && !plugged && !lowBatteryNotified) {
                lowBatteryNotified = true
                log.add("Low battery: $batteryPct%")
                if (settings.statusAlerts && monitoring) sms.send(settings.recipients(), "RoadWatch: battery low ($batteryPct%), not charging. Check power bank.")
            } else if (batteryPct > 25 || plugged) {
                lowBatteryNotified = false
            }
        }
    }

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        thermalStatus = status
        // Slow the scan loop down as the phone heats up; the Tensor chip throttles hard otherwise.
        analyzer?.intervalMultiplier = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE -> 4f
            status >= PowerManager.THERMAL_STATUS_MODERATE -> 2f
            else -> 1f
        }
        log.add("Thermal status: ${thermalName(status)}")
        val now = SystemClock.elapsedRealtime()
        if (status >= PowerManager.THERMAL_STATUS_CRITICAL && settings.statusAlerts && monitoring &&
            now - lastThermalSmsAt > 3_600_000L
        ) {
            lastThermalSmsAt = now
            sms.send(settings.recipients(), "RoadWatch: phone is overheating (${thermalName(status)}). Move it into shade.")
        }
    }

    private fun thermalName(s: Int) = when (s) {
        PowerManager.THERMAL_STATUS_NONE -> "ok"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "?"
    }

    // ------------------------------------------------------------------ misc

    private fun showError(msg: String) {
        findViewById<TextView>(R.id.errorText).text = msg
        findViewById<View>(R.id.errorPanel).visibility = View.VISIBLE
        statusText.text = "Error"
        if (::log.isInitialized) log.add("ERROR: ${msg.lineSequence().first()}")
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { log.add("CRASH: ${e.javaClass.simpleName}: ${e.message}") }
            previous?.uncaughtException(t, e)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    companion object {
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA, Manifest.permission.SEND_SMS)
        private const val KEY_MONITORING = "monitoring"
    }
}
