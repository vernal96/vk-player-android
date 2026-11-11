package dev.vernal.vkplayer.video

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONTokener

/**
 * Metadata extracted from *rendered, public* VK website links.
 * These are page URLs, never streams. The parser neither reads cookies nor API tokens.
 */
data class VkWebVideo(
    val pageUrl: String,
    val title: String,
    val thumbnail: String?,
    val duration: String?,
)

/** A conservative parser: only recognizable VK video/clip page links are accepted. */
object VkWebVideoParser {
    private val mediaPath = Regex("""^/(?:video|clip)-?\d+_\d+(?:/.*)?$""")

    /**
     * WebView.evaluateJavascript serializes the JS return value as JSON.
     * The JS expression itself returns JSON.stringify(array), so we decode both layers.
     */
    fun fromJavascriptResult(value: String): List<VkWebVideo> {
        if (value == "null" || value.length > 900_000) return emptyList()
        return try {
            val json = JSONTokener(value).nextValue() as? String ?: return emptyList()
            fromJsonArray(json)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun fromJsonArray(json: String): List<VkWebVideo> {
        val array = JSONArray(json)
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
            videos += VkWebVideo(url, title, thumbnail, duration)
        }
        return videos
    }

    fun normalizeVideoPageUrl(value: String): String? {
        if (value.length > 2048) return null
        val url = value.toHttpUrlOrNull() ?: return null
        val host = url.host.lowercase()
        if (!url.isHttps || host !in setOf(
                "vk.com", "www.vk.com", "m.vk.com",
                "vkvideo.ru", "www.vkvideo.ru", "m.vkvideo.ru",
            )
        ) return null
        val path = url.encodedPath
        val videoLink = mediaPath.matches(path) ||
            (path == "/video" && (
                url.queryParameter("z")?.matches(Regex("""^(?:video|clip)-?\d+_\d+.*$""")) == true
            ))
        if (!videoLink) return null
        // Do not retain tracking parameters from page markup.
        return url.newBuilder().query(null).fragment(null).build().toString().let { clean ->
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
        )
    }
    return merged.values.toList()
}
