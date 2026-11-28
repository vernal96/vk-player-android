package dev.vernal.vkplayer.video

import dev.vernal.vkplayer.music.httpsImage
import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.VkWebsiteApi
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

internal data class VideoCursor(val id: String, val offset: String)
internal data class WebsiteSearchPage(
	val items: List<VkWebVideo>,
	val videos: VideoCursor? = null,
)

internal class VkVideoSearchCatalog(private val website: VkWebsiteApi) {
	suspend fun search(account: String, query: String, sort: VideoSort): WebsiteSearchPage {
		// Values from the selection filter in the site's catalog response.
		val order = when (sort) { VideoSort.RELEVANCE -> "2"; VideoSort.NEWEST -> "0"; VideoSort.LONGEST -> "1" }
		val data = website.api(account, "catalog.getVideoSearchWeb2", mapOf("q" to query, "sort" to order))
		return parseVideoSearch(data)
	}

	suspend fun next(account: String, cursor: VideoCursor): WebsiteSearchPage {
		return parseVideoSearch(website.api(account, "catalog.getSection",
			mapOf("section_id" to cursor.id, "start_from" to cursor.offset)), continuation = true)
	}
}

internal fun parseVideoSearch(response: Any, continuation: Boolean = false): WebsiteSearchPage {
	val data = response as? JSONObject ?: throw VkWebException("VIDEO_RESPONSE")
	val section = when {
		continuation -> data.optJSONObject("section") ?: throw VkWebException("VIDEO_RESPONSE")
		else -> {
			val catalog = data.optJSONObject("catalog") ?: throw VkWebException("VIDEO_RESPONSE")
			val sections = catalog.optJSONArray("sections").objects()
			sections.firstOrNull { it.optString("id") == catalog.optString("default_section") }
				?: sections.firstOrNull() ?: throw VkWebException("VIDEO_RESPONSE")
		}
	}
	val blocks = section.optJSONArray("blocks").objects()

	val videos = data.optJSONArray("videos").objects().associateBy(::videoKey)
	val catalogVideos = data.optJSONArray("catalog_videos").objects().mapNotNull { it.optJSONObject("video") }
		.associateBy(::videoKey)
	val items = LinkedHashMap<String, VkWebVideo>()
	for (block in blocks) {
		val ids = block.optJSONArray("videos_ids") ?: continue
		val isClipBlock = block.optJSONObject("layout")?.optString("name")?.startsWith("short_video") == true
		if (continuation && isClipBlock) continue
		val primary = if (block.optString("data_type") == "catalog_videos") catalogVideos else videos
		for (index in 0 until ids.length()) {
			val id = ids.optString(index)
			val row = primary[id] ?: videos[id] ?: catalogVideos[id] ?: continue
			val video = row.toVideo(id, isClipBlock) ?: continue
			if (continuation && video.kind == VideoKind.CLIP) continue
			items.putIfAbsent(video.pageUrl, video)
		}
	}
	return WebsiteSearchPage(items.values.toList(), cursor(section))
}

private fun cursor(data: JSONObject): VideoCursor? {
	val id = data.optString("id", "").takeIf { it.isNotBlank() && it.length <= 4096 } ?: return null
	val offset = data.optString("next_from", "").takeIf { it.isNotBlank() && it.length <= 4096 } ?: return null
	return VideoCursor(id, offset)
}

private fun JSONArray?.objects(): List<JSONObject> =
	if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

private fun videoKey(row: JSONObject) = "${row.optLong("owner_id")}_${row.optLong("id")}"

private val videoId = Regex("-?[1-9][0-9]*_[1-9][0-9]*")

private fun JSONObject.toVideo(id: String, isClipBlock: Boolean): VkWebVideo? {
	if (!id.matches(videoId)) return null
	val title = optString("title", "").take(500).ifBlank {
		if (isClipBlock) optString("description", "").lineSequence().firstOrNull().orEmpty().take(160) else ""
	}.ifBlank { "Без названия" }
	val clip = isClipBlock || optString("type") == "short_video"
	val images = optJSONArray("image").objects() + optJSONArray("first_frame").objects()
	val thumbnail = images.sortedWith(compareByDescending<JSONObject> {
		val portrait = it.optInt("height") > it.optInt("width")
		portrait == clip
	}.thenBy { kotlin.math.abs(it.optInt("width") - 480) })
		.firstNotNullOfOrNull { httpsImage(it.optString("url")) }
	val duration = optInt("duration").takeIf { it > 0 }?.let {
		if (it >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", it / 3600, it / 60 % 60, it % 60)
		else String.format(Locale.ROOT, "%d:%02d", it / 60, it % 60)
	}
	val publication = optLong("date").takeIf { it in 1..253402300799L }?.let(Instant::ofEpochSecond)
	val page = if (clip) "https://vk.com/clip$id" else "https://vkvideo.ru/video$id"
	return VkWebVideo(page, title, thumbnail, duration,
		kind = if (clip) VideoKind.CLIP else VideoKind.VIDEO, publishedAt = publication)
}
