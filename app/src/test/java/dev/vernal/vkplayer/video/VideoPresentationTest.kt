package dev.vernal.vkplayer.video

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoPresentationTest {
	@Test fun preservesPublicationAndClipKindWhileMerging() {
		val items = VkWebVideoParser.fromJsonArray("""[
			{"url":"https://vkvideo.ru/video-1_2","title":"Video","publication":"1 день назад","duration":"1:02"},
			{"url":"https://vkvideo.ru/clip-1_3","title":"Clip","kind":"clip"}]
		""")
		assertEquals("1 день назад", items[0].publication)
		assertEquals(VideoKind.CLIP, items[1].kind)
		val merged = mergeWebVideoResults(items, listOf(items[0].copy(publication = null, thumbnail = "https://img.test/new.jpg")))
		assertEquals(2, merged.size)
		assertEquals("1 день назад", merged[0].publication)
	}
	@Test fun sortIsPartOfSearchIdentityAndUrl() {
		assertTrue(vkPublicVideoSearchUrl("Природа", VideoSort.NEWEST).endsWith("sort=date"))
		assertTrue(vkPublicVideoSearchUrl("Природа", VideoSort.LONGEST).endsWith("sort=duration"))
		val scan = VkWebVideoParser.scanFromJavascriptResult(JSONObject.quote("""{"cards":[],"urlQuery":"Природа","searchValue":"Природа","sort":"date"}"""))!!
		assertTrue(scan.matchesRequestedQuery("Природа", VideoSort.NEWEST))
		assertFalse(scan.matchesRequestedQuery("Природа", VideoSort.RELEVANCE))
		assertFalse(scan.matchesRequestedQuery("Другое", VideoSort.NEWEST))
	}
	@Test fun normalizesSearchClipLinkAndDropsTracking() {
		assertEquals("https://vkvideo.ru/clip-1_3", VkWebVideoParser.normalizeVideoPageUrl("https://vkvideo.ru/search/clip-1_3?block_id=tracking"))
	}
}
