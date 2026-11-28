package dev.vernal.vkplayer.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.vernal.vkplayer.web.WebStream
import java.util.UUID

/** Process-local request context. Credentials and signed URLs are never written to disk. */
object WebStreamRegistry {
	private val streams = LinkedHashMap<String, WebStream>()

	@Synchronized
	fun register(stream: WebStream): MediaItem {
		val id = UUID.randomUUID().toString()
		streams[id] = stream
		while (streams.size > 100) streams.remove(streams.keys.first())
		return MediaItem.Builder()
			.setMediaId(id)
			.setUri(Uri.parse(stream.url))
			.setMimeType(stream.mimeType)
			.setMediaMetadata(MediaMetadata.Builder()
				.setTitle(stream.title)
				.setArtist(stream.artist)
				.setMediaType(if (stream.isVideo) MediaMetadata.MEDIA_TYPE_VIDEO else MediaMetadata.MEDIA_TYPE_MUSIC)
				.build())
			.build()
	}

	@Synchronized
	fun get(mediaId: String): WebStream? = streams[mediaId]

	@Synchronized
	fun changeVariant(item: MediaItem, variant: dev.vernal.vkplayer.web.VideoVariant): MediaItem? {
		val source = streams[item.mediaId] ?: return null
		if (variant !in source.variants) return null
		streams[item.mediaId] = source.copy(url = variant.url, mimeType = variant.mimeType)
		return item.buildUpon().setUri(variant.url).setMimeType(variant.mimeType).build()
	}

	@Synchronized
	fun clear() = streams.clear()
}
