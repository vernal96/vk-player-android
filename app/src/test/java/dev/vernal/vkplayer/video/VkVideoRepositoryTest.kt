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
