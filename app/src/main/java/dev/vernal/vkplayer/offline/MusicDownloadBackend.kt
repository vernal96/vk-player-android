package dev.vernal.vkplayer.offline

import androidx.media3.common.util.UnstableApi
import dev.vernal.vkplayer.music.ResolvedMusicStream
import dev.vernal.vkplayer.music.VkTrack
import kotlinx.coroutines.flow.StateFlow

@UnstableApi
interface MusicDownloadBackend {
	val statuses: StateFlow<Map<String, DownloadStatus>>
	suspend fun awaitInitialized()
	fun resumeAccount(account: String)
	fun add(track: VkTrack, resolved: ResolvedMusicStream)
	fun remove(id: String)
	suspend fun clearAll()
}
