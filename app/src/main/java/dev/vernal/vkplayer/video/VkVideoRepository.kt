package dev.vernal.vkplayer.video

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException

data class VkVideo(
    val id: String,
    val title: String,
    val durationSeconds: Int,
    val thumbnail: String?,
    val playerUrl: String?,
    val pageUrl: String,
) {
    val embeddedUrl: String?
        get() = playerUrl?.takeIf { isTrustedPlayerUrl(it) }
}

fun isTrustedPlayerUrl(url: String): Boolean {
    val parsed = runCatching { url.toHttpUrl() }.getOrNull() ?: return false
    return parsed.isHttps && parsed.host.lowercase() in setOf(
        "vk.com", "www.vk.com", "vk.ru", "www.vk.ru", "vkvideo.ru", "www.vkvideo.ru"
    )
}

class VkVideoRepository(
    private val client: OkHttpClient = OkHttpClient(),
) {
    suspend fun search(token: String, query: String): List<VkVideo> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Введите название видео." }
        val url = "https://api.vk.com/method/video.search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query.trim())
            .addQueryParameter("count", "30")
            .addQueryParameter("adult", "0")
            .addQueryParameter("access_token", token)
            .addQueryParameter("v", "5.199")
            .build()
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            val apiError = json.optJSONObject("error")
            if (apiError != null) {
                val message = apiError.optString("error_msg", "VK API недоступен")
                throw IOException("VK API: $message (код ${apiError.optInt("error_code")})")
            }
            val items = json.optJSONObject("response")?.optJSONArray("items")
                ?: return@withContext emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val ownerId = item.optLong("owner_id")
                val id = item.optLong("id")
                if (id == 0L) return@mapNotNull null
                val image = item.optJSONArray("image")
                val thumbnail = image?.let { images ->
                    (0 until images.length()).mapNotNull { images.optJSONObject(it) }
                        .maxByOrNull { it.optInt("width", 0) }?.optString("url")
                }
                VkVideo(
                    id = "${ownerId}_$id",
                    title = item.optString("title", "Без названия"),
                    durationSeconds = item.optInt("duration"),
                    thumbnail = thumbnail,
                    playerUrl = item.optString("player").takeIf { it.startsWith("https://") },
                    pageUrl = "https://vk.com/video${ownerId}_$id",
                )
            }
        }
    }
}
