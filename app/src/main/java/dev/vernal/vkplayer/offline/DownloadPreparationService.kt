package dev.vernal.vkplayer.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.R
import dev.vernal.vkplayer.playerServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps user-requested URL preparation alive if they immediately leave the Activity. */
@UnstableApi
class DownloadPreparationService : Service() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
	override fun onCreate() {
		super.onCreate()
		getSystemService(NotificationManager::class.java).createNotificationChannel(
			NotificationChannel("music_downloads", getString(R.string.download_channel), NotificationManager.IMPORTANCE_LOW))
		val intent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		startForeground(41, NotificationCompat.Builder(this, "music_downloads")
			.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Подготовка загрузки")
			.setContentText("Получаем выбранные треки из VK").setContentIntent(intent)
			.setOngoing(true).setProgress(0, 0, true).build())
		scope.launch {
			playerServices.downloadQueue.state.map { !it.running }.distinctUntilChanged().collect { empty ->
				if (empty) stopSelf()
			}
		}
	}
	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
	override fun onBind(intent: Intent?): IBinder? = null
	override fun onTimeout(startId: Int, fgsType: Int) { playerServices.cancelPendingDownloads(); stopSelf() }
	override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
