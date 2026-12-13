package com.chargeseparation.bubble

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.chargeseparation.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns the overlay window for [BubbleView].
 *
 * The window uses FLAG_NOT_TOUCH_MODAL + FLAG_NOT_FOCUSABLE so it never blocks
 * touches outside its own area. All WindowManager work happens on the main
 * thread; the view is always removed in [hide]/[destroy] so it can never leak.
 */
class BubbleManager(
    context: Context,
    private val listener: BubbleListener
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val settings = SettingsRepository.get(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var bubbleView: BubbleView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentPackage: String? = null

    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartX = 0
    private var dragStartY = 0
    private var snapAnimator: ValueAnimator? = null

    private val viewCallbacks = object : BubbleView.Callbacks {
        override fun onTap() {
            listener.onTap()
        }

        override fun onLongPress() {
            // Panel expanded/collapsed: force the window to re-measure.
            val view = bubbleView ?: return
            val params = layoutParams ?: return
            try {
                windowManager.updateViewLayout(view, params)
            } catch (t: Throwable) {
                // window is gone; ignore
            }
        }

        override fun onDragStart(rawX: Float, rawY: Float) {
            snapAnimator?.cancel()
            dragStartRawX = rawX
            dragStartRawY = rawY
            dragStartX = layoutParams?.x ?: 0
            dragStartY = layoutParams?.y ?: 0
        }

        override fun onDrag(rawX: Float, rawY: Float) {
            val view = bubbleView ?: return
            val params = layoutParams ?: return
            params.x = dragStartX + (rawX - dragStartRawX).toInt()
            params.y = dragStartY + (rawY - dragStartRawY).toInt()
            try {
                windowManager.updateViewLayout(view, params)
            } catch (t: Throwable) {
                // window is gone; ignore
            }
        }

        override fun onDragEnd() {
            snapToEdgeAndSave()
        }

        override fun onHideRequested() {
            listener.onHideForSession()
        }
    }

    /** Show the bubble for [packageName] (position remembered per app in DataStore). */
    fun show(packageName: String, state: BubbleUiState) {
        mainHandler.post {
            if (bubbleView != null && currentPackage == packageName) {
                applyState(state)
                return@post
            }
            if (bubbleView != null) {
                removeViewLocked()
            }
            currentPackage = packageName

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            val view = BubbleView(appContext).apply {
                callbacks = viewCallbacks
            }
            bubbleView = view
            layoutParams = params

            scope.launch {
                if (bubbleView !== view) {
                    // Hidden or replaced while the position was loading.
                    return@launch
                }
                val saved = settings.getBubblePosition(packageName)
                if (bubbleView !== view) {
                    // Hidden or replaced while the DataStore read was suspended.
                    return@launch
                }
                val dm = appContext.resources.displayMetrics
                params.x = saved?.first ?: (dm.widthPixels - dp(48) - dp(12))
                params.y = saved?.second ?: (dm.heightPixels / 3)
                try {
                    windowManager.addView(view, params)
                    applyState(state)
                } catch (t: Throwable) {
                    if (bubbleView === view) {
                        bubbleView = null
                        layoutParams = null
                    }
                }
            }
        }
    }

    /** Refresh colors and panel text. */
    fun update(state: BubbleUiState) {
        mainHandler.post { applyState(state) }
    }

    /** Remove the bubble window immediately (used when the app closes, charger unplugs...). */
    fun hide() {
        mainHandler.post {
            removeViewLocked()
            currentPackage = null
        }
    }

    /** Called from the service's onDestroy. */
    fun destroy() {
        mainHandler.post {
            removeViewLocked()
            currentPackage = null
        }
        scope.cancel()
    }

    private fun applyState(state: BubbleUiState) {
        val view = bubbleView ?: return
        view.setIndicatorColor(
            when {
                state.safetyLockout -> BubbleView.COLOR_RED
                state.bypassActive -> BubbleView.COLOR_GREEN
                else -> BubbleView.COLOR_GREY
            }
        )
        view.setPanelInfo(state.batteryText, state.tempText, state.currentText)
    }

    private fun removeViewLocked() {
        snapAnimator?.cancel()
        snapAnimator = null
        val view = bubbleView ?: return
        bubbleView = null
        layoutParams = null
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

    /** Snap to the nearest horizontal edge (animated) and remember the position per app. */
    private fun snapToEdgeAndSave() {
        val view = bubbleView ?: return
        val params = layoutParams ?: return
        val dm = appContext.resources.displayMetrics
        val width = if (view.width > 0) view.width else dp(56)
        val height = if (view.height > 0) view.height else dp(56)

        val targetX = if (params.x + width / 2 < dm.widthPixels / 2) {
            dp(4)
        } else {
            dm.widthPixels - width - dp(4)
        }
        val targetY = params.y.coerceIn(dp(8), (dm.heightPixels - height - dp(8)).coerceAtLeast(dp(8)))
        params.y = targetY

        val animator = ValueAnimator.ofInt(params.x, targetX)
        animator.duration = 220
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { anim ->
            val lp = layoutParams ?: return@addUpdateListener
            lp.x = anim.animatedValue as Int
            val v = bubbleView ?: return@addUpdateListener
            try {
                windowManager.updateViewLayout(v, lp)
            } catch (t: Throwable) {
                // window is gone; ignore
            }
        }
        snapAnimator = animator
        animator.start()

        val pkg = currentPackage ?: return
        scope.launch {
            settings.setBubblePosition(pkg, targetX, targetY)
        }
    }

    private fun dp(value: Int): Int =
        (value * appContext.resources.displayMetrics.density + 0.5f).toInt()
}
