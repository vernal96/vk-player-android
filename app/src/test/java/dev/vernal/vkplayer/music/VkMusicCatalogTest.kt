package dev.vernal.vkplayer.music

import dev.vernal.vkplayer.web.VkWebException
import dev.vernal.vkplayer.web.VkWebsiteApi
import dev.vernal.vkplayer.web.parseAjaxResponse
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class VkMusicCatalogTest {
	private class Website(var raw: String) : VkWebsiteApi {
		lateinit var request: Map<String, String>
		lateinit var action: String
		override suspend fun identity(refresh: Boolean) = "42"
		override suspend fun ajax(account: String, action: String, parameters: Map<String, String>): JSONArray {
			assertEquals("42", account)
			request = parameters
			this.action = action
			return parseAjaxResponse(raw)
		}
		override suspend fun api(account: String, method: String, parameters: Map<String, String>): Any = error("unexpected")
	}

	@Test fun libraryReadsMetadataWithoutPlaybackAndFollowsOffsets() = runBlocking {
		val website = Website("""{"payload":[0,[{"list":[[10,-5,"", "Song","Artist",120]],"totalCount":2,"hasMore":1,"nextOffset":1},"ignored template"]]}""")
		val repository = VkMusicCatalog(website) { it }
		val first = repository.tracks("42", "42", "-1", "", null)
		assertEquals("-5_10", first.tracks.single().id)
		assertEquals("1", first.next)
		assertEquals("load_section", website.action)
		assertEquals("-1", website.request["playlist_id"])
		website.raw = """{"payload":[0,[{"list":[[11,-5,"","","",0]],"totalCount":2,"hasMore":0,"nextOffset":""}]]}"""
		val last = repository.tracks("42", "42", "-1", "", first.next)
		assertEquals("1", website.request["offset"])
		assertEquals("Недоступный трек", last.tracks.single().title)
		assertNull(last.next)
	}

	@Test fun skippedPositionsUseSiteCursorAndExplicitEnd() = runBlocking {
		val website = Website("""{"payload":[0,[{"list":[[10,-5]],"totalCount":20,"hasMore":true,"nextOffset":12}]]}""")
		val catalog = VkMusicCatalog(website) { it }
		val first = catalog.tracks("42", "42", "-1", "", null)
		assertEquals("12", first.next)
		website.raw = """{"payload":[0,[{"list":[[11,-5]],"totalCount":20,"hasMore":false}]]}"""
		val last = catalog.tracks("42", "42", "-1", "", first.next)
		assertNull(last.next)
		assertEquals("-5_11", last.tracks.single().id)
	}

	@Test fun savedPlaylistUsesOriginalOwnerAndAccessHash() = runBlocking {
		val website = Website("""{"payload":[0,[[{"id":3,"owner_id":-9,"title":"Saved","size":0,"access_hash":"key"}],1]]}""")
		val catalog = VkMusicCatalog(website) { it }
		val playlist = catalog.playlists("42", null).playlists.single()
		assertEquals("42", playlist.accountId)
		assertEquals("-9_3", playlist.key)
		website.raw = """{"payload":[0,[{"list":[],"totalCount":0,"hasMore":false}]]}"""
		val page = catalog.tracks(playlist.accountId, playlist.ownerId, playlist.id, playlist.accessKey.orEmpty(), null)
		assertEquals("-9", website.request["owner_id"])
		assertEquals("key", website.request["access_hash"])
		assertTrue(page.tracks.isEmpty())
	}

	@Test fun incompleteSectionAndExpiredSessionAreDistinctFromAnEmptyLibrary() {
		val website = Website("""{"payload":[0,[{"list":[],"totalCount":4}]]}""")
		val repository = VkMusicCatalog(website) { it }
		fun errorCode(): String = assertThrows(VkWebException::class.java) {
			runBlocking { repository.tracks("42", "42", "-1", "", null) }
		}.code
		assertEquals("INCOMPLETE_CATALOG", errorCode())
		website.raw = """{"payload":[3,[]]}"""
		assertEquals("LOGIN_REQUIRED", errorCode())
	}
}
