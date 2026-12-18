package com.roadwatch.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Simple form built in code; every field maps 1:1 to [AppSettings]. */
class SettingsActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_RoadWatch_Settings)
        super.onCreate(savedInstanceState)
        val s = AppSettings.load(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt(); setPadding(p, p, p, p)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        section("Alert")
        val phones = field("Phone number(s), comma-separated", s.phoneNumbers, InputType.TYPE_CLASS_PHONE)
        val message = field("Message ({label} {score} {time})", s.messageTemplate, InputType.TYPE_CLASS_TEXT)
        val cooldown = field("Cooldown between SMS (seconds)", s.cooldownSeconds.toString(), NUM)

        section("Detection")
        val confidence = field("Minimum confidence (%)", (s.scoreThreshold * 100).toInt().toString(), NUM)
        val confirm = field("Consecutive frames to confirm", s.confirmFrames.toString(), NUM)
        val interval = field("Frame interval (ms)", s.frameIntervalMs.toString(), NUM)
        val zoom = field("Camera zoom ratio (e.g. 1.0, 2.0, 3.0)", s.zoomRatio.toString(), DEC)
        val minBox = field("Ignore vehicles smaller than (% of zone height)", (s.minBoxHeightFraction * 100).toInt().toString(), NUM)
        val parked = field("Treat as parked after (seconds, 0 = off)", s.stationarySeconds.toString(), NUM)

        label("Alert on")
        val labelBoxes = ALL_LABELS.associateWith { l ->
            CheckBox(this).apply { text = l; isChecked = l in s.vehicleLabels }.also { root.addView(it) }
        }

        section("Night")
        val nightOn = switch("Headlight detector when dark", s.nightModeEnabled)
        val nightLuma = field("Darkness threshold (0-255 mean brightness)", s.nightLumaThreshold.toString(), NUM)

        section("Device")
        val snapshots = switch("Save photo of each alert", s.saveSnapshots)
        val dim = switch("Dim screen to minimum while monitoring", s.dimScreen)
        val status = switch("SMS on low battery / overheating", s.statusAlerts)
        val landscape = switch("Landscape orientation", s.landscape)

        val pm = getSystemService(PowerManager::class.java)
        val unrestricted = pm.isIgnoringBatteryOptimizations(packageName)
        button(if (unrestricted) "Battery: Unrestricted ✓" else "Set battery usage to Unrestricted") {
            requestUnrestricted()
        }

        button("Save") {
            val newSettings = s.copy(
                phoneNumbers = phones.text.toString().trim(),
                messageTemplate = message.text.toString().ifBlank { AppSettings().messageTemplate },
                cooldownSeconds = cooldown.int(s.cooldownSeconds).coerceIn(0, 86_400),
                scoreThreshold = (confidence.int(50).coerceIn(5, 99)) / 100f,
                confirmFrames = confirm.int(s.confirmFrames).coerceIn(1, 30),
                frameIntervalMs = interval.int(s.frameIntervalMs.toInt()).toLong().coerceIn(200L, 10_000L),
                zoomRatio = zoom.text.toString().toFloatOrNull()?.coerceIn(1f, 10f) ?: s.zoomRatio,
                minBoxHeightFraction = minBox.int(15).coerceIn(0, 100) / 100f,
                stationarySeconds = parked.int(s.stationarySeconds).coerceIn(0, 3600),
                vehicleLabels = labelBoxes.filterValues { it.isChecked }.keys.ifEmpty { setOf("car") },
                nightModeEnabled = nightOn.isChecked,
                nightLumaThreshold = nightLuma.int(s.nightLumaThreshold).coerceIn(0, 255),
                saveSnapshots = snapshots.isChecked,
                dimScreen = dim.isChecked,
                statusAlerts = status.isChecked,
                landscape = landscape.isChecked,
            )
            newSettings.save(this)
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestUnrestricted() {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(i) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ---- tiny view helpers ----

    private fun section(title: String) = root.addView(TextView(this).apply {
        text = title; textSize = 18f; setPadding(0, (20 * dp).toInt(), 0, (6 * dp).toInt())
        setTextColor(0xFF4FC3F7.toInt())
    })

    private fun label(t: String) = root.addView(TextView(this).apply { text = t; setPadding(0, (8 * dp).toInt(), 0, 0) })

    private fun field(hint: String, value: String, type: Int): EditText {
        val layout = TextInputLayout(this).apply { this.hint = hint }
        val edit = TextInputEditText(layout.context).apply { setText(value); inputType = type }
        layout.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(layout, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return edit
    }

    private fun switch(t: String, checked: Boolean) = MaterialSwitch(this).apply {
        text = t; isChecked = checked
    }.also { root.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    private fun button(t: String, onClick: () -> Unit) = root.addView(
        MaterialButton(this).apply { text = t; setOnClickListener { onClick() } },
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (12 * dp).toInt() }
    )

    private fun EditText.int(default: Int) = text.toString().trim().toIntOrNull() ?: default

    companion object {
        private const val NUM = InputType.TYPE_CLASS_NUMBER
        private const val DEC = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        private val ALL_LABELS = listOf("car", "truck", "bus", "motorcycle", "bicycle", "person")
    }
}
