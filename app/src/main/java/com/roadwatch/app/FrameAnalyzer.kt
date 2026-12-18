package com.roadwatch.app

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

enum class Mode { DAY, NIGHT }

data class FrameResult(
    val mode: Mode,
    val detections: List<Detection>,
    val decision: Decision,
    val inferenceMs: Long,
    val meanLuma: Float,
)

/**
 * The scanning loop: grabs one frame per [AppSettings.frameIntervalMs], crops it to the ROI,
 * runs the vehicle (day) or headlight (night) detector and feeds [AlertEngine].
 *
 * Runs on a single background thread owned by CameraX's analysis executor.
 */
class FrameAnalyzer(
    private val detector: VehicleDetector,
    @Volatile var settings: AppSettings,
    private val onResult: (FrameResult) -> Unit,
    private val onAlert: (Detection, Bitmap, List<Detection>) -> Unit,
) : ImageAnalysis.Analyzer {

    @Volatile var enabled = false
        set(value) {
            if (value && !field) { engine.reset(); night.reset() }
            field = value
        }

    /** >1 slows the loop down (used when the phone is getting hot). */
    @Volatile var intervalMultiplier = 1f

    private val engine = AlertEngine(settings.confirmFrames, settings.cooldownSeconds * 1000L, settings.stationarySeconds * 1000L)
    private val night = NightDetector()
    private var mode = Mode.DAY
    private var lastRun = 0L

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            val s = settings
            if (!enabled || now - lastRun < s.frameIntervalMs * intervalMultiplier) return
            lastRun = now
            engine.confirmFrames = s.confirmFrames
            engine.cooldownMs = s.cooldownSeconds * 1000L
            engine.stationaryMs = s.stationarySeconds * 1000L

            val roi = cropToRoi(image, s)
            val t0 = SystemClock.elapsedRealtime()

            val luma = night.meanLuma(roi)
            // Hysteresis so dusk doesn't flip modes every frame.
            mode = when {
                !s.nightModeEnabled -> Mode.DAY
                mode == Mode.DAY && luma < s.nightLumaThreshold -> Mode.NIGHT
                mode == Mode.NIGHT && luma > s.nightLumaThreshold + 15 -> Mode.DAY
                else -> mode
            }

            val raw = if (mode == Mode.DAY) {
                detector.detect(roi, s.vehicleLabels, s.scoreThreshold)
                    .filter { it.box.height >= s.minBoxHeightFraction }
            } else {
                listOfNotNull(night.detect(roi))
            }
            val detections = if (mode == Mode.DAY) engine.classifyStationary(raw, now) else raw
            val decision = engine.onFrame(detections, now)
            val ms = SystemClock.elapsedRealtime() - t0

            if (decision is Decision.Alert) onAlert(decision.best, roi, detections)
            onResult(FrameResult(mode, detections, decision, ms, luma))
            roi.recycle()
        } catch (t: Throwable) {
            Log.e(TAG, "analysis failed", t)
        } finally {
            image.close()
        }
    }

    /**
     * ImageProxy -> upright bitmap of exactly what the PreviewView shows (crop rect comes from the
     * shared ViewPort), then cropped to the normalized ROI the user drew on the preview.
     */
    private fun cropToRoi(image: ImageProxy, s: AppSettings): Bitmap {
        val full = image.toBitmap()
        val crop = image.cropRect
        val rotation = image.imageInfo.rotationDegrees

        // Map the normalized ROI (defined in upright/display space) back into sensor-buffer space.
        val r = s.roi
        val (bl, bt, br, bb) = when (rotation) {
            90 -> listOf(r.top, 1 - r.right, r.bottom, 1 - r.left)
            180 -> listOf(1 - r.right, 1 - r.bottom, 1 - r.left, 1 - r.top)
            270 -> listOf(1 - r.bottom, r.left, 1 - r.top, r.right)
            else -> listOf(r.left, r.top, r.right, r.bottom)
        }
        val x = (crop.left + bl * crop.width()).toInt().coerceIn(0, full.width - 1)
        val y = (crop.top + bt * crop.height()).toInt().coerceIn(0, full.height - 1)
        val w = ((br - bl) * crop.width()).toInt().coerceIn(1, full.width - x)
        val h = ((bb - bt) * crop.height()).toInt().coerceIn(1, full.height - y)

        val m = Matrix().apply { postRotate(rotation.toFloat()) }
        val out = Bitmap.createBitmap(full, x, y, w, h, m, true)
        if (out !== full) full.recycle()
        return if (out.config == Bitmap.Config.ARGB_8888) out
        else out.copy(Bitmap.Config.ARGB_8888, false).also { out.recycle() }
    }

    companion object { private const val TAG = "FrameAnalyzer" }
}
