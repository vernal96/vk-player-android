package dev.vernal.vkplayer.web

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WebStreamParserTest {
	private val page = "https://vkvideo.ru/video-1_2"
	private fun scan(data: JSONObject) = WebStreamParser.parse(JSONObject.quote(data.toString()), page, "test-agent")

	@Test fun acceptsHlsWithSignedQueryAndPreservesPosition() {
		val url = "https://sun1.vkuser.net/video/master.m3u8?sig=a%2Bb&expires=1234"
		val result = scan(JSONObject().put("url", url).put("title", "Видео").put("position", 42.5)) as StreamScan.Ready
		assertEquals(url, result.stream.url)
		assertEquals("application/x-mpegURL", result.stream.mimeType)
		assertEquals(42500L, result.stream.positionMs)
		assertEquals(page, result.stream.pageUrl)
	}

	@Test fun acceptsAudioAndExtensionlessTypedManifest() {
		val data = JSONObject().put("url", "https://psv4.vkuseraudio.net/stream?key=x")
			.put("mime", "application/x-mpegURL").put("video", false).put("artist", "Автор")
		val stream = (scan(data) as StreamScan.Ready).stream
		assertFalse(stream.isVideo)
		assertEquals("Автор", stream.artist)
		assertEquals("application/x-mpegURL", stream.mimeType)
	}

	@Test fun rejectsUnsupportedUrlsAndDrm() {
		listOf("http://vk.com/a.mp3", "https://vk.com.evil.test/a.mp3", "https://evilvk.com/a.mp3",
			"https://127.0.0.1/a.mp3", "file:///sdcard/a.mp3", "blob:https://vk.com/id",
			"https://user:pass@vk.com/a.mp3", "https://vk.com:8443/a.mp3").forEach { url ->
			assertTrue(url, scan(JSONObject().put("url", url)) is StreamScan.Unavailable)
		}
		assertTrue(scan(JSONObject().put("url", "https://vk.com/a.mp3").put("drm", true)) is StreamScan.Unavailable)
	}

	@Test fun rejectsUntrustedSourceAndMalformedPayloads() {
		val raw = JSONObject.quote(JSONObject().put("url", "https://vk.com/a.mp3").toString())
		assertTrue(WebStreamParser.parse(raw, "https://example.com", "ua") is StreamScan.Unavailable)
		listOf(null, "null", "[]", "no json", "x".repeat(100001)).forEach {
			assertTrue(WebStreamParser.parse(it, page, "ua") is StreamScan.Unavailable)
		}
	}

	@Test fun clampsInvalidPositionAndTitle() {
		val result = scan(JSONObject().put("url", "https://vk.com/a.mp3")
			.put("position", -1).put("title", "x".repeat(500))) as StreamScan.Ready
		assertEquals(0L, result.stream.positionMs)
		assertEquals(250, result.stream.title.length)
	}

	@Test fun validatesEveryQualityVariant() {
		val data = JSONObject("""{"url":"https://sun1.vkuser.net/master.m3u8","variants":[
			{"url":"https://sun1.vkuser.net/720.mp4","mime":"video/mp4","height":720},
			{"url":"https://sun1.vkuser.net/master.m3u8","mime":"application/x-mpegURL"},
			{"url":"https://evil.test/a.mp4","height":1080},
			{"url":"http://sun1.vkuser.net/a.mp4","height":480}] }""")
		val variants = (scan(data) as StreamScan.Ready).stream.variants
		assertEquals(2, variants.size)
		assertEquals(720, variants.first().height)
		assertTrue(variants.last().adaptive)
	}
}
