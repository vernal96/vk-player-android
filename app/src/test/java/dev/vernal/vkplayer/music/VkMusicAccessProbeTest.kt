package dev.vernal.vkplayer.music

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VkMusicAccessProbeTest {
    @Test
    fun accessDeniedReturnsCodeWithoutExposingToken() {
        val result = VkMusicAccessProbe.parse(JSONObject("""
            {"error": {"error_code": 15, "error_msg": "Access denied"}}
        """))
        assertEquals(VkMusicProbeResult.Denied(15), result)
    }

    @Test
    fun code3IsNotExplainedAsMissingPermission() {
        val text = describeMusicProbeDenial(3)
        assertTrue(text.contains("неизвестный метод"))
        assertFalse(text.contains("требует отдельного разрешения"))
    }

    @Test
    fun detectsLibraryCountAndOptionalStream() {
        val result = VkMusicAccessProbe.parse(JSONObject("""
            {"response": {"count": 183, "items": [{"id": 4, "url": "https://host/audio"}]}}
        """))
        assertEquals(VkMusicProbeResult.Available(183, true), result)
    }

    @Test
    fun sendsOnlyOneAudioRequestAsPost() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"error":{"error_code":15}}"""))
            val probe = VkMusicAccessProbe(
                client = OkHttpClient(),
                endpoint = server.url("/method/audio.get")
            )
            val result = probe.check("my-secret-token")
            assertEquals(VkMusicProbeResult.Denied(15), result)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertFalse(request.requestUrl.toString().contains("my-secret-token"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("count=1"))
            assertTrue(body.contains("access_token=my-secret-token"))
        } finally {
            server.shutdown()
        }
    }
}
