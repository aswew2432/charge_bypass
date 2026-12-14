package com.chargeseparation.panel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
 * The status card of the swipe panel (like Red Magic Game Space): a rounded
 * 220 x 72 dp card with a bolt icon, a large title and one small stats line.
 *
 * Touch contract:
 *  - tap                       -> [Callbacks.onToggle] (toggle bypass)
 *  - swipe back towards edge   -> [Callbacks.onSwipeBack]
 *  - tap outside the window    -> [Callbacks.onOutsideTap] (ACTION_OUTSIDE)
 *  - "Hide for this session"   -> [Callbacks.onHideForSession]
 *  - any touch                 -> [Callbacks.onTouchActivity] (idle timer)
 */
class PanelCardView(context: Context) : FrameLayout(context) {

    interface Callbacks {
        fun onToggle()
        fun onHideForSession()
        fun onSwipeBack()
        fun onOutsideTap()
        fun onTouchActivity()
    }

    var callbacks: Callbacks? = null

    /** Edge the card slides in from; also the direction of the swipe-back. */
    var edge: PanelEdge = PanelEdge.TOP

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeBackMinPx = 40f * resources.displayMetrics.density

    private val cardBackground = GradientDrawable().apply {
        cornerRadius = 18f * resources.displayMetrics.density
        setColor(COLOR_OFF)
    }
    private val titleText: TextView
    private val safetyText: TextView
    private val statsText: TextView

    private var downRawX = 0f
    private var downRawY = 0f
    private var moved = false
    private var swipedBack = false

    init {
        background = cardBackground

        val icon = ImageView(context).apply {
            setImageResource(com.chargeseparation.R.drawable.ic_panel_bolt)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        titleText = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            text = "Charge Separation OFF"
        }
        safetyText = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 9f
            alpha = 0.9f
            visibility = View.GONE
        }
        statsText = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            alpha = 0.85f
        }
        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(safetyText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(
                statsText,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(1)
                }
            )
        }

        val hideButton = TextView(context).apply {
            text = "Hide for this session"
            setTextColor(Color.WHITE)
            textSize = 8f
            alpha = 0.95f
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(3), dp(5), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.argb(70, 0, 0, 0))
            }
            setOnClickListener { callbacks?.onHideForSession() }
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(
                icon,
                LinearLayout.LayoutParams(dp(26), dp(26))
            )
            addView(
                textColumn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(10) }
            )
        }
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            hideButton,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
                .apply {
                    topMargin = dp(3)
                    marginEnd = dp(3)
                }
        )

        isClickable = true
        isFocusable = false
    }

    /** Renders the card from the real hardware + requested state. */
    fun render(state: PanelCardState) {
        cardBackground.setColor(if (state.active) COLOR_ON else COLOR_OFF)
        titleText.text = if (state.active) {
            "Charge Separation ON"
        } else {
            "Charge Separation OFF"
        }
        val reason = state.safetyReason
        if (reason != null) {
            safetyText.text = reason
            safetyText.visibility = View.VISIBLE
        } else {
            safetyText.visibility = View.GONE
        }
        statsText.text = listOf(state.batteryText, state.tempText, state.currentText)
            .filter { it.isNotBlank() }
            .joinToString("  ·  ")
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                // Tap outside the card window: hide.
                callbacks?.onOutsideTap()
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                moved = false
                swipedBack = false
                callbacks?.onTouchActivity()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                callbacks?.onTouchActivity()
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!moved && dx * dx + dy * dy > touchSlop * touchSlop) {
                    moved = true
                }
                if (moved && !swipedBack) {
                    val back = when (edge) {
                        PanelEdge.TOP -> downRawY - event.rawY
                        PanelEdge.LEFT -> downRawX - event.rawX
                        PanelEdge.RIGHT -> event.rawX - downRawX
                    }
                    if (back >= swipeBackMinPx) {
                        swipedBack = true
                        callbacks?.onSwipeBack()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                callbacks?.onTouchActivity()
                if (!moved && !swipedBack) {
                    performClick()
                    callbacks?.onToggle()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    fun release() {
        callbacks = null
        animate().cancel()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        /** Bypass active: green card. */
        val COLOR_ON: Int = 0xFF2E7D32.toInt()

        /** Bypass not active (or safety lockout): red card. */
        val COLOR_OFF: Int = 0xFFC62828.toInt()
    }
}
