package dev.vernal.vkplayer.video

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONTokener
import java.time.Instant

/** Presentation metadata for a VK video or clip, from the catalog or web fallback. */
data class VkWebVideo(
    val pageUrl: String,
    val title: String,
    val thumbnail: String?,
    val duration: String?,
    val publication: String? = null,
    val kind: VideoKind = VideoKind.VIDEO,
    val publishedAt: Instant? = null,
)

enum class VideoKind { VIDEO, CLIP }
enum class VideoSort(val label: String, val parameter: String?) {
	RELEVANCE("Самые подходящие", null), NEWEST("Новые", "date"), LONGEST("Длинные", "duration")
}

/** A conservative parser: only recognizable VK video/clip page links are accepted. */
object VkWebVideoParser {
    private val mediaPath = Regex("""^/(?:video|clip)-?\d+_\d+(?:/.*)?$""")

    /**
     * WebView.evaluateJavascript serializes the JS return value as JSON.
     * The JS expression itself returns JSON.stringify(array), so we decode both layers.
     */
    fun fromJavascriptResult(value: String): List<VkWebVideo> {
        return scanFromJavascriptResult(value)?.videos ?: emptyList()
    }

    data class WebVideoScan(
        val videos: List<VkWebVideo>,
        val displayedQuery: String?,
        val urlQuery: String?,
        val siteHost: String? = null,
        val pagePath: String? = null,
        val searchInputFound: Boolean = false,
        val sort: String? = null,
    ) {
        fun safeDiagnostic(requested: String): String {
            fun shown(input: String?): String =
                input?.take(70)?.ifBlank { "пусто" } ?: "отсутствует"
            val host = siteHost?.take(60) ?: "неизвестен"
            val path = pagePath?.take(90) ?: "/"
            return "Запрос: ${shown(requested)}. Сайт: $host$path. " +
                "URL q: ${shown(urlQuery)}. Поле поиска: ${shown(displayedQuery)}. " +
                "Поле найдено: ${if (searchInputFound) "да" else "нет"}."
        }

        /** Search-result trust is checked before presenting the cards. */
        fun matchesRequestedQuery(requested: String, requestedSort: VideoSort = VideoSort.RELEVANCE): Boolean {
            if (sort?.takeIf { it.isNotBlank() } != requestedSort.parameter) return false
            val expected = java.text.Normalizer.normalize(
                requested.trim(), java.text.Normalizer.Form.NFC
            )
            fun matches(value: String): Boolean =
                java.text.Normalizer.normalize(
                    value.trim(), java.text.Normalizer.Form.NFC
                ).equals(expected, ignoreCase = true)

            val field = displayedQuery?.takeIf { it.isNotBlank() }
            val inUrl = urlQuery?.takeIf { it.isNotBlank() }

            // If VK's URL or visible search field disagrees with the user,
            // don't pass unrelated popular videos off as search results.
            if (field != null && !matches(field)) return false
            if (inUrl != null && !matches(inUrl)) return false

            // A value typed into the search box on the home page alone is
            // insufficient: submission may not have happened yet.
            return inUrl != null ||
                (pagePath?.startsWith("/search") == true && field != null)
        }
    }

    fun scanFromJavascriptResult(value: String): WebVideoScan? {
        if (value == "null" || value.length > 900_000) return null
        return try {
            val json = JSONTokener(value).nextValue() as? String ?: return null
            val payload = JSONTokener(json).nextValue()
            when (payload) {
                is JSONArray -> WebVideoScan(parseItems(payload), null, null)
                is org.json.JSONObject -> {
                    val cards = payload.optJSONArray("cards") ?: JSONArray()
                    val field = payload.optString("searchValue").takeIf { it.isNotBlank() }
                    val urlQuery = payload.optString("urlQuery").takeIf { it.isNotBlank() }
                    WebVideoScan(
                        parseItems(cards), field, urlQuery,
                        siteHost = payload.optString("siteHost").takeIf { it.isNotBlank() },
                        pagePath = payload.optString("pagePath").takeIf { it.isNotBlank() },
                        searchInputFound = payload.optBoolean("searchInputFound", false),
                        sort = payload.optString("sort").takeIf { it.isNotBlank() },
                    )
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun fromJsonArray(json: String): List<VkWebVideo> =
        parseItems(JSONArray(json))

    private fun parseItems(array: JSONArray): List<VkWebVideo> {
        val seen = HashSet<String>()
        val videos = ArrayList<VkWebVideo>()
        for (i in 0 until minOf(array.length(), 300)) {
            val item = array.optJSONObject(i) ?: continue
            val url = normalizeVideoPageUrl(item.optString("url")) ?: continue
            if (!seen.add(url)) continue
            val title = item.optString("title")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .take(180)
                .ifBlank { "Видео VK" }
            val thumbnail = item.optString("thumbnail")
                .takeIf { candidate ->
                    val u = candidate.toHttpUrlOrNull()
                    u != null && u.isHttps && candidate.length <= 2048
                }
            val duration = item.optString("duration").trim()
                .takeIf { it.length in 3..18 && it.matches(Regex("""[0-9:]+""")) }
            val publication = item.optString("publication").trim().take(120).takeIf { it.isNotBlank() && it != "null" }
            val kind = if (item.optString("kind") == "clip" || url.contains("/clip") || url.contains("z=clip")) VideoKind.CLIP else VideoKind.VIDEO
            videos += VkWebVideo(url, title, thumbnail, duration, publication, kind)
        }
        return videos
    }

    fun normalizeVideoPageUrl(value: String): String? {
        if (value.length > 2048) return null
        val url = value.toHttpUrlOrNull() ?: return null
        val host = url.host.lowercase()
        if (!url.isHttps || host !in setOf(
                "vk.com", "www.vk.com", "m.vk.com",
                "vk.ru", "www.vk.ru", "m.vk.ru",
                "vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru",
            )
        ) return null
        val path = url.encodedPath.replace(Regex("^/search/(?=clip-?[0-9]+_[0-9]+$)"), "/")
        val videoLink = mediaPath.matches(path) ||
            (path == "/video" && (
                url.queryParameter("z")?.matches(Regex("""^(?:video|clip)-?\d+_\d+.*$""")) == true
            ))
        if (!videoLink) return null
        // Do not retain tracking parameters from page markup.
        return url.newBuilder().encodedPath(path).query(null).fragment(null).build().toString().let { clean ->
            if (path == "/video") {
                // VK uses z=video<ID> for some search results. Keep only this identifier.
                url.queryParameter("z")?.let { z ->
                    val id = Regex("""^(?:video|clip)-?\d+_\d+""").find(z)?.value
                        ?: return null
                    clean.toHttpUrlOrNull()!!.newBuilder()
                        .addQueryParameter("z", id).build().toString()
                } ?: return null
            } else clean
        }
    }
}

/** Preserve result order across successive DOM scans and remove duplicates. */
fun mergeWebVideoResults(
    existing: List<VkWebVideo>,
    incoming: List<VkWebVideo>,
): List<VkWebVideo> {
    val merged = LinkedHashMap<String, VkWebVideo>()
    existing.forEach { merged[it.pageUrl] = it }
    incoming.forEach { item ->
        val old = merged[item.pageUrl]
        merged[item.pageUrl] = if (old == null) item else old.copy(
            title = item.title.takeUnless { it == "Видео VK" } ?: old.title,
            thumbnail = item.thumbnail ?: old.thumbnail,
            duration = item.duration ?: old.duration,
            publication = item.publication ?: old.publication,
            kind = item.kind,
            publishedAt = item.publishedAt ?: old.publishedAt,
        )
    }
    return merged.values.toList()
}
