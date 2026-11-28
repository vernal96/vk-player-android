package dev.vernal.vkplayer.web

import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONTokener

/** A transport supplied by the website; only explicit downloads persist it privately, never log it. */
data class WebStream(
	val url: String,
	val pageUrl: String,
	val title: String,
	val artist: String,
	val mimeType: String?,
	val isVideo: Boolean,
	val positionMs: Long,
	val userAgent: String,
	val variants: List<VideoVariant> = emptyList(),
)

data class VideoVariant(val url: String, val mimeType: String?, val height: Int? = null) {
	val adaptive: Boolean get() = mimeType in setOf("application/x-mpegURL", "application/dash+xml")
}

sealed interface StreamScan {
	data class Ready(val stream: WebStream) : StreamScan
	data class Unavailable(val message: String) : StreamScan
}

object WebStreamParser {
	fun parse(raw: String?, pageUrl: String, userAgent: String): StreamScan {
		if (!isTrustedVkWebsiteUrl(pageUrl)) return unavailable()
		if (raw == null || raw.length > 100_000) return unavailable()
		return runCatching {
			val decoded = JSONTokener(raw).nextValue()
			val data = if (decoded is String) JSONObject(decoded) else decoded as? JSONObject
				?: return unavailable()
			if (data.optBoolean("drm")) {
				return StreamScan.Unavailable("Этот материал защищён DRM. Смотрите его в плеере VK.")
			}
			val url = data.optString("url")
			if (url.length > 16_384 || !isAllowedStreamUrl(url)) return unavailable()
			val seconds = data.optDouble("position", 0.0)
			val mime = when (val type = data.optString("mime")) {
				"application/x-mpegURL", "application/vnd.apple.mpegurl" -> "application/x-mpegURL"
				"application/dash+xml", "video/mp4", "audio/mpeg", "audio/mp4", "audio/ogg" -> type
				else -> streamMimeType(url)
			}
			StreamScan.Ready(WebStream(
				url = url,
				pageUrl = pageUrl,
				title = data.optString("title").take(250).ifBlank { "VK" },
				artist = data.optString("artist").take(200),
				mimeType = mime,
				isVideo = data.optBoolean("video", true),
				positionMs = if (seconds.isFinite() && seconds >= 0 && seconds < 604800) (seconds * 1000).toLong() else 0,
				userAgent = userAgent,
				variants = data.optJSONArray("variants")?.let { array ->
					(0 until minOf(array.length(), 30)).mapNotNull { i ->
						val entry = array.optJSONObject(i) ?: return@mapNotNull null
						val candidate = entry.optString("url")
						if (candidate.length > 16_384 || !isAllowedStreamUrl(candidate)) return@mapNotNull null
						val type = entry.optString("mime").takeIf { it in setOf("application/x-mpegURL", "application/dash+xml", "video/mp4") } ?: streamMimeType(candidate)
						VideoVariant(candidate, type, entry.optInt("height").takeIf { it in 1..8640 })
					}.distinctBy { it.url }
				}.orEmpty(),
			))
		}.getOrElse { unavailable() }
	}

	private fun unavailable() = StreamScan.Unavailable(
		"Поток пока не найден. Запустите нужное видео или трек на странице и нажмите «В плеер» ещё раз. " +
			"Если VK не отдаёт доступный поток, фоновое воспроизведение этого материала недоступно."
	)
}

fun isAllowedStreamUrl(value: String): Boolean {
	val url = value.toHttpUrlOrNull() ?: return false
	if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
	return listOf(
		"vk.com", "vk.ru", "vkvideo.ru", "vkuser.net", "vkuseraudio.net", "vkuseraudio.ru",
		"vkuserlive.net", "vkuserlive.ru", "userapi.com", "vk-cdn.net", "mycdn.me", "okcdn.ru",
	).any { url.host == it || url.host.endsWith(".$it") }
}

fun streamMimeType(value: String): String? {
	val path = value.toHttpUrlOrNull()?.encodedPath?.lowercase().orEmpty()
	return when {
		path.endsWith(".m3u8") -> "application/x-mpegURL"
		path.endsWith(".mpd") -> "application/dash+xml"
		path.endsWith(".mp4") -> "video/mp4"
		path.endsWith(".mp3") -> "audio/mpeg"
		path.endsWith(".m4a") -> "audio/mp4"
		path.endsWith(".ogg") -> "audio/ogg"
		else -> null
	}
}
