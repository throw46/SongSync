package pl.lambada.songsync

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.ViewCompat
import androidx.navigation.compose.rememberNavController
import pl.lambada.songsync.data.UserSettingsController
import pl.lambada.songsync.data.remote.lyrics_providers.LyricsProviderService
import pl.lambada.songsync.ui.Navigator
import pl.lambada.songsync.ui.theme.SongSyncTheme
import pl.lambada.songsync.util.LyricsCache
import pl.lambada.songsync.util.dataStore
import java.io.File

/**
 * The main activity of the SongSync app.
 */
class MainActivity : ComponentActivity() {
    private val lyricsProviderService = LyricsProviderService()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // fixes weird system bars background upon app loading
        enableEdgeToEdge()

        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            view.setPadding(0, 0, 0, 0)
            insets
        }

        val dataStore = this.dataStore
        LyricsCache.init(this)
        val userSettingsController = UserSettingsController(dataStore)
        checkOrCreateDownloadSubFolder()
        createNotificationChannel()

        setContent {
            val navController = rememberNavController()
            val context = LocalContext.current

            LaunchedEffect(Unit) {
                context.cacheDir.deleteRecursively()
            }

            SongSyncTheme(pureBlack = userSettingsController.pureBlack) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Navigator(
                        navController = navController,
                        userSettingsController = userSettingsController,
                        lyricsProviderService = lyricsProviderService
                    )
                }
            }
        }
    }

    override fun onResume() {
        val notificationManager =
            getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(2) // "Done" notification
        super.onResume()
    }
}

private fun checkOrCreateDownloadSubFolder() {
    val downloadsDir = Environment.getExternalStoragePublicDirectory(
        Environment.DIRECTORY_DOWNLOADS
    )

    val songSyncDir = File(downloadsDir, "SongSync")

    if (!songSyncDir.exists()) songSyncDir.mkdir()
}

private fun Activity.createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channelId = getString(R.string.batch_download_lyrics)
        val channelName = getString(R.string.batch_download_lyrics)
        val channelDescription = getString(R.string.batch_download_lyrics)
        val importance = NotificationManager.IMPORTANCE_LOW
        val channel = NotificationChannel(channelId, channelName, importance)
        channel.description = channelDescription

        notificationManager.createNotificationChannel(channel)
    }
}
