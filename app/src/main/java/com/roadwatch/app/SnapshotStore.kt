package com.roadwatch.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves an annotated JPEG of the ROI for every alert so false positives can be reviewed later.
 * Files: Android/data/com.roadwatch.app/files/Pictures/snapshots/
 */
class SnapshotStore(context: Context) {
    private val dir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "snapshots").apply { mkdirs() }
    private val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun save(roi: Bitmap, detections: List<Detection>): File? = runCatching {
        val bmp = roi.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)
        val stroke = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f }
        val text = Paint().apply { color = Color.YELLOW; textSize = (bmp.height / 12f).coerceIn(18f, 48f); isAntiAlias = true }
        for (d in detections) {
            stroke.color = if (d.stationary) Color.GRAY else Color.RED
            val l = d.box.left * bmp.width; val t = d.box.top * bmp.height
            c.drawRect(l, t, d.box.right * bmp.width, d.box.bottom * bmp.height, stroke)
            c.drawText("${d.label} ${(d.score * 100).toInt()}%", l + 4, t + text.textSize, text)
        }
        val f = File(dir, "alert_${fmt.format(Date())}.jpg")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
        prune()
        f
    }.getOrNull()

    private fun prune() {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        if (files.size > MAX_FILES) files.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    companion object { private const val MAX_FILES = 300 }
}
