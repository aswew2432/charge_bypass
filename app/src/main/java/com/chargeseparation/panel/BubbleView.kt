package com.chargeseparation.panel

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Small floating bubble (Game Space barrage-message style) shown for about
 * 2 seconds when bypass turns ON/OFF automatically. Passive display only:
 * the window it lives in is FLAG_NOT_TOUCHABLE, so it never takes touches
 * away from the game.
 */
class BubbleView(context: Context) : LinearLayout(context) {

    private val dot: View
    private val text: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.argb(235, 26, 26, 32))
            setStroke(dp(1), Color.argb(60, 255, 255, 255))
        }

        dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(PanelCardView.COLOR_ON)
            }
        }
        addView(dot, LayoutParams(dp(10), dp(10)))

        text = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
        }
        addView(
            text,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(9)
            }
        )

        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    /** Renders the bubble from the real hardware + requested state. */
    fun render(state: PanelCardState) {
        (dot.background as GradientDrawable).setColor(
            if (state.active) PanelCardView.COLOR_ON else PanelCardView.COLOR_OFF
        )
        text.text = buildString {
            append(if (state.active) "Charge Separation ON" else "Charge Separation OFF")
            state.safetyReason?.let { append("  ·  ").append(it) }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
