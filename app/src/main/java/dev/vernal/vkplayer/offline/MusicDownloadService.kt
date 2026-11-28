package dev.vernal.vkplayer.offline

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.R
import dev.vernal.vkplayer.playerServices

@UnstableApi
class MusicDownloadService : DownloadService(40, 1000L, "music_downloads", R.string.download_channel, 0) {
	override fun getDownloadManager(): DownloadManager = playerServices.downloads.manager
	override fun getScheduler(): Scheduler = androidx.media3.exoplayer.scheduler.PlatformScheduler(this, 740)
	override fun onTimeout(startId: Int, fgsType: Int) { playerServices.downloads.pause(); stopSelf() }
	override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
		val intent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		return DownloadNotificationHelper(this, "music_downloads").buildProgressNotification(this,
			android.R.drawable.stat_sys_download, intent, "Музыка для прослушивания без интернета", downloads, notMetRequirements)
	}
}
