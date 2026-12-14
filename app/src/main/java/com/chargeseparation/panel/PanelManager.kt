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
 * Owns the swipe-panel overlay windows:
 *
 *  - one thin transparent trigger strip per enabled screen edge
 *    (TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
 *    FLAG_LAYOUT_IN_SCREEN) - recreated when the screen rotates,
 *  - the status card window, which slides in from the swiped edge (about
 *    200 ms), auto-hides after 3 s of no touch (2 s in banner mode) and is
 *    removed when hidden so it can never leak.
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
        val stripThicknessDp: Int = 16,
        val swipeArea: SwipeArea = SwipeArea.AUTO,
        val bannerEnabled: Boolean = true
    )

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var config = PanelConfig()
    private var latestState = PanelCardState()

    private var stripsWanted = false
    private val stripViews = ArrayList<TriggerStripView>()

    private var panelView: PanelCardView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelBanner = false

    @Volatile
    private var anyVisible = false

    private val hidePanelRunnable = Runnable { hidePanelNow(animated = true) }

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            // Re-create the strips on rotation; the open card follows the new
            // geometry next time it is swiped in.
            mainHandler.post {
                hidePanelNow(animated = false)
                if (stripsWanted) {
                    createStrips()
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
            if (!panelBanner) {
                scheduleAutoHide(INTERACTIVE_HIDE_MS)
            }
        }
    }

    init {
        appContext.registerComponentCallbacks(componentCallbacks)
    }

    /** True while any strip or the card is on screen (drives the 2 s refresh). */
    fun isAnyOverlayVisible(): Boolean = anyVisible

    fun updateConfig(newConfig: PanelConfig) {
        mainHandler.post {
            config = newConfig
            if (stripsWanted) {
                createStrips()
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

    /** Show/hide the trigger strips (session active). */
    fun setStripsVisible(visible: Boolean) {
        mainHandler.post {
            stripsWanted = visible
            if (visible) {
                createStrips()
            } else {
                removeStrips()
            }
        }
    }

    /** Open the card from the edge the user swiped in from. */
    fun openFromEdge(edge: PanelEdge) {
        mainHandler.post { showPanel(edge, banner = false, state = latestState) }
    }

    /** Briefly (2 s) show the same card after an automatic bypass change. */
    fun showBanner(state: PanelCardState) {
        mainHandler.post {
            if (!config.bannerEnabled) return@post
            latestState = state
            showPanel(PanelEdge.TOP, banner = true, state = state)
        }
    }

    /** Hide the card (animated). */
    fun hidePanel() {
        mainHandler.post { hidePanelNow(animated = true) }
    }

    /** Called from the service's onDestroy: remove every view. */
    fun destroy() {
        mainHandler.post {
            removeStrips()
            hidePanelNow(animated = false)
        }
        try {
            appContext.unregisterComponentCallbacks(componentCallbacks)
        } catch (t: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Trigger strips
    // ------------------------------------------------------------------

    private fun createStrips() {
        removeStrips()
        if (!stripsWanted || !config.enabled) return
        val bounds = screenBounds()
        val insets = cutoutInsets()
        val landscape =
            appContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val thickness = dp(config.stripThicknessDp.coerceIn(8, 32))
        val sides = when (config.swipeArea) {
            SwipeArea.TOP_ONLY -> false
            SwipeArea.TOP_AND_SIDES -> true
            SwipeArea.AUTO -> landscape
        }

        // Top edge: middle 60% of the width in portrait, middle 40% in
        // landscape (never the corners), placed below any display cutout.
        val topWidth =
            ((if (landscape) 0.40f else 0.60f) * bounds.width()).toInt()
        addStrip(
            PanelEdge.TOP,
            width = topWidth,
            height = thickness,
            x = bounds.left + (bounds.width() - topWidth) / 2,
            y = bounds.top + insets.top
        )

        if (sides) {
            // Left/right edge strips: 16 dp thick, middle 40% of the height.
            val sideHeight = (0.40f * bounds.height()).toInt()
            val sideY = bounds.top + (bounds.height() - sideHeight) / 2
            addStrip(
                PanelEdge.LEFT,
                width = thickness,
                height = sideHeight,
                x = bounds.left + insets.left,
                y = sideY
            )
            addStrip(
                PanelEdge.RIGHT,
                width = thickness,
                height = sideHeight,
                x = bounds.right - insets.right - thickness,
                y = sideY
            )
        }
        anyVisible = stripViews.isNotEmpty() || panelView != null
    }

    private fun addStrip(edge: PanelEdge, width: Int, height: Int, x: Int, y: Int) {
        val view = TriggerStripView(appContext, edge) {
            openFromEdge(edge)
        }
        val params = stripParams(width, height, x, y)
        try {
            windowManager.addView(view, params)
            stripViews.add(view)
        } catch (t: Throwable) {
            // Overlay permission gone; ignore.
        }
    }

    private fun stripParams(width: Int, height: Int, x: Int, y: Int): WindowManager.LayoutParams =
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

    private fun removeStrips() {
        for (view in stripViews) {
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
        stripViews.clear()
        anyVisible = panelView != null
    }

    // ------------------------------------------------------------------
    // Status card
    // ------------------------------------------------------------------

    private fun showPanel(edge: PanelEdge, banner: Boolean, state: PanelCardState) {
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
                PanelEdge.TOP -> {
                    x = bounds.left + (bounds.width() - cardW) / 2
                    y = bounds.top + insets.top + dp(8)
                }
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
            when (edge) {
                PanelEdge.TOP -> translationY = -(cardH + dp(16)).toFloat()
                PanelEdge.LEFT -> translationX = -(cardW + dp(16)).toFloat()
                PanelEdge.RIGHT -> translationX = (cardW + dp(16)).toFloat()
            }
        }
        panelView = view
        panelParams = params
        panelBanner = banner
        try {
            windowManager.addView(view, params)
            anyVisible = true
        } catch (t: Throwable) {
            panelView = null
            panelParams = null
            return
        }
        val targetX = 0f
        val targetY = 0f
        view.animate()
            .translationX(targetX)
            .translationY(targetY)
            .setDuration(SLIDE_IN_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
        scheduleAutoHide(if (banner) BANNER_HIDE_MS else INTERACTIVE_HIDE_MS)
    }

    private fun hidePanelNow(animated: Boolean) {
        mainHandler.removeCallbacks(hidePanelRunnable)
        val view = panelView ?: run {
            anyVisible = stripViews.isNotEmpty()
            return
        }
        panelView = null
        panelParams = null
        panelBanner = false
        anyVisible = stripViews.isNotEmpty()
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
        val edge = view.edge
        val offX = when (edge) {
            PanelEdge.LEFT -> -(view.width + dp(16)).toFloat()
            PanelEdge.RIGHT -> (view.width + dp(16)).toFloat()
            else -> 0f
        }
        val offY = when (edge) {
            PanelEdge.TOP -> -(view.height + dp(16)).toFloat()
            else -> 0f
        }
        view.animate()
            .translationX(offX)
            .translationY(offY)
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
        private const val BANNER_HIDE_MS = 2_000L
    }
}
