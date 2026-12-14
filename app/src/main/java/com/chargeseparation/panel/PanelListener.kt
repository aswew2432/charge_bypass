package com.chargeseparation.panel

/**
 * Callbacks from the swipe panel card to the service.
 */
interface PanelListener {
    /** Card tapped: toggle bypass on/off. */
    fun onTap()

    /** "Hide for this session" pressed on the card. */
    fun onHideForSession()
}
