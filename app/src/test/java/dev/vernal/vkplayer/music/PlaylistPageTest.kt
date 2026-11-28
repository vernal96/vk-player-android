package dev.vernal.vkplayer.music

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaylistPageTest {
	private fun row(owner: String = "-9", account: String = "42") = JSONObject()
		.put("accountId", account).put("ownerId", owner).put("id", "7").put("title", "Плейлист").put("count", 123)
		.put("accessKey", "private-key").put("artwork", "https://img.test/cover.jpg")
	private fun page(rows: JSONArray = JSONArray().put(row())) = JSONObject()
		.put("accountId", "42").put("playlists", rows).put("total", rows.length()).put("next", JSONObject.NULL)
	@Test fun distinguishesSessionFromPlaylistOwner() {
		val playlist = parsePlaylistPage(page()).playlists.single()
		assertEquals("42", playlist.accountId); assertEquals("-9_7", playlist.key)
		assertEquals("private-key", playlist.accessKey); assertEquals(123, playlist.trackCount)
	}
	@Test fun supportsEmptyAndPaginatedCatalog() {
		assertTrue(parsePlaylistPage(page(JSONArray())).playlists.isEmpty())
		assertEquals("1", parsePlaylistPage(page().put("total", 3).put("next", "1")).next)
	}
	@Test fun rejectsMixedAccountsDuplicateRowsAndInvalidKeys() {
		assertThrows(IllegalArgumentException::class.java) { parsePlaylistPage(page(JSONArray().put(row(account = "43")))) }
		assertThrows(IllegalArgumentException::class.java) { parsePlaylistPage(page(JSONArray().put(row()).put(row()))) }
		for (id in listOf("0", "-1", "https://test", "1:2")) {
			assertThrows(IllegalArgumentException::class.java) { parsePlaylistPage(page(JSONArray().put(row().put("id", id)))) }
		}
	}
	@Test fun validatesPaginationAndSanitizesArtwork() {
		for (next in listOf("0", "-1", "bad", "3")) {
			assertThrows(IllegalArgumentException::class.java) { parsePlaylistPage(page().put("total", 3).put("next", next)) }
		}
		assertNull(parsePlaylistPage(page(JSONArray().put(row().put("artwork", "file:///secret")))).playlists.single().artwork)
	}
}
