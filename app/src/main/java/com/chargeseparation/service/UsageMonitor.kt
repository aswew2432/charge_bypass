package com.chargeseparation.service

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputMethodManager

/**
 * Foreground-app detector built as a small state machine over UsageEvents.
 *
 * - Polls every 500 ms and queries the events since the PREVIOUS poll (minus a
 *   1 s overlap), never a sliding window. The old queryUsageStats /
 *   lastTimeUsed fallback is gone completely - lastTimeUsed is not the
 *   foreground app.
 * - ACTIVITY_RESUMED (== MOVE_TO_FOREGROUND) sets the persistent
 *   [currentForeground].
 * - ACTIVITY_PAUSED (== MOVE_TO_BACKGROUND) / ACTIVITY_STOPPED of the current
 *   package clears it only when no other package was resumed after it: a
 *   pending clear is dropped when any other package resumes (also from an
 *   ignored package such as this app itself), which keeps the session alive
 *   while the user is inside this app.
 * - On start the last 10 minutes of events are replayed to find the current
 *   app.
 * - Ignored packages (never a foreground change): com.android.systemui, every
 *   enabled input method, this app's own package - and any package that only
 *   shows overlays, which never produces ACTIVITY_RESUMED events at all.
 * - [callback] fires only when the foreground package really changes.
 */
class UsageMonitor(
    context: Context,
    private val callback: (String?) -> Unit
) {
    private val appContext = context.applicationContext
    private val usageStatsManager =
        appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val inputMethodManager =
        appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    /** Persistent foreground state (survives poll cycles). */
    private var currentForeground: String? = null
    /** Timestamp of the previous poll; the next query starts there minus 1 s. */
    private var lastQueryTime = 0L
    private var lastReported: String? = null

    // Clear bookkeeping: a PAUSE/STOP of the current package sets pendingClear;
    // any resume of ANOTHER package drops it again (and blocks the clear while
    // that other package holds the surface).
    private var pendingClear = false
    private var foreignResume = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.currentTimeMillis()
            try {
                val begin = if (lastQueryTime == 0L) {
                    now - REPLAY_WINDOW_MS
                } else {
                    lastQueryTime - OVERLAP_MS
                }
                val events = usageStatsManager.queryEvents(begin, now)
                if (events != null) {
                    applyEvents(events)
                    lastQueryTime = now
                }
                // On failure lastQueryTime is kept, so nothing is skipped.
            } catch (t: Throwable) {
                // Usage access revoked or OEM quirk: report nothing this round.
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        lastQueryTime = 0L
        handler.post(pollRunnable)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(pollRunnable)
    }

    /** Applies one batch of events to the state machine. */
    private fun applyEvents(events: UsageEvents) {
        val ignore = buildIgnoreSet()
        val collected = ArrayList<Triple<Long, Int, String>>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            collected.add(Triple(event.timeStamp, event.eventType, pkg))
        }

        for ((_, type, pkg) in collected) {
            when (type) {
                EVENT_RESUMED -> {
                    // Something came to the front: drop a pending clear.
                    pendingClear = false
                    when {
                        pkg == currentForeground -> {
                            // The current package took the surface again.
                            foreignResume = false
                        }
                        pkg in ignore -> {
                            // Never a foreground change, but another package
                            // did resume after the current one (e.g. this app).
                            if (currentForeground != null) foreignResume = true
                        }
                        else -> {
                            currentForeground = pkg
                            foreignResume = false
                        }
                    }
                }
                EVENT_PAUSED, EVENT_STOPPED -> {
                    if (pkg == currentForeground) {
                        pendingClear = true
                    }
                }
                // Everything else (window/overlay state changes, ...) is
                // ignored: a package that only shows overlays never becomes
                // the foreground app.
            }
        }

        if (pendingClear && !foreignResume) {
            currentForeground = null
            pendingClear = false
            foreignResume = false
        }

        if (currentForeground != lastReported) {
            lastReported = currentForeground
            callback(currentForeground)
        }
    }

    /** systemui, the enabled input methods and this app itself never count. */
    private fun buildIgnoreSet(): Set<String> {
        val ignore = HashSet<String>()
        ignore.add("com.android.systemui")
        ignore.add(appContext.packageName)
        try {
            inputMethodManager.enabledInputMethodList.forEach { ignore.add(it.packageName) }
        } catch (t: Throwable) {
            // No input method service: nothing more to ignore.
        }
        return ignore
    }

    companion object {
        private const val POLL_INTERVAL_MS = 500L
        private const val OVERLAP_MS = 1_000L
        private const val REPLAY_WINDOW_MS = 10 * 60 * 1000L

        // MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND are the historical names of
        // ACTIVITY_RESUMED / ACTIVITY_PAUSED (same constant values).
        private val EVENT_RESUMED = UsageEvents.Event.ACTIVITY_RESUMED
        private val EVENT_PAUSED = UsageEvents.Event.ACTIVITY_PAUSED
        private val EVENT_STOPPED = UsageEvents.Event.ACTIVITY_STOPPED
    }
}
