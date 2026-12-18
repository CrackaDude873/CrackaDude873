package com.roadwatch.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Draws the road zone (ROI) over the camera preview plus the latest detections.
 * In edit mode the box can be dragged (touch inside) or resized (touch a corner or edge).
 * The ROI is stored normalized (0..1) relative to this view, which is the same size as the PreviewView.
 */
class RoiOverlayView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var roi = RectF(0.05f, 0.35f, 0.95f, 0.75f)
        set(v) { field = RectF(v); invalidate() }

    var editing = false
        set(v) { field = v; invalidate() }

    var onRoiChanged: ((RectF) -> Unit)? = null

    private var detections: List<Detection> = emptyList()
    private var alertFlash = false

    fun showDetections(d: List<Detection>, alert: Boolean) {
        detections = d
        alertFlash = alert
        invalidate()
    }

    private val dp = resources.displayMetrics.density
    private val roiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; color = Color.CYAN }
    private val editPaint = Paint(roiPaint).apply { pathEffect = DashPathEffect(floatArrayOf(12 * dp, 8 * dp), 0f); color = Color.YELLOW }
    private val shade = Paint().apply { color = Color.argb(110, 0, 0, 0) }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.YELLOW }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13 * dp; setShadowLayer(3f, 0f, 0f, Color.BLACK) }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val r = px(roi)
        // Dim everything outside the ROI so it's obvious what the AI ignores.
        path.reset()
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        path.addRect(r, Path.Direction.CCW)
        canvas.drawPath(path, shade)

        roiPaint.color = if (alertFlash) Color.RED else Color.CYAN
        canvas.drawRect(r, if (editing) editPaint else roiPaint)
        if (editing) {
            for ((x, y) in corners(r)) canvas.drawCircle(x, y, 10 * dp, handle)
            textPaint.textSize = 15 * dp
            canvas.drawText("Drag to move · drag corners/edges to resize", r.left + 8 * dp, r.top - 10 * dp, textPaint)
        }

        textPaint.textSize = 13 * dp
        for (d in detections) {
            val b = RectF(
                r.left + d.box.left * r.width(), r.top + d.box.top * r.height(),
                r.left + d.box.right * r.width(), r.top + d.box.bottom * r.height()
            )
            boxPaint.color = when {
                d.stationary -> Color.GRAY
                alertFlash -> Color.RED
                else -> Color.GREEN
            }
            canvas.drawRect(b, boxPaint)
            val tag = "${d.label} ${(d.score * 100).toInt()}%" + if (d.stationary) " (parked)" else ""
            canvas.drawText(tag, b.left + 4 * dp, b.top - 4 * dp, textPaint)
        }
    }

    // ---- editing ----

    private enum class Grab { NONE, MOVE, L, T, R, B, TL, TR, BL, BR }
    private var grab = Grab.NONE
    private var lastX = 0f
    private var lastY = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) return false
        val r = px(roi)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                grab = hitTest(r, e.x, e.y)
                lastX = e.x; lastY = e.y
                return grab != Grab.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (grab == Grab.NONE) return false
                val dx = (e.x - lastX) / width
                val dy = (e.y - lastY) / height
                lastX = e.x; lastY = e.y
                val n = RectF(roi)
                when (grab) {
                    Grab.MOVE -> {
                        val ox = dx.coerceIn(-n.left, 1 - n.right)
                        val oy = dy.coerceIn(-n.top, 1 - n.bottom)
                        n.offset(ox, oy)
                    }
                    else -> {
                        if (grab in setOf(Grab.L, Grab.TL, Grab.BL)) n.left += dx
                        if (grab in setOf(Grab.R, Grab.TR, Grab.BR)) n.right += dx
                        if (grab in setOf(Grab.T, Grab.TL, Grab.TR)) n.top += dy
                        if (grab in setOf(Grab.B, Grab.BL, Grab.BR)) n.bottom += dy
                    }
                }
                n.left = n.left.coerceIn(0f, n.right - MIN_SIZE)
                n.top = n.top.coerceIn(0f, n.bottom - MIN_SIZE)
                n.right = n.right.coerceIn(n.left + MIN_SIZE, 1f)
                n.bottom = n.bottom.coerceIn(n.top + MIN_SIZE, 1f)
                roi = n
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (grab != Grab.NONE) onRoiChanged?.invoke(RectF(roi))
                grab = Grab.NONE
                return true
            }
        }
        return false
    }

    private fun hitTest(r: RectF, x: Float, y: Float): Grab {
        val tol = 28 * dp
        val c = corners(r)
        val names = listOf(Grab.TL, Grab.TR, Grab.BL, Grab.BR)
        c.forEachIndexed { i, (cx, cy) -> if (hypot(x - cx, y - cy) < tol) return names[i] }
        val inY = y in (r.top - tol)..(r.bottom + tol)
        val inX = x in (r.left - tol)..(r.right + tol)
        return when {
            inY && abs(x - r.left) < tol -> Grab.L
            inY && abs(x - r.right) < tol -> Grab.R
            inX && abs(y - r.top) < tol -> Grab.T
            inX && abs(y - r.bottom) < tol -> Grab.B
            r.contains(x, y) -> Grab.MOVE
            else -> Grab.NONE
        }
    }

    private fun corners(r: RectF) = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
    private fun px(n: RectF) = RectF(n.left * width, n.top * height, n.right * width, n.bottom * height)

    companion object { private const val MIN_SIZE = 0.05f }
}
