package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.example.fcm.FirebaseBootstrap
import org.osmdroid.config.Configuration
import java.io.File

class TrovaliApplication : Application() {

    companion object {
        const val LOCATION_CHANNEL_ID = "trovali_location_channel"
        const val NETWORK_CHANNEL_ID = "trovali_network_channel"
        const val UPDATE_CHANNEL_ID = "trovali_update_channel"
        const val PERMISSION_CHANNEL_ID = "trovali_permission_channel"
        const val REQUEST_LOG_CHANNEL_ID = "trovali_request_log_channel"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        configureOsmdroid()
        FirebaseBootstrap.ensureInitialized(this)
    }

    private fun createNotificationChannels() {
        val locationChannel = NotificationChannel(
            LOCATION_CHANNEL_ID,
            getString(R.string.location_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.location_channel_description)
            setShowBadge(false)
        }
        val networkChannel = NotificationChannel(
            NETWORK_CHANNEL_ID,
            getString(R.string.network_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.network_channel_description)
            setShowBadge(true)
        }
        val updateChannel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            getString(R.string.update_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.update_channel_description)
            setShowBadge(true)
        }
        val permissionChannel = NotificationChannel(
            PERMISSION_CHANNEL_ID,
            getString(R.string.permission_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.permission_channel_description)
            setShowBadge(true)
        }
        val requestLogChannel = NotificationChannel(
            REQUEST_LOG_CHANNEL_ID,
            getString(R.string.request_log_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.request_log_channel_description)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(locationChannel)
        manager.createNotificationChannel(networkChannel)
        manager.createNotificationChannel(updateChannel)
        manager.createNotificationChannel(permissionChannel)
        manager.createNotificationChannel(requestLogChannel)
    }

    private fun configureOsmdroid() {
        val osmConfig = Configuration.getInstance()
        osmConfig.userAgentValue = packageName
        val basePath = File(cacheDir, "osmdroid").apply { mkdirs() }
        val tileCache = File(basePath, "tiles").apply { mkdirs() }
        osmConfig.osmdroidBasePath = basePath
        osmConfig.osmdroidTileCache = tileCache
    }
}
