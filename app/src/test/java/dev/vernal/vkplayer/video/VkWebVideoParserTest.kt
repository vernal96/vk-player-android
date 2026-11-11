package dev.vernal.vkplayer.video

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class VkWebVideoParserTest {

    @Test
    fun diagnosticsShowOnlySearchContext() {
        val payload = JSONObject()
            .put("searchValue", "%EF%F3%F7")
            .put("urlQuery", "пучков")
            .put("siteHost", "vkvideo.ru")
            .put("pagePath", "/")
            .put("searchInputFound", true)
            .put("cards", JSONArray())
        val scan = VkWebVideoParser.scanFromJavascriptResult(
            JSONObject.quote(payload.toString())
        )!!
        val summary = scan.safeDiagnostic("пучков")
        assertTrue(summary.contains("vkvideo.ru/"))
        assertTrue(summary.contains("%EF%F3%F7"))
        assertTrue(summary.contains("URL q: пучков"))
    }

    @Test
    fun searchSnapshotRejectsEscapedCp1251Query() {
        val payload = JSONObject().put("searchValue", "%EF%F3%F7%EA%EE%E2")
            .put("urlQuery", "пучков")
            .put("cards", JSONArray().put(JSONObject()
                .put("url", "https://vkvideo.ru/video-12_34")
                .put("title", "Не тот результат")))
        val raw = JSONObject.quote(payload.toString())
        val scan = VkWebVideoParser.scanFromJavascriptResult(raw)!!
        assertEquals(1, scan.videos.size)
        assertFalse(scan.matchesRequestedQuery("пучков"))
    }

    @Test
    fun searchSnapshotAcceptsCyrillicFromVisibleField() {
        val payload = JSONObject().put("searchValue", "Пучков")
            .put("urlQuery", "пучков")
            .put("cards", JSONArray())
        val scan = VkWebVideoParser.scanFromJavascriptResult(JSONObject.quote(payload.toString()))!!
        assertTrue(scan.matchesRequestedQuery("пучков"))
        assertFalse(scan.matchesRequestedQuery("другое"))
    }

    @Test
    fun landingPageTextAloneDoesNotProveSearchWasSubmitted() {
        val landing = JSONObject().put("searchValue", "пучков")
            .put("pagePath", "/").put("siteHost", "vkvideo.ru")
            .put("cards", JSONArray())
        val snapshot = VkWebVideoParser.scanFromJavascriptResult(
            JSONObject.quote(landing.toString())
        )!!
        assertFalse(snapshot.matchesRequestedQuery("пучков"))
    }

    @Test
    fun urlAndSearchFieldMustBothAgree() {
        val changed = JSONObject().put("searchValue", "%EF%F3")
            .put("urlQuery", "пучков").put("pagePath", "/")
            .put("cards", JSONArray())
        val snapshot = VkWebVideoParser.scanFromJavascriptResult(
            JSONObject.quote(changed.toString())
        )!!
        assertFalse(snapshot.matchesRequestedQuery("пучков"))
    }

    @Test
    fun searchSnapshotRequiresKnownSearchContext() {
        val payload = JSONObject().put("cards", JSONArray())
        val scan = VkWebVideoParser.scanFromJavascriptResult(JSONObject.quote(payload.toString()))!!
        assertFalse(scan.matchesRequestedQuery("пучков"))
    }

    @Test
    fun mergingNewPagesAvoidsDuplicatesAndUpdatesMissingMetadata() {
        val first = listOf(
            VkWebVideo("https://vk.com/video1_1", "Видео VK", null, null),
            VkWebVideo("https://vk.com/video1_2", "Второе", null, null),
        )
        val next = listOf(
            VkWebVideo("https://vk.com/video1_1", "Первое", "https://example.com/a.jpg", "01:20"),
            VkWebVideo("https://vk.com/video1_3", "Третье", null, null),
        )
        val result = mergeWebVideoResults(first, next)
        assertEquals(3, result.size)
        assertEquals(listOf("Первое", "Второе", "Третье"), result.map { it.title })
        assertEquals("01:20", result.first().duration)
        assertEquals("https://example.com/a.jpg", result.first().thumbnail)
    }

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
