package com.chargeseparation.panel

/**
 * Which screen side the handle sits on / which side the panel card slides in
 * from (Game Space style: swipe inward from the side).
 */
enum class PanelEdge { LEFT, RIGHT }

/**
 * Which side(s) show the handle.
 *  - [BOTH] (default): left and right edges.
 *  - [LEFT] / [RIGHT]: only that side.
 */
enum class HandleSide { BOTH, LEFT, RIGHT }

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
