package com.chargeseparation.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration

/**
 * The invisible, transparent trigger strip along one screen edge.
 *
 * It only listens for one gesture: a swipe INWARD of at least 48 dp
 * (distance check, with a velocity check for fast flicks). A plain tap or a
 * short swipe does nothing, so the strip blocks almost no game touches.
 */
class TriggerStripView(
    context: Context,
    private val edge: PanelEdge,
    private val onSwipeIn: () -> Unit
) : View(context) {

    private val swipeMinPx = 48f * resources.displayMetrics.density
    private val minFlingPxPerSec = 1000f * resources.displayMetrics.density

    private var downRawX = 0f
    private var downRawY = 0f
    private var triggered = false
    private var velocityTracker: VelocityTracker? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = false
    }

    /** Inward distance of the finger from the touch-down point, in px. */
    private fun inwardPx(event: MotionEvent): Float = when (edge) {
        PanelEdge.TOP -> event.rawY - downRawY
        PanelEdge.LEFT -> event.rawX - downRawX
        PanelEdge.RIGHT -> downRawX - event.rawX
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
                if (!triggered && inwardPx(event) >= swipeMinPx) {
                    trigger()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                val tracker = velocityTracker
                var inwardVelocity = 0f
                if (tracker != null) {
                    tracker.computeCurrentVelocity(1000)
                    inwardVelocity = when (edge) {
                        PanelEdge.TOP -> tracker.yVelocity
                        PanelEdge.LEFT -> tracker.xVelocity
                        PanelEdge.RIGHT -> -tracker.xVelocity
                    }
                }
                if (!triggered) {
                    val dist = inwardPx(event)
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
}
