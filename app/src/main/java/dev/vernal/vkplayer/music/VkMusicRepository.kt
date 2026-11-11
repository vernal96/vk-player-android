package dev.vernal.vkplayer.music

/**
 * Separate contract for VK-specific music access.
 * The public VK API does not provide a reliable supported music-stream endpoint
 * for third-party applications. Never manufacture playable URLs from track IDs.
 */
interface VkMusicRepository {
    suspend fun getLibrary(): VkLibraryResult
    suspend fun resolveStream(trackId: String): VkStreamResult
}

sealed interface VkLibraryResult {
    data class Available(val tracks: List<VkTrack>) : VkLibraryResult
    data class Unavailable(val reason: String) : VkLibraryResult
}

sealed interface VkStreamResult {
    data class Available(val uri: String) : VkStreamResult
    data class Unavailable(val reason: String) : VkStreamResult
}

data class VkTrack(val id: String, val title: String, val artist: String)

class UnsupportedVkMusicRepository : VkMusicRepository {
    private val explanation =
        "Доступ к медиатеке VK Музыки не подтверждён. " +
        "Нужен совместимый и разрешённый способ получения треков и потоков."

    override suspend fun getLibrary() = VkLibraryResult.Unavailable(explanation)
    override suspend fun resolveStream(trackId: String) = VkStreamResult.Unavailable(explanation)
}
