package dev.vernal.vkplayer.playback

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.vernal.vkplayer.PlayerServices
import dev.vernal.vkplayer.video.VkWebVideoParser
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray

internal const val VIDEO_PAGE = "videoPage"
internal const val PLAYBACK_ACCOUNT = "playbackAccount"
internal const val PLAYLIST = "playlist"
internal const val VIDEO_DURATION = "videoDuration"

private val videoPath = Regex("""^/(?:clip|video)(-?\d+_\d+)(?:/.*)?$""")

/** Stable identity shared by catalog, clip, web search and embed links. */
internal fun videoKey(page: String): String? {
	if (!isTrustedVkWebsiteUrl(page)) return null
	val url = page.toHttpUrlOrNull() ?: return null
	if (url.encodedPath == "/video_ext.php") {
		val owner = url.queryParameter("oid")?.toLongOrNull() ?: return null
		val id = url.queryParameter("id")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
		return "${owner}_$id"
	}
	val normalized = VkWebVideoParser.normalizeVideoPageUrl(page)?.toHttpUrlOrNull() ?: return null
	val path = normalized.queryParameter("z")?.let { "/$it" } ?: normalized.encodedPath
	return videoPath.matchEntire(path)?.groupValues?.get(1)
}

internal data class RestoredPlayback(
	val items: List<MediaItem>, val index: Int, val position: Long,
	val video: Boolean = false, val playlist: String? = null,
	val repeat: Int = Player.REPEAT_MODE_OFF, val shuffle: Boolean = false,
)

@UnstableApi
internal class PlaybackHistory(private val context: Context) {
	private fun selection(account: String) = context.getSharedPreferences("playback-$account", Context.MODE_PRIVATE)
	private fun progress(account: String) = context.getSharedPreferences("video-progress-$account", Context.MODE_PRIVATE)

	fun videoPosition(account: String, page: String): Long? {
		val key = videoKey(page) ?: return null
		return progress(account).getLong(key, -1).takeIf { it >= 0 }
	}

	fun savePosition(item: MediaItem, position: Long, ended: Boolean = false) {
		val extras = item.mediaMetadata.extras ?: return
		val account = extras.getString(PLAYBACK_ACCOUNT) ?: return
		val key = extras.getString(VIDEO_PAGE)?.let(::videoKey) ?: return
		progress(account).edit().putLong(key, if (ended) 0 else position.coerceAtLeast(0)).apply()
	}

	fun saveSelection(account: String, player: Player, queueChanged: Boolean) {
		val item = player.currentMediaItem ?: return clearSelection(account)
		val metadata = item.mediaMetadata
		val extras = metadata.extras
		val page = extras?.getString(VIDEO_PAGE)
		val prefs = selection(account)
		val edit = prefs.edit()
		if (page != null && extras.getString(PLAYBACK_ACCOUNT) == account) {
			edit.clear().putString("page", page).putString("title", metadata.title?.toString())
				.putString("artist", metadata.artist?.toString())
				.putLong("duration", player.duration.takeIf { it > 0 } ?: extras.getLong(VIDEO_DURATION))
		} else if (item.mediaId.startsWith("vk-audio:$account:")) {
			if (queueChanged || !prefs.contains("queue")) {
				val queue = JSONArray()
				for (i in 0 until player.mediaItemCount) {
					val id = player.getMediaItemAt(i).mediaId
					if (id.startsWith("vk-audio:$account:")) queue.put(id.substringAfterLast(':'))
				}
				edit.clear().putString("queue", queue.toString())
			}
			edit.putString("current", item.mediaId.substringAfterLast(':'))
				.putString(PLAYLIST, extras?.getString(PLAYLIST))
				.putInt("repeat", player.repeatMode).putBoolean("shuffle", player.shuffleModeEnabled)
		}
		edit.apply()
	}

	fun clearSelection(account: String) = selection(account).edit().clear().apply()

	/** Called on IO. Only durable metadata is needed to show the paused mini-player. */
	fun restore(account: String, services: PlayerServices): RestoredPlayback? {
		val saved = selection(account).all
		val page = saved["page"] as? String
		if (page != null) {
			val key = videoKey(page) ?: return null
			val extras = Bundle().apply {
				putString(VIDEO_PAGE, page)
				putString(PLAYBACK_ACCOUNT, account)
				putLong(VIDEO_DURATION, saved["duration"] as? Long ?: 0)
			}
			val item = MediaItem.Builder().setMediaId("vk-video:$account:$key").setUri("vkplayer://video/$key")
				.setMediaMetadata(MediaMetadata.Builder().setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
					.setTitle(saved["title"] as? String).setArtist(saved["artist"] as? String).setExtras(extras).build()).build()
			return RestoredPlayback(listOf(item), 0, videoPosition(account, page) ?: 0, video = true)
		}
		val queue = (saved["queue"] as? String)?.let(::JSONArray) ?: return null
		val playlist = saved[PLAYLIST] as? String
		val tracks = services.store.tracksById(account)
		val items = (0 until queue.length()).mapNotNull { tracks[queue.optString(it)]?.let { track -> services.mediaItem(track, playlist) } }
		if (items.isEmpty()) return null
		val index = items.indexOfFirst { it.mediaId.substringAfterLast(':') == saved["current"] }.coerceAtLeast(0)
		val availablePlaylist = playlist?.takeIf { key -> services.store.playlists(account).any { it.key == key } }
		return RestoredPlayback(items, index, 0, playlist = availablePlaylist, repeat = saved["repeat"] as? Int ?: Player.REPEAT_MODE_OFF,
			shuffle = saved["shuffle"] as? Boolean ?: false)
	}
}
