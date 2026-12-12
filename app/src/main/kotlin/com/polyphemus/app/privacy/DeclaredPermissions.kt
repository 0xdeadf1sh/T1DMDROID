package com.polyphemus.app.privacy

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.polyphemus.app.service.BackgroundControls
import com.polyphemus.feature.settings.PermissionRow

/** The merged manifest's permissions, libraries' included, in declaration order. */
object DeclaredPermissions {

    fun read(context: Context): List<PermissionRow> {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val names = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags
        return names.mapIndexed { i, name ->
            val flagged = flags != null && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            PermissionRow(name, specialAccess(context, name) ?: flagged)
        }
    }

    /** Special access the install-time flag misreports: it says granted while the toggle is off. */
    private fun specialAccess(context: Context, name: String): Boolean? = when (name) {
        Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS -> BackgroundControls.batteryUnrestricted(context)
        Manifest.permission.ACCESS_NOTIFICATION_POLICY ->
            context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        Manifest.permission.SCHEDULE_EXACT_ALARM, Manifest.permission.USE_EXACT_ALARM ->
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        Manifest.permission.POST_NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        Manifest.permission.USE_FULL_SCREEN_INTENT ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            } else {
                null
            }
        else -> null
    }
}
