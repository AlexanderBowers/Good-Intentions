package com.example.goodintentions.utils

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.goodintentions.BuildConfig

/**
 * File: app/src/main/java/com/example/goodintentions/utils/PermissionManager.kt
 *
 * Debug builds: hasUsageStatsPermission() checks devUsageGranted first.
 * This flag starts false on every process launch, so each new run (deploy/reset)
 * requires stepping through the onboarding usage-access page.
 *
 * OnboardingActivity sets devUsageGranted = true when it advances past page 1.
 * MainActivity reset button sets devUsageGranted = false before restarting.
 *
 * Only applies on an emulator (which pre-grants usage access). On a real device the
 * real AppOps state is always used, so the service starts normally after a reinstall.
 *
 * Release builds: devUsageGranted is ignored; only real OS state matters.
 */
class PermissionManager(private val context: Context) {

    companion object {
        const val REQUEST_LOCATION     = 101
        const val REQUEST_BACKGROUND   = 102
        const val REQUEST_NOTIFICATION = 103

        /**
         * Debug-only simulated permission state.
         * Defaults to false — every process start is treated as factory fresh.
         * Set to true in OnboardingActivity after the user steps through the usage page.
         * Set to false in the DEV reset button before relaunching onboarding.
         */
        var devUsageGranted: Boolean = false

        /** True on the Android Studio emulator, where usage access comes pre-granted. */
        val isEmulator: Boolean by lazy {
            Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.contains("emulator") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.PRODUCT.contains("sdk")
        }
    }

    // ─── Usage Stats ──────────────────────────────────────────────────────────

    fun hasUsageStatsPermission(): Boolean {
        if (BuildConfig.DEBUG && isEmulator && !devUsageGranted) return false

        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                context.applicationInfo.uid,
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                context.applicationInfo.uid,
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun requestUsageStatsPermission(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
            )
        } catch (e: Exception) {
            activity.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    // ─── Location ─────────────────────────────────────────────────────────────

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasLocationPermission()
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun requestLocationPermission(activity: Activity) {
        if (!hasLocationPermission()) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQUEST_LOCATION
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !hasBackgroundLocationPermission()) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                REQUEST_BACKGROUND
            )
        }
    }

    // ─── Notifications ────────────────────────────────────────────────────────

    fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun requestNotificationPermission(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION
            )
        }
    }

    // ─── Overlay ──────────────────────────────────────────────────────────────

    fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(context)

    fun requestOverlayPermission(activity: Activity) {
        activity.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", context.packageName, null)
            )
        )
    }
}