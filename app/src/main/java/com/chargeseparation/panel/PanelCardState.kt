package com.chargeseparation.panel

/**
 * Which top corner the handle sits in / which side the panel card slides in
 * from (Game Space style: swipe in from a top corner).
 */
enum class PanelEdge { LEFT, RIGHT }

/**
 * Which top corners show the handle.
 *  - [BOTH] (default): top-left and top-right corners.
 *  - [LEFT] / [RIGHT]: only that corner.
 */
enum class CornerSide { BOTH, LEFT, RIGHT }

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
