package dev.vernal.vkplayer.music

import android.os.Bundle
import dev.vernal.vkplayer.playback.PLAYLIST
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.vernal.vkplayer.web.WebStream

/** Metadata is durable; signed playback URLs are resolved only when needed. */
data class VkTrack(
	val accountId: String,
	val id: String,
	val title: String,
	val artist: String,
	val durationSeconds: Int,
	val artwork: String? = null,
	val accessKey: String? = null,
) {
	val mediaId: String get() = "vk-audio:$accountId:$id"

	fun mediaItem(): MediaItem = mediaItem(artwork)
	fun mediaItem(artworkUri: String?, playlist: String? = null): MediaItem = MediaItem.Builder()
		.setMediaId(mediaId)
		.setUri("vkplayer://audio/$accountId/$id")
		.setMediaMetadata(MediaMetadata.Builder()
			.setTitle(title).setArtist(artist)
			.setExtras(playlist?.let { Bundle().apply { putString(PLAYLIST, it) } })
			.setArtworkUri(artworkUri?.let(Uri::parse))
			.setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build())
		.build()
}

data class VkMusicPage(val accountId: String, val tracks: List<VkTrack>, val next: String?, val total: Int)

data class VkPlaylist(val accountId: String, val ownerId: String, val id: String, val title: String,
	val trackCount: Int, val artwork: String? = null, val accessKey: String? = null) {
	val key: String get() = "${ownerId}_$id"
}

data class VkPlaylistPage(val accountId: String, val playlists: List<VkPlaylist>, val next: String?, val total: Int)

data class ResolvedMusicStream(val accountId: String, val trackId: String, val stream: WebStream) {
	fun forTrack(track: VkTrack): WebStream {
		require(accountId == track.accountId && trackId == track.id) { "Resolved track identity does not match request" }
		return stream
	}
}

interface VkMusicRepository {
	suspend fun getLibraryPage(cursor: String? = null): VkMusicPage
	suspend fun getPlaylistsPage(cursor: String? = null): VkPlaylistPage
	suspend fun getPlaylistTracksPage(playlist: VkPlaylist, cursor: String? = null): VkMusicPage
	suspend fun resolveStream(track: VkTrack): ResolvedMusicStream
}
