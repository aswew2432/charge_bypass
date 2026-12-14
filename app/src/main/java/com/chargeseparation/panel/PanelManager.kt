package com.chargeseparation.panel

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Owns the swipe-panel overlay windows (Game Space style):
 *
 *  - one small visible side handle per enabled side
 *    (TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *    FLAG_LAYOUT_IN_SCREEN) - recreated when the screen rotates,
 *  - the status card window, which slides in from the swiped side (about
 *    200 ms), auto-hides after 3 s of no touch and is removed when hidden so
 *    it can never leak,
 *  - the change bubble: a small Game Space barrage-style bubble shown for
 *    about 2 s after an automatic bypass change (FLAG_NOT_TOUCHABLE, so it
 *    never takes touches away from the game).
 *
 * The card window is exactly card-sized with FLAG_NOT_TOUCH_MODAL so it never
 * blocks touches outside its own area, plus FLAG_WATCH_OUTSIDE_TOUCH so a tap
 * outside the card hides it. All WindowManager work happens on the main
 * thread; [destroy] removes every view.
 */
class PanelManager(
    context: Context,
    private val listener: PanelListener
) {

    /** Live configuration pushed by the service from the DataStore settings. */
    data class PanelConfig(
        val enabled: Boolean = true,
        val handleSizeDp: Int = 40,
        val handleSide: HandleSide = HandleSide.BOTH,
        val handlePositionPct: Int = 50,
        val bubbleEnabled: Boolean = true
    )

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var config = PanelConfig()
    private var latestState = PanelCardState()

    private var handlesWanted = false
    private val handleViews = ArrayList<SideHandleView>()

    private var panelView: PanelCardView? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var bubbleView: BubbleView? = null
    private val hideBubbleRunnable = Runnable { hideBubbleNow(animated = true) }

    @Volatile
    private var anyVisible = false

    private val hidePanelRunnable = Runnable { hidePanelNow(animated = true) }

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            // Re-create the handles on rotation; the open card follows the new
            // geometry next time it is swiped in.
            mainHandler.post {
                hidePanelNow(animated = false)
                hideBubbleNow(animated = false)
                if (handlesWanted) {
                    createHandles()
                }
            }
        }

        override fun onLowMemory() {
        }
    }

    private val cardCallbacks = object : PanelCardView.Callbacks {
        override fun onToggle() {
            vibrate()
            listener.onTap()
        }

        override fun onHideForSession() {
            hidePanelNow(animated = true)
            listener.onHideForSession()
        }

        override fun onSwipeBack() {
            hidePanelNow(animated = true)
        }

        override fun onOutsideTap() {
            hidePanelNow(animated = true)
        }

        override fun onTouchActivity() {
            scheduleAutoHide(INTERACTIVE_HIDE_MS)
        }
    }

    init {
        appContext.registerComponentCallbacks(componentCallbacks)
    }

    /** True while any handle or the card is on screen (drives the 2 s refresh). */
    fun isAnyOverlayVisible(): Boolean = anyVisible

    fun updateConfig(newConfig: PanelConfig) {
        mainHandler.post {
            config = newConfig
            if (handlesWanted) {
                createHandles()
            }
            panelView?.render(latestState)
        }
    }

    /** Push a fresh card state (colors/text are updated immediately). */
    fun update(state: PanelCardState) {
        mainHandler.post {
            latestState = state
            panelView?.render(state)
        }
    }

    /** Show/hide the side handles (session active). */
    fun setHandlesVisible(visible: Boolean) {
        mainHandler.post {
            handlesWanted = visible
            if (visible) {
                createHandles()
            } else {
                removeHandles()
            }
        }
    }

    /** Open the card from the side the user swiped in from. */
    fun openFromEdge(edge: PanelEdge) {
        mainHandler.post { showPanel(edge, state = latestState) }
    }

    /**
     * Briefly (~2 s) show the Game Space style bubble after an automatic
     * bypass change.
     */
    fun showBubble(state: PanelCardState) {
        mainHandler.post {
            if (!config.bubbleEnabled) return@post
            latestState = state
            showBubbleNow(state)
        }
    }

    /** Hide the card (animated). */
    fun hidePanel() {
        mainHandler.post { hidePanelNow(animated = true) }
    }

    /** Called from the service's onDestroy: remove every view. */
    fun destroy() {
        mainHandler.post {
            removeHandles()
            hidePanelNow(animated = false)
            hideBubbleNow(animated = false)
        }
        try {
            appContext.unregisterComponentCallbacks(componentCallbacks)
        } catch (t: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Side handles
    // ------------------------------------------------------------------

    private fun createHandles() {
        removeHandles()
        if (!handlesWanted || !config.enabled) return
        val bounds = screenBounds()
        val insets = cutoutInsets()
        val size = config.handleSizeDp.coerceIn(24, 64)
        val width = dp(size + 24) // comfortable swipe zone
        val height = dp(maxOf(size + 24, 52))
        val wantLeft =
            config.handleSide == HandleSide.BOTH || config.handleSide == HandleSide.LEFT
        val wantRight =
            config.handleSide == HandleSide.BOTH || config.handleSide == HandleSide.RIGHT
        // Handle position: how far down the side the handle sits (20..80 % of
        // the screen height, user adjustable; 50 = middle of the side).
        val y = bounds.top + (bounds.height() - height) *
            config.handlePositionPct.coerceIn(20, 80) / 100

        if (wantLeft) {
            addHandle(
                PanelEdge.LEFT,
                width = width,
                height = height,
                x = bounds.left + insets.left,
                y = y
            )
        }
        if (wantRight) {
            addHandle(
                PanelEdge.RIGHT,
                width = width,
                height = height,
                x = bounds.right - insets.right - width,
                y = y
            )
        }
        anyVisible = handleViews.isNotEmpty() || panelView != null
    }

    private fun addHandle(edge: PanelEdge, width: Int, height: Int, x: Int, y: Int) {
        val view = SideHandleView(appContext, edge, config.handleSizeDp.coerceIn(24, 64)) {
            openFromEdge(edge)
        }
        val params = overlayParams(width, height, x, y)
        try {
            windowManager.addView(view, params)
            handleViews.add(view)
        } catch (t: Throwable) {
            // Overlay permission gone; ignore.
        }
    }

    private fun overlayParams(width: Int, height: Int, x: Int, y: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    private fun removeHandles() {
        for (view in handleViews) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (t: Throwable) {
                try {
                    windowManager.removeView(view)
                } catch (t2: Throwable) {
                    // already detached
                }
            }
        }
        handleViews.clear()
        anyVisible = panelView != null
    }

    // ------------------------------------------------------------------
    // Status card
    // ------------------------------------------------------------------

    private fun showPanel(edge: PanelEdge, state: PanelCardState) {
        hidePanelNow(animated = false)
        val bounds = screenBounds()
        val insets = cutoutInsets()
        val cardW = dp(CARD_WIDTH_DP)
        val cardH = dp(CARD_HEIGHT_DP)

        val params = WindowManager.LayoutParams(
            cardW,
            cardH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            when (edge) {
                PanelEdge.LEFT -> {
                    x = bounds.left + insets.left + dp(8)
                    y = bounds.top + (bounds.height() - cardH) / 2
                }
                PanelEdge.RIGHT -> {
                    x = bounds.right - insets.right - cardW - dp(8)
                    y = bounds.top + (bounds.height() - cardH) / 2
                }
            }
        }

        val view = PanelCardView(appContext).apply {
            callbacks = cardCallbacks
            this.edge = edge
            render(state)
            // Start just outside the window bounds and slide in (~200 ms).
            translationX = when (edge) {
                PanelEdge.LEFT -> -(cardW + dp(16)).toFloat()
                PanelEdge.RIGHT -> (cardW + dp(16)).toFloat()
            }
        }
        panelView = view
        panelParams = params
        try {
            windowManager.addView(view, params)
            anyVisible = true
        } catch (t: Throwable) {
            panelView = null
            panelParams = null
            return
        }
        view.animate()
            .translationX(0f)
            .setDuration(SLIDE_IN_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
        scheduleAutoHide(INTERACTIVE_HIDE_MS)
    }

    private fun hidePanelNow(animated: Boolean) {
        mainHandler.removeCallbacks(hidePanelRunnable)
        val view = panelView ?: run {
            anyVisible = handleViews.isNotEmpty()
            return
        }
        panelView = null
        panelParams = null
        anyVisible = handleViews.isNotEmpty()
        if (!animated) {
            try {
                view.release()
                windowManager.removeViewImmediate(view)
            } catch (t: Throwable) {
                try {
                    windowManager.removeView(view)
                } catch (t2: Throwable) {
                    // already detached
                }
            }
            return
        }
        // Slide back out, then remove the view.
        val offX = when (view.edge) {
            PanelEdge.LEFT -> -(view.width + dp(16)).toFloat()
            PanelEdge.RIGHT -> (view.width + dp(16)).toFloat()
        }
        view.animate()
            .translationX(offX)
            .alpha(0f)
            .setDuration(SLIDE_OUT_MS)
            .withEndAction {
                try {
                    view.release()
                    windowManager.removeViewImmediate(view)
                } catch (t: Throwable) {
                    try {
                        windowManager.removeView(view)
                    } catch (t2: Throwable) {
                        // already detached
                    }
                }
            }
            .start()
    }

    private fun scheduleAutoHide(delayMs: Long) {
        mainHandler.removeCallbacks(hidePanelRunnable)
        mainHandler.postDelayed(hidePanelRunnable, delayMs)
    }

    // ------------------------------------------------------------------
    // Change bubble (Game Space barrage style)
    // ------------------------------------------------------------------

    private fun showBubbleNow(state: PanelCardState) {
        hideBubbleNow(animated = false)
        val bounds = screenBounds()
        val insets = cutoutInsets()
        val view = BubbleView(appContext).apply {
            render(state)
            alpha = 0f
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = bounds.top + insets.top + dp(12)
        }
        bubbleView = view
        try {
            windowManager.addView(view, params)
        } catch (t: Throwable) {
            bubbleView = null
            return
        }
        view.animate().alpha(1f).setDuration(BUBBLE_FADE_IN_MS).start()
        mainHandler.removeCallbacks(hideBubbleRunnable)
        mainHandler.postDelayed(hideBubbleRunnable, BUBBLE_HIDE_MS)
    }

    private fun hideBubbleNow(animated: Boolean) {
        mainHandler.removeCallbacks(hideBubbleRunnable)
        val view = bubbleView ?: return
        bubbleView = null
        if (!animated) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (t: Throwable) {
                try {
                    windowManager.removeView(view)
                } catch (t2: Throwable) {
                    // already detached
                }
            }
            return
        }
        view.animate()
            .alpha(0f)
            .setDuration(BUBBLE_FADE_OUT_MS)
            .withEndAction {
                try {
                    windowManager.removeViewImmediate(view)
                } catch (t: Throwable) {
                    try {
                        windowManager.removeView(view)
                    } catch (t2: Throwable) {
                        // already detached
                    }
                }
            }
            .start()
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun vibrate() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                appContext.getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(
                VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } catch (t: Throwable) {
            // No vibrator / no permission: skip.
        }
    }

    private fun screenBounds(): Rect {
        return if (Build.VERSION.SDK_INT >= 30) {
            windowManager.maximumWindowMetrics.bounds
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    /** Safe insets of display cutouts (notch / punch hole), per edge. */
    private fun cutoutInsets(): Rect {
        val cutout = if (Build.VERSION.SDK_INT >= 30) {
            windowManager.maximumWindowMetrics.windowInsets.displayCutout
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.cutout
        }
        return Rect(
            cutout?.safeInsetLeft ?: 0,
            cutout?.safeInsetTop ?: 0,
            cutout?.safeInsetRight ?: 0,
            cutout?.safeInsetBottom ?: 0
        )
    }

    private fun dp(value: Int): Int =
        (value * appContext.resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val CARD_WIDTH_DP = 220
        private const val CARD_HEIGHT_DP = 72
        private const val SLIDE_IN_MS = 200L
        private const val SLIDE_OUT_MS = 150L
        private const val INTERACTIVE_HIDE_MS = 3_000L
        private const val BUBBLE_HIDE_MS = 2_000L
        private const val BUBBLE_FADE_IN_MS = 150L
        private const val BUBBLE_FADE_OUT_MS = 300L
    }
}
