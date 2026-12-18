package com.roadwatch.app

import kotlin.math.max
import kotlin.math.min

/** Axis-aligned box in normalized ROI coordinates (0..1). Plain Kotlin so the logic is JVM-unit-testable. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = max(0f, width) * max(0f, height)

    fun iou(o: Box): Float {
        val ix = max(0f, min(right, o.right) - max(left, o.left))
        val iy = max(0f, min(bottom, o.bottom) - max(top, o.top))
        val inter = ix * iy
        val union = area + o.area - inter
        return if (union <= 0f) 0f else inter / union
    }
}

data class Detection(val label: String, val score: Float, val box: Box, val stationary: Boolean = false)

sealed class Decision {
    object Clear : Decision()
    data class Pending(val seen: Int, val needed: Int) : Decision()
    data class Cooldown(val remainingMs: Long) : Decision()
    data class Alert(val best: Detection) : Decision()
}

/**
 * Turns per-frame detections into alert decisions:
 *  1. stationary filter  – boxes that stay put for [stationaryMs] are treated as parked and ignored
 *  2. multi-frame confirm – need [confirmFrames] consecutive frames with a moving vehicle
 *  3. cooldown            – at most one alert per [cooldownMs]
 */
class AlertEngine(
    var confirmFrames: Int,
    var cooldownMs: Long,
    var stationaryMs: Long,
) {
    private class Track(val anchor: Box, val firstSeen: Long, var lastSeen: Long)

    private val tracks = mutableListOf<Track>()
    private var consecutive = 0
    var lastAlertAt: Long = Long.MIN_VALUE / 2
        private set

    fun reset() {
        tracks.clear()
        consecutive = 0
    }

    /** Marks detections that match a long-lived track as stationary. */
    fun classifyStationary(detections: List<Detection>, now: Long): List<Detection> {
        if (stationaryMs <= 0) return detections
        tracks.removeAll { now - it.lastSeen > TRACK_EXPIRY_MS }
        return detections.map { d ->
            // Compare against the *anchor* (first) box: a moving car drifts away from it quickly,
            // a parked car keeps overlapping it.
            val t = tracks.maxByOrNull { it.anchor.iou(d.box) }?.takeIf { it.anchor.iou(d.box) >= STATIONARY_IOU }
            if (t == null) {
                tracks += Track(d.box, now, now)
                d
            } else {
                t.lastSeen = now
                d.copy(stationary = now - t.firstSeen >= stationaryMs)
            }
        }
    }

    fun onFrame(detections: List<Detection>, now: Long): Decision {
        val moving = detections.filter { !it.stationary }
        if (moving.isEmpty()) {
            consecutive = 0
            return Decision.Clear
        }
        consecutive++
        if (consecutive < confirmFrames) return Decision.Pending(consecutive, confirmFrames)

        val sinceLast = now - lastAlertAt
        if (sinceLast < cooldownMs) return Decision.Cooldown(cooldownMs - sinceLast)

        lastAlertAt = now
        consecutive = 0
        return Decision.Alert(moving.maxBy { it.score })
    }

    companion object {
        const val STATIONARY_IOU = 0.6f
        const val TRACK_EXPIRY_MS = 15_000L
    }
}
