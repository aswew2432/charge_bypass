package com.chargeseparation.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The floating bubble (like Red Magic Game Space): a ~48dp round draggable
 * button with an expandable info panel. Implemented as a custom View so it can
 * live in a TYPE_APPLICATION_OVERLAY window without any lifecycle owner.
 *
 * Touch contract:
 *  - tap          -> [Callbacks.onTap] (toggle bypass)
 *  - long press   -> expand/collapse the panel
 *  - drag         -> [Callbacks.onDragStart] / [Callbacks.onDrag] / [Callbacks.onDragEnd]
 */
class BubbleView(context: Context) : FrameLayout(context) {

    interface Callbacks {
        fun onTap()
        fun onLongPress()
        fun onDragStart(rawX: Float, rawY: Float)
        fun onDrag(rawX: Float, rawY: Float)
        fun onDragEnd()
        fun onHideRequested()
    }

    var callbacks: Callbacks? = null

    var expanded: Boolean = false
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeoutMs = 500L
    private val idleFadeDelayMs = 3000L

    private val circle: View
    private val panel: LinearLayout
    private val batteryText: TextView
    private val tempText: TextView
    private val currentText: TextView
    private val hideButton: TextView

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var longPressed = false

    private val longPressRunnable = Runnable {
        longPressed = true
        toggleExpanded()
        callbacks?.onLongPress()
    }

    private val idleFadeRunnable = Runnable {
        if (!expanded) {
            animate().alpha(0.35f).setDuration(250).start()
        }
    }

    init {
        val circleSize = dp(48)

        circle = View(context).apply {
            background = circleDrawable(COLOR_GREY)
        }
        val icon = ImageView(context).apply {
            setImageResource(com.chargeseparation.R.drawable.ic_bubble_bolt)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val circleWrap = FrameLayout(context).apply {
            addView(circle, LayoutParams(circleSize, circleSize))
            addView(icon, LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }

        val title = TextView(context).apply {
            text = "Charge Separation"
            setTextColor(Color.argb(170, 255, 255, 255))
            textSize = 11f
        }
        batteryText = infoTextView()
        tempText = infoTextView()
        currentText = infoTextView()
        hideButton = TextView(context).apply {
            text = "Hide for this session"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(255, 70, 70, 84))
            }
            setOnClickListener { callbacks?.onHideRequested() }
        }

        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.argb(238, 28, 28, 34))
                setStroke(dp(1), Color.argb(60, 255, 255, 255))
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(batteryText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            addView(tempText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(currentText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(hideButton, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(circleWrap, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(panel, LayoutParams(dp(170), LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        addView(root, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        isClickable = true
        isFocusable = true
    }

    private fun infoTextView(): TextView = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
    }

    private fun circleDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(2), Color.argb(80, 255, 255, 255))
    }

    /** Green = bypass active, grey = off, red = safety limit forcing normal charging. */
    fun setIndicatorColor(color: Int) {
        circle.background = circleDrawable(color)
    }

    fun setPanelInfo(battery: String, temp: String, current: String) {
        batteryText.text = battery
        tempText.text = temp
        currentText.text = current
    }

    fun toggleExpanded() {
        expanded = !expanded
        panel.visibility = if (expanded) View.VISIBLE else View.GONE
        if (expanded) {
            handler.removeCallbacks(idleFadeRunnable)
            animate().alpha(1f).setDuration(150).start()
        } else {
            scheduleIdleFade()
        }
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    private fun scheduleIdleFade() {
        handler.removeCallbacks(idleFadeRunnable)
        handler.postDelayed(idleFadeRunnable, idleFadeDelayMs)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                dragging = false
                longPressed = false
                animate().alpha(1f).setDuration(120).start()
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, longPressTimeoutMs)
                callbacks?.onDragStart(event.rawX, event.rawY)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !longPressed) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dx * dx + dy * dy > touchSlop * touchSlop) {
                        dragging = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                }
                if (dragging) {
                    callbacks?.onDrag(event.rawX, event.rawY)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                if (dragging) {
                    callbacks?.onDragEnd()
                } else if (!longPressed) {
                    performClick()
                    callbacks?.onTap()
                }
                scheduleIdleFade()
                dragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                if (dragging) {
                    callbacks?.onDragEnd()
                }
                dragging = false
                scheduleIdleFade()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    fun release() {
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(idleFadeRunnable)
        callbacks = null
        animate().cancel()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        val COLOR_GREEN: Int = 0xFF2ECC71.toInt()
        val COLOR_GREY: Int = 0xFF6B6B78.toInt()
        val COLOR_RED: Int = 0xFFFF5252.toInt()
    }
}
