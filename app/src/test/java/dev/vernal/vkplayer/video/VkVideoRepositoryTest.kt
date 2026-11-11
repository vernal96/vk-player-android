package dev.vernal.vkplayer.video

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VkVideoRepositoryTest {
    @Test
    fun trustedPlayerUrlsRejectHttpAndUntrustedSubdomains() {
        assertTrue(isTrustedPlayerUrl("https://vk.com/video_ext.php?oid=1&id=2"))
        assertTrue(isTrustedPlayerUrl("https://vkvideo.ru/video1_2"))
        assertFalse(isTrustedPlayerUrl("http://vk.com/video_ext.php"))
        assertFalse(isTrustedPlayerUrl("https://vk.com.evil.example/video"))
        assertFalse(isTrustedPlayerUrl("javascript:alert(1)"))
    }

    @Test
    fun websiteAllowsOnlyExactVkAndIdentityHosts() {
        assertTrue(isTrustedVkWebsiteUrl("https://m.vkvideo.ru/video"))
        assertTrue(isTrustedVkWebsiteUrl("https://m.vk.com/video"))
        assertTrue(isTrustedVkWebsiteUrl("https://id.vk.ru/auth"))
        assertTrue(isTrustedVkWebsiteUrl("https://login.vk.com/"))
        assertFalse(isTrustedVkWebsiteUrl("http://id.vk.ru/auth"))
        assertFalse(isTrustedVkWebsiteUrl("https://id.vk.ru.evil.example/"))
        assertFalse(isTrustedVkWebsiteUrl("https://vk.com.evil.example/"))
        assertFalse(isTrustedVkWebsiteUrl("intent://video"))
    }

    @Test
    fun parsePageReturnsOnlyValidEntriesAndLargestThumbnail() {
        val json = JSONObject("""
          {
            "response": {
              "count": 21,
              "items": [
                {
                  "id": 5, "owner_id": -42, "title": "Видео",
                  "duration": 63, "player": "https://vk.com/video_ext.php?oid=-42&id=5",
                  "image": [
                    {"width": 120, "url": "https://example.com/small.jpg"},
                    {"width": 800, "url": "https://example.com/big.jpg"}
                  ]
                },
                {"id": 0, "owner_id": 12}
              ]
            }
          }
        """)
        val page = VkVideoRepository.parseSearchResponse(json)
        assertEquals(21, page.totalCount)
        assertEquals(1, page.items.size)
        assertEquals("-42_5", page.items.single().id)
        assertEquals("https://example.com/big.jpg", page.items.single().thumbnail)
        assertEquals("https://vk.com/video-42_5", page.items.single().pageUrl)
    }

    @Test
    fun error1051ExplainsProfileTypeRatherThanTokenExpiration() {
        val error = assertThrows(VkApiException::class.java) {
            VkVideoRepository.parseSearchResponse(JSONObject("""
                {"error":{"error_code":1051,"error_msg":"Method is not available for this profile type"}}
            """))
        }
        assertTrue(error.message!!.contains("тип"))
        assertFalse(error.message!!.contains("истёк"))
    }

    @Test
    fun recognizesVkvideoRootSearchButRejectsUnrelatedPages() {
        assertTrue(isVkVideoSearchPageUrl("https://vkvideo.ru/?q=%D0%BF%D1%83%D1%87%D0%BA%D0%BE%D0%B2"))
        assertTrue(isVkVideoSearchPageUrl("https://vkvideo.ru/"))
        assertTrue(isVkVideoSearchPageUrl("https://vk.com/video?q=music"))
        assertFalse(isVkVideoSearchPageUrl("https://id.vk.ru/auth"))
        assertFalse(isVkVideoSearchPageUrl("https://vk.com/feed"))
        assertFalse(isVkVideoSearchPageUrl("http://vkvideo.ru/?q=music"))
        assertFalse(isVkVideoSearchPageUrl("https://vkvideo.ru.evil.example/?q=music"))
    }

    @Test
    fun vkvideoStandaloneSearchUsesUtf8() {
        val url = vkStandaloneVideoSearchUrl("пучков")
        assertEquals("https://vkvideo.ru/?q=%D0%BF%D1%83%D1%87%D0%BA%D0%BE%D0%B2", url)
        assertEquals("пучков", url.toHttpUrl().queryParameter("q"))
    }

    @Test
    fun russianSearchQueryIsEncodedAsUtf8AndNotCp1251() {
        val url = vkPublicVideoSearchUrl("пучков")
        assertEquals("https://vk.com/video?q=%D0%BF%D1%83%D1%87%D0%BA%D0%BE%D0%B2", url)
        assertEquals("пучков", url.toHttpUrl().queryParameter("q"))
        assertFalse(url.contains("%EF%F3"))
    }

    @Test
    fun publicSearchLinkEncodesQueryWithoutTokens() {
        val url = vkPublicVideoSearchUrl("  кот & пёс  ")
        assertEquals("https://vk.com/video?q=%D0%BA%D0%BE%D1%82%20%26%20%D0%BF%D1%91%D1%81", url)
        assertFalse(url.contains("access_token"))
    }

    @Test
    fun vkApiErrorDoesNotExposeServerDetails() {
        val e = assertThrows(VkApiException::class.java) {
            VkVideoRepository.parseSearchResponse(JSONObject("""
                {"error":{"error_code":5,"error_msg":"private-secret-in-server-message"}}
            """))
        }
        assertEquals(5, e.apiCode)
        assertFalse(e.message!!.contains("private-secret"))
    }

    @Test
    fun searchSendsTokenInPostBodyAndSupportsPages() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"response":{"count":22,"items":[]}}"""))
            val repo = VkVideoRepository(
                client = OkHttpClient(),
                endpoint = server.url("/method/video.search"),
            )
            val result = repo.search("top-secret-token", "Привет", page = 1)
            assertEquals(22, result.totalCount)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertFalse(request.requestUrl.toString().contains("top-secret-token"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("access_token=top-secret-token"))
            assertTrue(body.contains("offset=20"))
        } finally {
            server.shutdown()
        }
    }
}
