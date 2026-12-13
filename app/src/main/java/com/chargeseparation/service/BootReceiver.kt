package com.chargeseparation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.chargeseparation.data.SettingsRepository
import com.chargeseparation.root.ChargeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * SAFETY: at boot always write the NORMAL value so the phone never wakes up in
 * bypass mode. If the master toggle was on, also revive the foreground service.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON" -> Unit
            else -> return
        }
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val settings = SettingsRepository.get(context)
                // SAFETY: restore NORMAL at boot.
                ChargeController.forceNormal(settings.getNodePath(), settings.getValueNormal())
                if (settings.isMasterEnabled()) {
                    ChargeService.start(context, ChargeService.ACTION_START)
                }
            } catch (t: Throwable) {
                // Nothing else we can do at boot.
            } finally {
                pendingResult.finish()
            }
        }
    }
}
