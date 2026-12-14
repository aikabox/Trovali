package com.example.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.PackageManagerCompat
import androidx.core.content.UnusedAppRestrictionsConstants
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

enum class RequiredPermissionType(val shortLabel: String) {
    FINE_LOCATION("Posizione precisa (GPS)"),
    BACKGROUND_LOCATION("Posizione in background"),
    NOTIFICATIONS("Notifiche"),
    BATTERY_UNRESTRICTED("Batteria senza restrizioni"),
    UNUSED_APP_EXEMPT("Nessuna pausa se inutilizzata")
}

data class RequiredPermissionsStatus(
    val fineLocation: Boolean,
    val backgroundLocation: Boolean,
    val notifications: Boolean,
    val batteryUnrestricted: Boolean,
    val unusedAppRestrictionsDisabled: Boolean = true
) {
    val totalCount: Int
        get() = 5

    val grantedCount: Int
        get() = listOf(
            fineLocation,
            backgroundLocation,
            notifications,
            batteryUnrestricted,
            unusedAppRestrictionsDisabled
        ).count { it }

    val allGranted: Boolean
        get() = fineLocation &&
            backgroundLocation &&
            notifications &&
            batteryUnrestricted &&
            unusedAppRestrictionsDisabled

    val missingPermissions: List<RequiredPermissionType>
        get() = buildList {
            if (!fineLocation) add(RequiredPermissionType.FINE_LOCATION)
            if (!backgroundLocation) add(RequiredPermissionType.BACKGROUND_LOCATION)
            if (!notifications) add(RequiredPermissionType.NOTIFICATIONS)
            if (!batteryUnrestricted) add(RequiredPermissionType.BATTERY_UNRESTRICTED)
            if (!unusedAppRestrictionsDisabled) add(RequiredPermissionType.UNUSED_APP_EXEMPT)
        }

    val nextMissing: RequiredPermissionType?
        get() = missingPermissions.firstOrNull()
}

object PermissionChecker {

    const val DAILY_ALERT_COOLDOWN_MS: Long = 24L * 60L * 60L * 1000L

    fun checkRequiredPermissionsSync(context: Context): RequiredPermissionsStatus {
        fun has(permission: String): Boolean =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        val fine = has(Manifest.permission.ACCESS_FINE_LOCATION)
        val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            true
        }
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            has(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        val unusedExempt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { context.packageManager.isAutoRevokeWhitelisted }.getOrDefault(true)
        } else {
            true
        }

        return RequiredPermissionsStatus(
            fineLocation = fine,
            backgroundLocation = background,
            notifications = notifications,
            batteryUnrestricted = batteryUnrestricted,
            unusedAppRestrictionsDisabled = unusedExempt
        )
    }

    suspend fun checkAllRequiredPermissions(context: Context): RequiredPermissionsStatus {
        val syncStatus = checkRequiredPermissionsSync(context)
        val unusedExempt = checkUnusedAppRestrictionsDisabled(context)
        return syncStatus.copy(unusedAppRestrictionsDisabled = unusedExempt)
    }

    suspend fun checkUnusedAppRestrictionsDisabled(context: Context): Boolean {
        val statusCode = withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine<Int?> { continuation ->
                val future = runCatching {
                    PackageManagerCompat.getUnusedAppRestrictionsStatus(context)
                }.getOrNull()
                if (future == null) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                future.addListener(
                    {
                        val value = runCatching { future.get() }.getOrNull()
                        if (continuation.isActive) continuation.resume(value)
                    },
                    ContextCompat.getMainExecutor(context)
                )
            }
        }
        return when (statusCode) {
            UnusedAppRestrictionsConstants.DISABLED,
            UnusedAppRestrictionsConstants.FEATURE_NOT_AVAILABLE -> true

            UnusedAppRestrictionsConstants.API_30_BACKPORT,
            UnusedAppRestrictionsConstants.API_30,
            UnusedAppRestrictionsConstants.API_31 -> false

            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { context.packageManager.isAutoRevokeWhitelisted }.getOrDefault(true)
                } else {
                    true
                }
            }
        }
    }

    fun createManageUnusedAppRestrictionsIntent(context: Context): Intent {
        return runCatching {
            IntentCompat.createManageUnusedAppRestrictionsIntent(context, context.packageName)
        }.getOrElse {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
        }
    }

    fun hasCameraPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun shouldSendDailyPermissionAlert(
        status: RequiredPermissionsStatus,
        lastAlertAtMillis: Long,
        nowMillis: Long,
        cooldownMs: Long = DAILY_ALERT_COOLDOWN_MS
    ): Boolean {
        if (status.allGranted || !status.notifications) return false
        if (lastAlertAtMillis <= 0L) return true
        val elapsed = nowMillis - lastAlertAtMillis
        return elapsed < 0L || elapsed >= cooldownMs
    }

    fun formatMissingPermissionsSummary(status: RequiredPermissionsStatus): String {
        val missing = status.missingPermissions
        if (missing.isEmpty()) return ""
        return missing.joinToString(", ") { it.shortLabel }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimization(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { openAppDetailsSettings(context) }
    }
}
