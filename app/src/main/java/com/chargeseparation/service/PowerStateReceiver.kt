package com.chargeseparation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Manifest receiver for ACTION_POWER_CONNECTED / ACTION_POWER_DISCONNECTED.
 * The service also registers a dynamic copy of these actions while it runs;
 * this copy covers the case where the service is not currently alive.
 */
class PowerStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> ChargeService.onPowerEvent(context, true)
            Intent.ACTION_POWER_DISCONNECTED -> ChargeService.onPowerEvent(context, false)
        }
    }
}
