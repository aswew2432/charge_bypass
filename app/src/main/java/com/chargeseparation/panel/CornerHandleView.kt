package com.chargeseparation.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.hypot

/**
 * Small visible handle in a top screen corner (Game Space style).
 *
 * The handle is a translucent pill at the top edge next to the corner. The
 * whole corner zone listens for exactly one gesture: a swipe INWARD
 * (diagonally into the screen) of at least 48 dp (distance check, with a
 * velocity check for fast flicks). A plain tap or a short swipe does nothing,
 * so the handle blocks almost no game touches.
 */
class CornerHandleView(
    context: Context,
    private val edge: PanelEdge,
    cornerSizeDp: Int,
    private val onSwipeIn: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val swipeMinPx = 48f * density
    private val minFlingPxPerSec = 1000f * density

    private val handleWidthPx = cornerSizeDp.coerceIn(24, 64) * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 255, 255, 255)
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var triggered = false
    private var velocityTracker: VelocityTracker? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val h = HANDLE_HEIGHT_DP * density
        val marginX = HANDLE_MARGIN_DP * density
        val top = HANDLE_TOP_DP * density
        val rect = when (edge) {
            PanelEdge.LEFT -> RectF(marginX, top, marginX + handleWidthPx, top + h)
            PanelEdge.RIGHT ->
                RectF(width - marginX - handleWidthPx, top, width - marginX, top + h)
        }
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint)
    }

    /** Straight-line distance of the finger from the touch-down point, in px. */
    private fun distPx(event: MotionEvent): Float =
        hypot(event.rawX - downRawX, event.rawY - downRawY)

    /** Velocity component pointing into the screen from this corner, in px/s. */
    private fun inwardVelocity(tracker: VelocityTracker): Float {
        tracker.computeCurrentVelocity(1000)
        val (ix, iy) = when (edge) {
            PanelEdge.LEFT -> 0.7071f to 0.7071f
            PanelEdge.RIGHT -> -0.7071f to 0.7071f
        }
        return tracker.xVelocity * ix + tracker.yVelocity * iy
    }

    private fun trigger() {
        if (triggered) return
        triggered = true
        onSwipeIn()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                triggered = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!triggered && distPx(event) >= swipeMinPx) {
                    trigger()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                val tracker = velocityTracker
                val inwardVelocity = tracker?.let { inwardVelocity(it) } ?: 0f
                if (!triggered) {
                    val dist = distPx(event)
                    // Distance check, or a fast inward flick covering at least
                    // half the distance (velocity check).
                    if (dist >= swipeMinPx ||
                        (dist >= swipeMinPx / 2f && inwardVelocity >= minFlingPxPerSec)
                    ) {
                        trigger()
                    }
                }
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        private const val HANDLE_HEIGHT_DP = 9f
        private const val HANDLE_TOP_DP = 5f
        private const val HANDLE_MARGIN_DP = 8f
    }
}
