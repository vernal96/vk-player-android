package dev.vernal.vkplayer.music

import android.content.Context
import dev.vernal.vkplayer.web.StreamScan
import dev.vernal.vkplayer.web.VkWebsiteApi
import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.VkWebSession
import dev.vernal.vkplayer.web.WebStream
import dev.vernal.vkplayer.web.WebStreamParser
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException

class WebVkMusicRepository(
	private val context: Context,
	website: VkWebsiteApi,
	private val activeAccount: () -> String?,
) : VkMusicRepository {
	private val catalog = VkMusicCatalog(website)
	private val session = VkWebSession(context)
	private val script by lazy { context.assets.open("vk_native_music.js").bufferedReader().use { it.readText() } }

	private suspend fun request(expression: String): JSONObject = session.use("https://vk.com/audios0") { view ->
		repeat(100) {
			val ready = VkWebSession.evaluate(view, "typeof getAudioPlayer==='function' && !!window.vk")
			if (ready == "true") {
				VkWebSession.evaluate(view, script)
				return@use session.promise(view, expression)
			}
			delay(150)
		}
		throw IOException("Войдите в VK через раздел «Аккаунт», затем обновите медиатеку.")
	}

	private fun account() = activeAccount() ?: throw VkWebException("LOGIN_REQUIRED")

	override suspend fun getLibraryPage(cursor: String?): VkMusicPage =
		catalog.tracks(account(), account(), "-1", "", cursor)

	internal suspend fun getWebsiteLibraryPage(cursor: String?): VkMusicPage {
		val owner = account()
		val offset = cursor?.toIntOrNull() ?: 0
		require(cursor == null || offset > 0)
		val data = request("window.__vkNativeMusic.ownTracks(" + JSONObject.quote(owner) + "," + (cursor?.let { offset.toString() } ?: "null") + ")")
		return parseMusicPage(data).also { if (it.accountId != owner) throw VkWebException("ACCOUNT_CHANGED") }
	}

	override suspend fun resolveStream(track: VkTrack): ResolvedMusicStream {
		val data = request("window.__vkNativeMusic.resolve(${JSONObject.quote(track.accountId)},${JSONObject.quote(track.id)},${JSONObject.quote(track.accessKey.orEmpty())})")
		require(data.getString("accountId") == track.accountId && data.getString("trackId") == track.id)
		return session.use("https://vk.com/audios0") { view ->
			when (val result = WebStreamParser.parse(JSONObject.quote(data.toString()), data.getString("pageUrl"), view.settings.userAgentString)) {
				is StreamScan.Ready -> ResolvedMusicStream(track.accountId, track.id, result.stream.copy(title = track.title, artist = track.artist))
				is StreamScan.Unavailable -> throw dev.vernal.vkplayer.web.VkWebException("UNSUPPORTED_STREAM")
			}
		}
	}

	override suspend fun getPlaylistsPage(cursor: String?): VkPlaylistPage =
		catalog.playlists(account(), cursor)

	override suspend fun getPlaylistTracksPage(playlist: VkPlaylist, cursor: String?): VkMusicPage {
		if (playlist.accountId != account()) throw VkWebException("ACCOUNT_CHANGED")
		return catalog.tracks(playlist.accountId, playlist.ownerId, playlist.id, playlist.accessKey.orEmpty(), cursor)
	}

	fun reset() = session.reset()
}

fun parseMusicPage(data: JSONObject): VkMusicPage {
	val account = data.getString("accountId")
	require(account.matches(Regex("[1-9][0-9]*")))
	val rows = data.getJSONArray("tracks")
	require(rows.length() <= 1000)
	val tracks = (0 until rows.length()).map { i ->
		val row = rows.getJSONObject(i)
		require(row.getString("accountId") == account)
		val id = row.getString("id")
		require(id.matches(Regex("-?[0-9]+_[0-9]+")))
		VkTrack(account, id, row.getString("title").take(500), row.optString("artist").take(500),
			row.optInt("duration").coerceAtLeast(0), row.optString("artwork").takeIf { it.startsWith("https://") },
			row.optString("accessKey").takeUnless { it.isBlank() || it == "null" }?.take(1024))
	}
	val total = data.getInt("total")
	val next = data.optString("next").takeUnless { it.isBlank() || it == "null" }
	require(total >= tracks.size && total <= 1_000_000)
	require(tracks.map { it.id }.distinct().size == tracks.size)
	require(next == null || next.toIntOrNull()?.let { it > 0 && it < total } == true)
	return VkMusicPage(account, tracks, next, total)
}

fun parsePlaylistPage(data: JSONObject): VkPlaylistPage {
	val account = data.getString("accountId")
	require(account.matches(Regex("[1-9][0-9]*")))
	val rows = data.getJSONArray("playlists")
	require(rows.length() <= 1000)
	val playlists = (0 until rows.length()).map { i ->
		val row = rows.getJSONObject(i)
		require(row.getString("accountId") == account)
		val owner = row.getString("ownerId")
		val id = row.getString("id")
		require(owner.matches(Regex("-?[1-9][0-9]*")) && id.matches(Regex("[1-9][0-9]*")))
		VkPlaylist(account, owner, id, row.getString("title").take(500), row.optInt("count").coerceAtLeast(0),
			row.optString("artwork").takeIf { it.startsWith("https://") },
			row.optString("accessKey").takeUnless { it.isBlank() || it == "null" }?.take(1024))
	}
	val total = data.getInt("total")
	val next = data.optString("next").takeUnless { it.isBlank() || it == "null" }
	require(total >= playlists.size && total <= 100_000)
	require(playlists.map { it.key }.distinct().size == playlists.size)
	require(next == null || next.toIntOrNull()?.let { it > 0 && it < total } == true)
	return VkPlaylistPage(account, playlists, next, total)
}
