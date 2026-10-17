package app.pentastic.notification

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

actual class PermissionHandler(
    private val context: Context,
    private val permissionLauncher: ((Boolean) -> Unit) -> Unit
) {
    actual fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true // Permission not required before Android 13
        }
    }

    actual fun hasExactAlarmPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.canScheduleExactAlarms()
        } else {
            true // Permission not required before Android 12
        }
    }

    actual fun hasAllReminderPermissions(): Boolean {
        return hasNotificationPermission() && hasExactAlarmPermission()
    }

    actual fun requestNotificationPermission(onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher(onResult)
        } else {
            onResult(true) // Permission not required before Android 13
        }
    }

    actual fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    actual fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.fromParts("package", context.packageName, null)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }

    actual fun launchScreensaver() {
        val intent = Intent().apply {
            setClassName(context.packageName, "com.cmt.copymethat.ScreensaverActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    actual fun getScreensaverFolderPath(): String {
        val prefs = context.getSharedPreferences("screensaver_prefs", Context.MODE_PRIVATE)
        return prefs.getString("screensaver_folder_path", context.getExternalFilesDir(null)?.absolutePath ?: context.filesDir.absolutePath) ?: ""
    }

    actual fun setScreensaverFolderPath(path: String) {
        val prefs = context.getSharedPreferences("screensaver_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("screensaver_folder_path", path).apply()
    }
}
