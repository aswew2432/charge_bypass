package com.chargeseparation.panel

/**
 * Which screen edge the panel card slides in from.
 */
enum class PanelEdge { TOP, LEFT, RIGHT }

/**
 * Where the swipe strips are placed.
 *  - [AUTO]        : Top only in portrait, Top + sides in landscape (default).
 *  - [TOP_ONLY]    : only the top-edge strip.
 *  - [TOP_AND_SIDES]: top strip plus left/right edge strips.
 */
enum class SwipeArea { AUTO, TOP_ONLY, TOP_AND_SIDES }

/**
 * State of the swipe-panel status card.
 *
 * [active] combines the requested state with the real hardware state
 * (status "Not charging" while a charger is online), so the card never shows
 * ON while charging has not actually stopped.
 */
data class PanelCardState(
    val active: Boolean = false,
    val batteryText: String = "",
    val tempText: String = "",
    val currentText: String = "",
    /** "Battery low" / "Too hot" while a safety limit forces normal charging. */
    val safetyReason: String? = null
)
