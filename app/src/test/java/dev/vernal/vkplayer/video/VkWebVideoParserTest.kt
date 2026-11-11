package dev.vernal.vkplayer.video

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class VkWebVideoParserTest {
    @Test
    fun parseJavascriptResultDeduplicatesAndRejectsUnsafeLinks() {
        val items = JSONArray()
        items.put(JSONObject().put("url", "https://vk.com/video-12_34?tracking=1")
            .put("title", "  Тест   видео  ")
            .put("thumbnail", "https://example.com/cover.jpg")
            .put("duration", "12:03"))
        items.put(JSONObject().put("url", "https://vk.com/video-12_34?tracking=2")
            .put("title", "Дубликат"))
        items.put(JSONObject().put("url", "https://vk.com.evil.example/video-12_34")
            .put("title", "Фишинг"))
        items.put(JSONObject().put("url", "javascript:alert(1)")
            .put("title", "XSS"))
        val encoded = JSONObject.quote(items.toString())
        val result = VkWebVideoParser.fromJavascriptResult(encoded)
        assertEquals(1, result.size)
        assertEquals("https://vk.com/video-12_34", result[0].pageUrl)
        assertEquals("Тест видео", result[0].title)
        assertEquals("12:03", result[0].duration)
    }

    @Test
    fun recognizesClipAndQueryBasedVideoLinks() {
        assertEquals("https://vk.com/clip123_456",
            VkWebVideoParser.normalizeVideoPageUrl("https://vk.com/clip123_456?utm=1"))
        assertEquals("https://vk.com/video?z=video-1_32",
            VkWebVideoParser.normalizeVideoPageUrl("https://vk.com/video?z=video-1_32&ref=search"))
        assertNull(VkWebVideoParser.normalizeVideoPageUrl("https://vk.com/video?q=cats"))
        assertNull(VkWebVideoParser.normalizeVideoPageUrl("http://vk.com/video-1_2"))
        assertNull(VkWebVideoParser.normalizeVideoPageUrl("https://evil.example/video-1_2"))
    }

    @Test
    fun handlesEmptyAndInvalidJavascriptResponses() {
        assertTrue(VkWebVideoParser.fromJavascriptResult("null").isEmpty())
        assertTrue(VkWebVideoParser.fromJavascriptResult("bad").isEmpty())
        assertTrue(VkWebVideoParser.fromJavascriptResult("\"[]\"").isEmpty())
    }
}
