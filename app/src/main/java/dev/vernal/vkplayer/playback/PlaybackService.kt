package dev.vernal.vkplayer.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dev.vernal.vkplayer.playerServices
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.vernal.vkplayer.MainActivity

@UnstableApi
class PlaybackService : MediaSessionService() {
	private var session: MediaSession? = null

	private val handler = Handler(Looper.getMainLooper())
	private val history get() = playerServices.playbackHistory
	private var owner: String? = null
	private var endedItem: String? = null
	private var queueChanged = false

	private val checkpoint = object : Runnable {
		override fun run() {
			val player = session?.player ?: return
			saveVideoPosition(player)
			if (player.isPlaying) handler.postDelayed(this, 5_000)
		}
	}

	private fun saveVideoPosition(player: Player) {
		val item = player.currentMediaItem ?: return
		history.savePosition(item, player.currentPosition, player.playbackState == Player.STATE_ENDED || endedItem == item.mediaId)
	}

	private val listener = object : Player.Listener {
		override fun onTimelineChanged(timeline: Timeline, reason: Int) {
			if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) queueChanged = true
		}

		override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
			val item = oldPosition.mediaItem ?: return
			if (item.mediaId != newPosition.mediaItem?.mediaId) {
				history.savePosition(item, oldPosition.positionMs, item.mediaId == endedItem)
			}
			endedItem = null
		}

		override fun onEvents(player: Player, events: Player.Events) {
			val item = player.currentMediaItem
			val account = playerServices.session.value.account?.id
			if (item == null) {
				if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
					owner?.let(history::clearSelection)
					owner = null
				}
			} else if (account != null && events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
					Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
				if (item.mediaMetadata.extras?.getString(PLAYBACK_ACCOUNT) == account || item.mediaId.startsWith("vk-audio:$account:")) {
					owner = account
					history.saveSelection(account, player, queueChanged)
				} else {
					owner?.let(history::clearSelection)
					owner = null
				}
			}
			queueChanged = false
			if (player.playbackState == Player.STATE_ENDED) endedItem = item?.mediaId
			if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
					Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
				handler.removeCallbacks(checkpoint)
				if (item?.mediaMetadata?.extras?.containsKey(VIDEO_PAGE) == true) checkpoint.run()
			}
		}
	}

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
		player.addListener(listener)
	}

	override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

	override fun onTaskRemoved(rootIntent: Intent?) {
		session?.player?.let { player ->
			saveVideoPosition(player)
			player.removeListener(listener)
			player.pause()
			player.stop()
			player.clearMediaItems()
			player.addListener(listener)
			owner = null
			endedItem = null
			handler.removeCallbacks(checkpoint)
		}
		stopSelf()
	}

	override fun onDestroy() {
		handler.removeCallbacks(checkpoint)
		session?.run {
			saveVideoPosition(player)
			player.removeListener(listener)
			player.release()
			release()
		}
		session = null
		WebStreamRegistry.clear()
		super.onDestroy()
	}
}
