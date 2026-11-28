package dev.vernal.vkplayer.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.vernal.vkplayer.MainActivity

@UnstableApi
class PlaybackService : MediaSessionService() {
	private var session: MediaSession? = null

	override fun onCreate() {
		super.onCreate()
		val player = ExoPlayer.Builder(this)
			.setMediaSourceFactory(VkMediaSourceFactory(this))
			.setAudioAttributes(AudioAttributes.Builder()
				.setUsage(C.USAGE_MEDIA)
				.setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
				.build(), true)
			.setHandleAudioBecomingNoisy(true)
			.setWakeMode(C.WAKE_MODE_NETWORK)
			.setSeekBackIncrementMs(10_000)
			.setSeekForwardIncrementMs(10_000)
			.build()
		val activity = PendingIntent.getActivity(this, 0,
			Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
		session = MediaSession.Builder(this, player)
			.setSessionActivity(activity)
			.setCallback(object : MediaSession.Callback {
				override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
					if (controller.packageName != packageName && !controller.isTrusted) {
						return MediaSession.ConnectionResult.reject()
					}
					val commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
					if (controller.packageName != packageName) {
						commands.remove(Player.COMMAND_SET_MEDIA_ITEM).remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
					}
					return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
						.setAvailablePlayerCommands(commands.build()).build()
				}
			})
			.build()
	}

	override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

	override fun onDestroy() {
		session?.run {
			player.release()
			release()
		}
		session = null
		WebStreamRegistry.clear()
		super.onDestroy()
	}
}
