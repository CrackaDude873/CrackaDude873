package com.roadwatch.app

import android.graphics.Bitmap

/**
 * Low-light fallback: looks for *new* bright spots (headlights / tail-lights) in the ROI.
 *
 * Each frame is downscaled to a small grayscale grid. A cell counts as "lit" when it is far brighter
 * than its long-run average. Static lights (street lamps, porch lights) are absorbed into the
 * average and stop triggering; a moving pair of headlights does not.
 */
class NightDetector {
    private var background: FloatArray? = null
    var lastMeanLuma: Float = 255f
        private set

    /** Mean brightness 0..255 of the bitmap, sampled coarsely. */
    fun meanLuma(bmp: Bitmap): Float {
        val small = Bitmap.createScaledBitmap(bmp, 64, 64 * bmp.height / bmp.width.coerceAtLeast(1) + 1, true)
        val px = IntArray(small.width * small.height)
        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        small.recycle()
        var sum = 0f
        for (c in px) sum += luma(c)
        lastMeanLuma = sum / px.size
        return lastMeanLuma
    }

    /** Returns a pseudo-detection covering the lit area, or null. */
    fun detect(bmp: Bitmap): Detection? {
        val gw = GRID_W
        val gh = (GRID_W * bmp.height / bmp.width.coerceAtLeast(1)).coerceIn(8, 96)
        val small = Bitmap.createScaledBitmap(bmp, gw, gh, true)
        val px = IntArray(gw * gh)
        small.getPixels(px, 0, gw, 0, 0, gw, gh)
        small.recycle()

        val bg = background?.takeIf { it.size == px.size } ?: FloatArray(px.size) { luma(px[it]) }.also { background = it }

        var lit = 0
        var minX = gw; var minY = gh; var maxX = -1; var maxY = -1
        for (i in px.indices) {
            val l = luma(px[i])
            if (l > BRIGHT && l - bg[i] > DELTA) {
                lit++
                val x = i % gw; val y = i / gw
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
            }
            bg[i] = bg[i] * (1 - ADAPT) + l * ADAPT
        }
        val fraction = lit.toFloat() / px.size
        if (fraction < MIN_FRACTION) return null
        val score = (fraction / (MIN_FRACTION * 4)).coerceAtMost(1f)
        return Detection(
            "headlights", score,
            Box(minX / gw.toFloat(), minY / gh.toFloat(), (maxX + 1) / gw.toFloat(), (maxY + 1) / gh.toFloat())
        )
    }

    fun reset() { background = null }

    private fun luma(c: Int): Float =
        0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)

    companion object {
        private const val GRID_W = 160
        private const val BRIGHT = 200f
        private const val DELTA = 80f
        private const val ADAPT = 0.05f          // ~20 s memory at 1 FPS
        private const val MIN_FRACTION = 0.002f  // ~0.2% of the ROI must newly light up
    }
}
