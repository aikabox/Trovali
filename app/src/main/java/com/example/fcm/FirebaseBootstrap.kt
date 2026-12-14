package com.example.fcm

import android.content.Context
import com.example.data.local.KeystoreCipherStore
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.SelfMembershipMode
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object FirebaseBootstrap {

    fun isFirebaseInitialized(context: Context): Boolean {
        return FirebaseApp.getApps(context).isNotEmpty()
    }

    @Synchronized
    fun ensureInitialized(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) {
            return true
        }
        val config = KeystoreCipherStore(context).loadFirebaseConfig() ?: return false
        return initializeWithConfig(context, config)
    }

    @Synchronized
    fun reinitializeWithConfig(context: Context, config: FirebaseClientConfig): Boolean {
        runCatching {
            FirebaseApp.getApps(context).toList().forEach { app ->
                app.delete()
            }
        }
        return initializeWithConfig(context, config)
    }

    @Synchronized
    fun clearRuntimeApps(context: Context) {
        runCatching {
            FirebaseApp.getApps(context).toList().forEach { app ->
                app.delete()
            }
        }
        runCatching {
            val bundled = FirebaseOptions.fromResource(context)
            if (bundled != null) {
                FirebaseApp.initializeApp(context.applicationContext, bundled)
            }
        }
    }

    private fun initializeWithConfig(context: Context, config: FirebaseClientConfig): Boolean {
        return runCatching {
            val options = FirebaseOptions.Builder()
                .setProjectId(config.projectId)
                .setApplicationId(config.applicationId)
                .setApiKey(config.apiKey)
                .setGcmSenderId(config.projectNumber)
                .build()
            FirebaseApp.initializeApp(context.applicationContext, options)
            true
        }.getOrDefault(false)
    }

    const val DEVICE_BROADCAST_TOPIC = "trovali_devices"

    suspend fun refreshAndPersistToken(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(ensureInitialized(context)) {
                "Configurazione Firebase mancante. Importa google-services.json nelle Impostazioni."
            }
            val token = FirebaseMessaging.getInstance().token.awaitResult()
            require(token.isNotBlank()) { "Token FCM ricevuto vuoto." }
            val prefs = LocalPreferencesDataStore(context)
            prefs.updateFcmToken(token)
            val mode = prefs.getSnapshot().selfMembershipMode
            syncTopicSubscription(context, mode)
            token
        }
    }

    suspend fun syncTopicSubscription(context: Context, mode: SelfMembershipMode): Boolean {
        return if (mode == SelfMembershipMode.GUEST_ONLY) {
            unsubscribeFromDeviceTopic(context)
        } else {
            subscribeToDeviceTopic(context)
        }
    }

    suspend fun subscribeToDeviceTopic(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!ensureInitialized(context)) return@runCatching false
            FirebaseMessaging.getInstance().subscribeToTopic(DEVICE_BROADCAST_TOPIC).awaitResult()
            true
        }.getOrDefault(false)
    }

    suspend fun unsubscribeFromDeviceTopic(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!ensureInitialized(context)) return@runCatching false
            FirebaseMessaging.getInstance().unsubscribeFromTopic(DEVICE_BROADCAST_TOPIC).awaitResult()
            true
        }.getOrDefault(false)
    }
}
