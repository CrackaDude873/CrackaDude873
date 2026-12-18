package com.roadwatch.app

import android.content.Context
import android.graphics.RectF

/**
 * All user-tunable parameters, persisted in SharedPreferences.
 * Defaults follow the project plan (1 FPS, 50% confidence, 60 s cooldown, 2-frame confirmation, 2x zoom).
 */
data class AppSettings(
    val phoneNumbers: String = "",
    val messageTemplate: String = "Vehicle detected on road ({label}, {score}%) at {time}",
    val scoreThreshold: Float = 0.50f,
    val cooldownSeconds: Int = 60,
    val confirmFrames: Int = 2,
    val frameIntervalMs: Long = 1000L,
    val zoomRatio: Float = 2.0f,
    /** Ignore boxes whose height is smaller than this fraction of the ROI height (distant traffic). */
    val minBoxHeightFraction: Float = 0.15f,
    /** A detection that sits still this long is treated as parked and ignored. 0 = disabled. */
    val stationarySeconds: Int = 20,
    val vehicleLabels: Set<String> = setOf("car", "truck", "bus", "motorcycle"),
    val nightModeEnabled: Boolean = true,
    /** Mean ROI brightness (0-255) below which the headlight detector takes over. */
    val nightLumaThreshold: Int = 45,
    val saveSnapshots: Boolean = true,
    val dimScreen: Boolean = true,
    val statusAlerts: Boolean = true,
    val landscape: Boolean = true,
    /** Region of interest, normalized (0..1) to the visible preview. */
    val roi: RectF = RectF(0.05f, 0.35f, 0.95f, 0.75f),
) {
    fun recipients(): List<String> =
        phoneNumbers.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        private const val PREFS = "roadwatch_settings"

        fun load(context: Context): AppSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val d = AppSettings()
            return AppSettings(
                phoneNumbers = p.getString("phoneNumbers", d.phoneNumbers)!!,
                messageTemplate = p.getString("messageTemplate", d.messageTemplate)!!,
                scoreThreshold = p.getFloat("scoreThreshold", d.scoreThreshold),
                cooldownSeconds = p.getInt("cooldownSeconds", d.cooldownSeconds),
                confirmFrames = p.getInt("confirmFrames", d.confirmFrames),
                frameIntervalMs = p.getLong("frameIntervalMs", d.frameIntervalMs),
                zoomRatio = p.getFloat("zoomRatio", d.zoomRatio),
                minBoxHeightFraction = p.getFloat("minBoxHeightFraction", d.minBoxHeightFraction),
                stationarySeconds = p.getInt("stationarySeconds", d.stationarySeconds),
                vehicleLabels = p.getStringSet("vehicleLabels", d.vehicleLabels)!!.toSet(),
                nightModeEnabled = p.getBoolean("nightModeEnabled", d.nightModeEnabled),
                nightLumaThreshold = p.getInt("nightLumaThreshold", d.nightLumaThreshold),
                saveSnapshots = p.getBoolean("saveSnapshots", d.saveSnapshots),
                dimScreen = p.getBoolean("dimScreen", d.dimScreen),
                statusAlerts = p.getBoolean("statusAlerts", d.statusAlerts),
                landscape = p.getBoolean("landscape", d.landscape),
                roi = RectF(
                    p.getFloat("roiL", d.roi.left),
                    p.getFloat("roiT", d.roi.top),
                    p.getFloat("roiR", d.roi.right),
                    p.getFloat("roiB", d.roi.bottom),
                ),
            )
        }
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("phoneNumbers", phoneNumbers)
            .putString("messageTemplate", messageTemplate)
            .putFloat("scoreThreshold", scoreThreshold)
            .putInt("cooldownSeconds", cooldownSeconds)
            .putInt("confirmFrames", confirmFrames)
            .putLong("frameIntervalMs", frameIntervalMs)
            .putFloat("zoomRatio", zoomRatio)
            .putFloat("minBoxHeightFraction", minBoxHeightFraction)
            .putInt("stationarySeconds", stationarySeconds)
            .putStringSet("vehicleLabels", vehicleLabels)
            .putBoolean("nightModeEnabled", nightModeEnabled)
            .putInt("nightLumaThreshold", nightLumaThreshold)
            .putBoolean("saveSnapshots", saveSnapshots)
            .putBoolean("dimScreen", dimScreen)
            .putBoolean("statusAlerts", statusAlerts)
            .putBoolean("landscape", landscape)
            .putFloat("roiL", roi.left)
            .putFloat("roiT", roi.top)
            .putFloat("roiR", roi.right)
            .putFloat("roiB", roi.bottom)
            .apply()
    }
}
