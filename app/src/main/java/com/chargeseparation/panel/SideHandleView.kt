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

/**
 * Small visible handle on a screen side edge (Game Space style).
 *
 * The handle is a translucent pill centred in a comfortable touch zone on the
 * left or right edge, at the height chosen by the user's "Handle position"
 * setting. The zone listens for exactly one gesture: a swipe INWARD
 * (horizontally into the screen) of at least 48 dp (distance check, with a
 * velocity check for fast flicks). A plain tap, a short swipe or a vertical
 * drag does nothing, so the handle blocks almost no game touches.
 */
class SideHandleView(
    context: Context,
    private val edge: PanelEdge,
    handleSizeDp: Int,
    private val onSwipeIn: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val swipeMinPx = 48f * density
    private val minFlingPxPerSec = 1000f * density

    private val handleWidthPx = handleSizeDp.coerceIn(24, 64) * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 255, 255, 255)
    }

    private var downRawX = 0f
    private var triggered = false
    private var velocityTracker: VelocityTracker? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val h = HANDLE_HEIGHT_DP * density
        val left = (width - handleWidthPx) / 2f
        val top = (height - h) / 2f
        val rect = RectF(left, top, left + handleWidthPx, top + h)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, paint)
    }

    /** Horizontal movement of the finger pointing into the screen, in px. */
    private fun inwardDxPx(event: MotionEvent): Float = when (edge) {
        PanelEdge.LEFT -> event.rawX - downRawX
        PanelEdge.RIGHT -> downRawX - event.rawX
    }

    /** Velocity component pointing into the screen from this side, in px/s. */
    private fun inwardVelocity(tracker: VelocityTracker): Float {
        tracker.computeCurrentVelocity(1000)
        return when (edge) {
            PanelEdge.LEFT -> tracker.xVelocity
            PanelEdge.RIGHT -> -tracker.xVelocity
        }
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
                triggered = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!triggered && inwardDxPx(event) >= swipeMinPx) {
                    trigger()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                val tracker = velocityTracker
                val inwardVelocity = tracker?.let { inwardVelocity(it) } ?: 0f
                if (!triggered) {
                    val dx = inwardDxPx(event)
                    // Distance check, or a fast inward flick covering at least
                    // half the distance (velocity check).
                    if (dx >= swipeMinPx ||
                        (dx >= swipeMinPx / 2f && inwardVelocity >= minFlingPxPerSec)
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
    }
}
