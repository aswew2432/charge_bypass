package com.chargeseparation

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.topjohnwu.superuser.Shell

class ChargeSeparationApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Configure libsu BEFORE the main shell is created.
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setTimeout(10)
        )
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "charge_service"
        lateinit var instance: ChargeSeparationApp
            private set
    }
}
