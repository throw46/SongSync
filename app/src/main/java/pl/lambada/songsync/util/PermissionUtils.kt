package pl.lambada.songsync.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * All files access is what lets SongSync scan every music folder and write `.lrc` files / embedded
 * tags next to the user's songs under scoped storage.
 *
 * On Android 11+ this is the special "All files access" switch; before that it is the legacy
 * read/write external storage runtime permission pair.
 */
fun Context.hasAllFilesAccess(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
    }
}

/** POST_NOTIFICATIONS only exists (and is only needed) on Android 13+. */
fun Context.hasPostNotificationsPermission(): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
}

/** Whether SongSync is enabled as a notification listener (used to detect the currently playing song). */
fun Context.hasNotificationListenerAccess(): Boolean {
    return NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
}
