package com.roadwatch.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * EfficientDet-Lite0 (COCO) via MediaPipe Tasks, which runs on LiteRT/TFLite.
 *
 * The model's input is a 320x320 square. A road ROI is usually a wide, thin strip, and squashing a
 * 6:1 strip into a square makes cars unrecognizable. So wide (or tall) ROIs are cut into
 * overlapping square tiles, each tile is detected separately, and the results are merged with NMS.
 */
class VehicleDetector(context: Context, threshold: Float) : AutoCloseable {

    private val detector: ObjectDetector = ObjectDetector.createFromOptions(
        context,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(MODEL_FILE)
                    .setDelegate(Delegate.CPU)
                    .build()
            )
            .setRunningMode(RunningMode.IMAGE)
            // Ask the model for everything above a low floor; the real threshold is applied below so it
            // can change at runtime without rebuilding the detector.
            .setScoreThreshold(min(threshold, 0.3f))
            .setMaxResults(25)
            .build()
    )

    /** Returns vehicle detections with boxes normalized to [roi]'s bitmap (0..1). */
    fun detect(roi: Bitmap, labels: Set<String>, threshold: Float): List<Detection> {
        val all = mutableListOf<Detection>()
        for (tile in tiles(roi.width, roi.height)) {
            val tileBmp = squareTile(roi, tile)
            val result = detector.detect(BitmapImageBuilder(tileBmp).build())
            val side = tileBmp.width.toFloat()
            for (d in result.detections()) {
                val cat = d.categories().maxByOrNull { it.score() } ?: continue
                val label = cat.categoryName().lowercase()
                if (label !in labels || cat.score() < threshold) continue
                val b = d.boundingBox()
                // tile-local pixels -> roi pixels -> normalized
                val l = (tile.x + b.left.coerceIn(0f, side)) / roi.width
                val t = (tile.y + b.top.coerceIn(0f, side)) / roi.height
                val r = (tile.x + b.right.coerceIn(0f, side)) / roi.width
                val bt = (tile.y + b.bottom.coerceIn(0f, side)) / roi.height
                all += Detection(label, cat.score(), Box(l.coerceIn(0f, 1f), t.coerceIn(0f, 1f), r.coerceIn(0f, 1f), bt.coerceIn(0f, 1f)))
            }
            if (tileBmp !== roi) tileBmp.recycle()
        }
        return nms(all)
    }

    private data class Tile(val x: Int, val y: Int, val w: Int, val h: Int)

    private fun tiles(w: Int, h: Int): List<Tile> {
        val long = max(w, h)
        val short = min(w, h)
        if (long <= short * 1.6f) return listOf(Tile(0, 0, w, h))
        // Square tiles of side `short`, 25% overlap, capped at MAX_TILES (tiles grow if needed).
        var side = short
        var count = ceil((long - side) / (side * 0.75f)).toInt() + 1
        if (count > MAX_TILES) {
            count = MAX_TILES
            side = ceil(long / (1 + (count - 1) * 0.75f)).toInt()
        }
        val step = if (count > 1) (long - side).toFloat() / (count - 1) else 0f
        return (0 until count).map { i ->
            val off = (i * step).roundToInt()
            if (w >= h) Tile(off, 0, min(side, w - off), h) else Tile(0, off, w, min(side, h - off))
        }
    }

    /** Crops a tile and letterboxes it onto a square canvas so aspect ratio is preserved. */
    private fun squareTile(src: Bitmap, t: Tile): Bitmap {
        if (t.x == 0 && t.y == 0 && t.w == src.width && t.h == src.height && t.w == t.h) return src
        val side = max(t.w, t.h)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        c.drawBitmap(src, android.graphics.Rect(t.x, t.y, t.x + t.w, t.y + t.h), android.graphics.Rect(0, 0, t.w, t.h), null)
        return out
    }

    private fun nms(dets: List<Detection>): List<Detection> {
        val sorted = dets.sortedByDescending { it.score }
        val keep = mutableListOf<Detection>()
        for (d in sorted) if (keep.none { it.box.iou(d.box) > 0.5f }) keep += d
        return keep
    }

    override fun close() = detector.close()

    companion object {
        const val MODEL_FILE = "efficientdet_lite0.tflite"
        private const val MAX_TILES = 4
    }
}
