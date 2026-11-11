package dev.vernal.vkplayer.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

sealed interface VkMusicProbeResult {
    data class Available(
        val libraryCount: Int,
        val containsStreamUrl: Boolean,
    ) : VkMusicProbeResult

    data class Denied(val code: Int) : VkMusicProbeResult
}

/**
 * A read-only capability probe using audio.get with count=1.
 *
 * It does not impersonate official clients, bypass access restrictions,
 * download media, or persist potentially protected stream URLs.
 */
class VkMusicAccessProbe(
    private val client: OkHttpClient = OkHttpClient(),
    private val endpoint: HttpUrl = "https://api.vk.com/method/audio.get".toHttpUrl(),
) {
    suspend fun check(token: String): VkMusicProbeResult = withContext(Dispatchers.IO) {
        require(token.isNotBlank()) { "Войдите в VK для проверки." }
        val body = FormBody.Builder()
            .add("access_token", token)
            .add("count", "1")
            .add("v", "5.199")
            .build()
        val request = Request.Builder().url(endpoint).post(body).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("VK API: HTTP ${response.code}.")
            val json = try {
                JSONObject(response.body?.string().orEmpty())
            } catch (_: Exception) {
                throw IOException("VK вернул некорректный ответ.")
            }
            parse(json)
        }
    }

    companion object {
        internal fun parse(json: JSONObject): VkMusicProbeResult {
            json.optJSONObject("error")?.let {
                return VkMusicProbeResult.Denied(it.optInt("error_code", -1))
            }
            val result = json.optJSONObject("response")
                ?: throw IOException("VK не вернул ответ для музыкальной библиотеки.")
            val items = result.optJSONArray("items")
                ?: throw IOException("VK вернул неизвестный формат медиатеки.")
            val canStream = (0 until items.length()).any { index ->
                items.optJSONObject(index)?.optString("url")?.startsWith("https://") == true
            }
            return VkMusicProbeResult.Available(result.optInt("count", 0), canStream)
        }
    }
}


/** Explain the exact VK API error without implying that changing scope always solves it. */
fun describeMusicProbeDenial(code: Int): String = when (code) {
    3 -> "VK API вернул код 3: неизвестный метод audio.get. " +
        "Метод отсутствует или недоступен в текущем API. Изменение прав VK ID не гарантирует доступ."
    5 -> "VK API вернул код 5: ошибка авторизации. Проверьте сессию VK."
    7, 15, 201 -> "VK API отклонил доступ к аудиозаписям (код $code). " +
        "Проверьте права приложения, но доступ может быть закрыт самой платформой."
    1051 -> "VK API вернул код 1051: метод недоступен текущему типу токена или профиля приложения."
    else -> "VK API отклонил запрос audio.get (код $code). Возможности этого метода не подтверждены."
}
