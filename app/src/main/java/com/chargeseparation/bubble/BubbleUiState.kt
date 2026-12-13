package com.chargeseparation.bubble

/**
 * UI state pushed to the floating bubble.
 */
data class BubbleUiState(
    val safetyLockout: Boolean = false,
    val bypassActive: Boolean = false,
    val batteryText: String = "",
    val tempText: String = "",
    val currentText: String = ""
)

/**
 * Callbacks from the bubble to the service.
 */
interface BubbleListener {
    /** Bubble tapped: toggle bypass on/off. */
    fun onTap()

    /** "Hide for this session" pressed in the expanded panel. */
    fun onHideForSession()
}
