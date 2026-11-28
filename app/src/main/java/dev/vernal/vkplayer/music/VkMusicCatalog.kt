package dev.vernal.vkplayer.music

import android.text.Html
import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.VkWebsiteApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal class VkMusicCatalog(
	private val website: VkWebsiteApi,
	private val decode: (String) -> String = { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString() },
) {
	suspend fun tracks(account: String, owner: String, id: String, accessKey: String, cursor: String?): VkMusicPage {
		val offset = offset(cursor)
		val payload = website.ajax(account, "load_section", mapOf(
			"type" to "playlist", "owner_id" to owner, "playlist_id" to id,
			"access_hash" to accessKey, "offset" to offset.toString(),
		))
		val section = payload.optJSONObject(0) ?: throw VkWebException("MUSIC_SECTION")
		val rows = section.optJSONArray("list") ?: throw VkWebException("MUSIC_SECTION")
		val total = section.optInt("totalCount", -1)
		val tracks = (0 until rows.length()).map { index ->
			val row = rows.optJSONArray(index) ?: throw VkWebException("BAD_TRACK")
			val trackOwner = row.optLong(1)
			val trackId = row.optLong(0)
			if (trackOwner == 0L || trackId <= 0) throw VkWebException("BAD_TRACK")
			VkTrack(account, "${trackOwner}_$trackId", decode(row.optString(3, "")).take(500).ifBlank { "Недоступный трек" },
				decode(row.optString(4, "")).take(500), row.optInt(5).coerceAtLeast(0),
				row.optString(14).split(',').asReversed().firstNotNullOfOrNull { httpsImage(it.trim()) },
				row.optString(24).validKey())
		}
		val end = offset + rows.length()
		if (end > 1_000_000 || total > 1_000_000) throw VkWebException("INCOMPLETE_CATALOG")
		val hasMore = when (section.opt("hasMore")?.toString()) {
			"true", "1" -> true
			"false", "0" -> false
			else -> null
		}
		val siteOffset = section.optString("nextOffset").toIntOrNull()?.takeIf { it > 0 }
		val next = when {
			hasMore == false -> null
			siteOffset != null -> siteOffset
			hasMore == true -> end
			total >= end -> pageEnd(offset, rows.length(), total, 1_000_000)
			rows.length() > 0 -> end
			offset > 0 -> null
			else -> throw VkWebException("INCOMPLETE_CATALOG")
		}
		if (next != null && (next <= offset || next > 1_000_000 || rows.length() == 0) ||
			offset == 0 && rows.length() == 0 && total > 0)
			throw VkWebException("INCOMPLETE_CATALOG")
		return VkMusicPage(account, tracks, next?.toString(), maxOf(total, end))
	}

	suspend fun playlists(account: String, cursor: String?): VkPlaylistPage {
		val offset = offset(cursor)
		val payload = website.ajax(account, "owner_playlists", mapOf(
			"owner_id" to account, "offset" to offset.toString(), "group_id" to "0", "is_attach" to "0",
		))
		val rows = payload.optJSONArray(0) ?: throw VkWebException("PLAYLIST_SECTION")
		val total = payload.optInt(1, -1)
		val next = pageEnd(offset, rows.length(), total, 100_000)
		val playlists = (0 until rows.length()).map { index ->
			val row = rows.optJSONObject(index) ?: throw VkWebException("BAD_PLAYLIST")
			val owner = row.optLong("owner_id")
			val id = row.optLong("id")
			if (owner == 0L || id <= 0) throw VkWebException("BAD_PLAYLIST")
			VkPlaylist(account, owner.toString(), id.toString(), decode(row.optString("title")).take(500),
				row.optInt("size").coerceAtLeast(0), httpsImage(row.optString("thumb")), row.optString("access_hash").validKey())
		}
		return VkPlaylistPage(account, playlists, next?.toString(), total)
	}

	private fun offset(cursor: String?): Int = cursor?.let {
		it.toIntOrNull()?.takeIf { value -> value in 1..1_000_000 } ?: throw VkWebException("BAD_CURSOR")
	} ?: 0

	private fun pageEnd(offset: Int, count: Int, total: Int, maxTotal: Int): Int? {
		val end = offset + count
		if (total !in 0..maxTotal || end > total || (count == 0 && end < total))
			throw VkWebException("INCOMPLETE_CATALOG")
		return end.takeIf { it < total }
	}
}

internal fun httpsImage(value: String): String? = value.takeIf { it.length <= 4096 }?.toHttpUrlOrNull()
	?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }?.toString()
private fun String.validKey(): String? = takeUnless { isBlank() || it == JSONObject.NULL.toString() }?.take(1024)
