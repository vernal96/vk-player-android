package dev.vernal.vkplayer.video

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VkVideoSearchCatalogTest {
	@Test fun separatesClipsAndJoinsCatalogVideosInSiteOrder() {
		val page = parseVideoSearch(JSONObject("""{
			"catalog":{"default_section":"section","sections":[{"id":"section","next_from":"cursor one",
				"blocks":[{"id":"clips","data_type":"videos","layout":{"name":"short_video_slider"},
					"videos_ids":["-5_3"],"next_from":"clip cursor"},
					{"data_type":"catalog_videos","videos_ids":["-2_2","-2_1","-2_2"]}]}]},
			"catalog_videos":[{"video":{"id":1,"owner_id":-2,"title":"First","date":1700000000}},
				{"video":{"id":2,"owner_id":-2,"title":"Second","duration":72}}],
			"videos":[{"id":3,"owner_id":-5,"type":"short_video","description":"A clip","duration":10,"date":1700000001,
				"image":[{"url":"https://example.com/wide.jpg","width":480,"height":270},
					{"url":"https://example.com/tall.jpg","width":300,"height":534}]}]
		}"""))
		assertEquals(listOf("A clip", "Second", "First"), page.items.map { it.title })
		assertEquals("https://vk.com/clip-5_3", page.items.first().pageUrl)
		assertEquals("https://example.com/tall.jpg", page.items.first().thumbnail)
		assertEquals(Instant.ofEpochSecond(1700000001), page.items.first().publishedAt)
		assertEquals("1:12", page.items[1].duration)
		assertEquals(Instant.ofEpochSecond(1700000000), page.items.last().publishedAt)
		assertNull(page.items[1].publishedAt)
		assertEquals(VideoCursor("section", "cursor one"), page.videos)
	}

	@Test fun continuationIncludesOnlyRegularVideosEvenWhenVkReturnsMoreClips() {
		val page = parseVideoSearch(JSONObject("""{
			"section":{"id":"section","next_from":"cursor two","blocks":[
				{"layout":{"name":"short_video_slider"},"videos_ids":["-5_4"]},
				{"videos_ids":["-5_5","-5_6"]}
			]},
			"videos":[{"owner_id":-5,"id":4,"title":"From clip block"},
				{"owner_id":-5,"id":5,"type":"short_video","title":"Clip in regular block"},
				{"owner_id":-5,"id":6,"title":"Video"}]
		}"""), continuation = true)
		assertEquals(listOf("Video"), page.items.map { it.title })
		assertEquals(VideoCursor("section", "cursor two"), page.videos)
	}
}
