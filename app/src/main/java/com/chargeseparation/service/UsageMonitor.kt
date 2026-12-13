package com.chargeseparation.service

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Polls UsageStatsManager for the package currently in the foreground and
 * reports changes through [callback]. Requires the "Usage Access" permission.
 */
class UsageMonitor(
    context: Context,
    private val callback: (String?) -> Unit
) {
    private val usageStatsManager =
        context.applicationContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastReported: String? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.currentTimeMillis()
            try {
                val events = usageStatsManager.queryEvents(now - EVENT_WINDOW_MS, now)
                val event = UsageEvents.Event()
                var candidate: String? = null
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                        candidate = event.packageName
                    }
                }
                if (candidate == null) {
                    // No fresh events: fall back to the most recently used package.
                    val stats = usageStatsManager.queryUsageStats(
                        UsageStatsManager.INTERVAL_DAILY,
                        now - RECENT_WINDOW_MS,
                        now
                    )
                    candidate = stats?.maxByOrNull { it.lastTimeUsed }?.packageName
                }
                if (candidate != null && candidate != lastReported) {
                    lastReported = candidate
                    callback(candidate)
                }
            } catch (t: Throwable) {
                // Usage access revoked or OEM quirk: report nothing this round.
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(pollRunnable)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(pollRunnable)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 800L
        private const val EVENT_WINDOW_MS = 3_000L
        private const val RECENT_WINDOW_MS = 60_000L
    }
}
