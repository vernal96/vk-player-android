package dev.vernal.vkplayer.video

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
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
        get() = playerUrl?.takeIf(::isTrustedPlayerUrl)
}

data class VideoSearchPage(val items: List<VkVideo>, val totalCount: Int)

class VkApiException(val apiCode: Int) : IOException(
    when (apiCode) {
        3 -> "VK не распознал метод video.search (код 3)."
        5 -> "Токен VK недействителен или истёк. Обновите сессию VK."
        6 -> "VK ограничил частоту запросов. Повторите поиск позже."
        7, 15, 27 -> "VK не разрешает доступ к видео с этим токеном (код $apiCode)."
        1051 -> "Метод video.search недоступен для текущего типа токена VK ID (код 1051). " +
            "Можно воспользоваться поиском на официальном сайте VK Видео."
        else -> "VK API отклонил запрос (код $apiCode)."
    }
)

fun isTrustedPlayerUrl(url: String): Boolean {
    val parsed = runCatching { url.toHttpUrl() }.getOrNull() ?: return false
    return parsed.isHttps && parsed.host.lowercase() in setOf(
        "vk.com", "www.vk.com", "vk.ru", "www.vk.ru",
        "vkvideo.ru", "www.vkvideo.ru"
    )
}

/**
 * This is the documented video.search method, not an unofficial media endpoint.
 * OAuth access token goes in POST body so it is not written into URL-based logs.
 * Availability depends on granted scopes and VK platform policies.
 */
class VkVideoRepository(
    private val client: OkHttpClient = OkHttpClient(),
    private val endpoint: HttpUrl = "https://api.vk.com/method/video.search".toHttpUrl(),
) {
    suspend fun search(token: String, query: String, page: Int = 0): VideoSearchPage =
        withContext(Dispatchers.IO) {
            require(query.isNotBlank()) { "Введите название видео." }
            require(page >= 0) { "Некорректный номер страницы." }
            require(token.isNotBlank()) { "Необходимо войти через VK." }

            val body = FormBody.Builder()
                .add("q", query.trim().take(200))
                .add("count", PAGE_SIZE.toString())
                .add("offset", (page.toLong() * PAGE_SIZE).toString())
                .add("adult", "0")
                .add("access_token", token)
                .add("v", "5.199")
                .build()
            val request = Request.Builder().url(endpoint).post(body).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("VK API недоступен: HTTP ${response.code}.")
                }
                val json = try {
                    JSONObject(response.body?.string().orEmpty())
                } catch (_: JSONException) {
                    throw IOException("VK вернул некорректный ответ.")
                }
                parseSearchResponse(json)
            }
        }

    companion object {
        const val PAGE_SIZE = 20

        internal fun parseSearchResponse(json: JSONObject): VideoSearchPage {
            json.optJSONObject("error")?.let { error ->
                throw VkApiException(error.optInt("error_code", -1))
            }
            val response = json.optJSONObject("response")
                ?: throw IOException("В ответе VK отсутствует раздел видео.")
            val items = response.optJSONArray("items")
                ?: throw IOException("В ответе VK отсутствует список видео.")
            val videos = (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val ownerId = item.optLong("owner_id")
                val id = item.optLong("id")
                if (id == 0L) return@mapNotNull null

                val images = item.optJSONArray("image")
                val thumbnail = images?.let { list ->
                    (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                        .maxByOrNull { it.optInt("width", 0) }?.optString("url")
                }
                VkVideo(
                    id = "${ownerId}_$id",
                    title = item.optString("title").ifBlank { "Без названия" },
                    durationSeconds = item.optInt("duration").coerceAtLeast(0),
                    thumbnail = thumbnail,
                    playerUrl = item.optString("player").takeIf(::isTrustedPlayerUrl),
                    pageUrl = "https://vk.com/video${ownerId}_$id",
                )
            }
            return VideoSearchPage(videos, response.optInt("count", videos.size).coerceAtLeast(videos.size))
        }
    }
}

/**
 * VK's public video search webpage is a fallback when video.search is
 * unavailable for the VK ID profile type. No VK API token is included.
 */
fun vkPublicVideoSearchUrl(query: String): String {
    val clean = java.text.Normalizer.normalize(query.trim(), java.text.Normalizer.Form.NFC)
    require(clean.isNotBlank()) { "Введите название видео." }
    return "https://vk.com/video".toHttpUrl().newBuilder()
        // OkHttp's addQueryParameter encodes Unicode in UTF-8; do not pre-encode.
        .addQueryParameter("q", clean)
        .build()
        .toString()
}

/**
 * Whitelisted navigation hosts for the temporary in-app VK Video website.
 * Includes official mobile site and VK ID login redirects. This is intentionally
 * separate from player URL validation and never trusts wildcard subdomains.
 */
fun isTrustedVkWebsiteUrl(url: String): Boolean {
    val parsed = runCatching { url.toHttpUrl() }.getOrNull() ?: return false
    if (!parsed.isHttps) return false
    return parsed.host.lowercase() in setOf(
        "vk.com", "www.vk.com", "m.vk.com",
        "vk.ru", "www.vk.ru", "m.vk.ru",
        "vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru",
        "id.vk.ru", "id.vk.com",
        "login.vk.com", "login.vk.ru",
    )
}

/** Actual current browser routes of VK's public video search. */
fun vkStandaloneVideoSearchUrl(query: String): String {
    val clean = java.text.Normalizer.normalize(query.trim(), java.text.Normalizer.Form.NFC)
    require(clean.isNotBlank()) { "Введите название видео." }
    return "https://vkvideo.ru/".toHttpUrl().newBuilder()
        .addQueryParameter("q", clean)
        .build()
        .toString()
}

/**
 * VKVideo can render search at its root "/" (q query), whereas legacy VK
 * uses "/video" or "/search". Do not reject a known VKVideo route just
 * because the path doesn't contain /video.
 */
fun isVkVideoSearchPageUrl(url: String): Boolean {
    val parsed = runCatching { url.toHttpUrl() }.getOrNull() ?: return false
    if (!parsed.isHttps) return false
    val path = parsed.encodedPath
    return when (parsed.host.lowercase()) {
        "vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru" ->
            path == "/" || path.startsWith("/video") || path.startsWith("/search")
        "vk.com", "www.vk.com", "m.vk.com",
        "vk.ru", "www.vk.ru", "m.vk.ru" ->
            path.startsWith("/video") || path.startsWith("/search") ||
                (path == "/" && parsed.queryParameter("q") != null)
        else -> false
    }
}
