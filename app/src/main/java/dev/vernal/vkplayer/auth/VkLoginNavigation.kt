package dev.vernal.vkplayer.auth

import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

const val VK_WEB_LOGIN_URL = "https://vk.com/login"

internal val VK_ACCOUNT_HOSTS = setOf("vk.com", "vk.ru", "www.vk.com", "www.vk.ru", "m.vk.com", "m.vk.ru")

/** Only the authenticated VK page can report a handoff. Cookies stay in WebView. */
data class VkWebLoginIdentity(val accountId: String, val origin: String, val userAgent: String)

internal fun vkAccountOrigin(value: String): String? {
	val url = value.toHttpUrlOrNull() ?: return null
	if (!isTrustedVkLoginUrl(value) || url.host !in VK_ACCOUNT_HOSTS) return null
	return "https://${url.host}"
}

fun isTrustedVkLoginUrl(value: String): Boolean {
	val url = value.toHttpUrlOrNull() ?: return false
	if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
	return isTrustedVkWebsiteUrl(value) || url.host in setOf("oauth.vk.com", "oauth.vk.ru")
}

/** Follow only the HTTPS browser fallback, never arbitrary Intent components or extras. */
fun vkLoginFallback(value: String): String? {
	if (!value.startsWith("intent:") || value.length > 32_768) return null
	val extras = value.substringAfter("#Intent;", "").substringBeforeLast(";end", "")
	val fields = extras.split(';').filter { it.startsWith("S.browser_fallback_url=") }
	if (fields.size != 1) return null
	val decoded = runCatching { URLDecoder.decode(fields.single().substringAfter('='), "UTF-8") }.getOrNull()
	return decoded?.takeIf(::isTrustedVkLoginUrl)
}

fun desktopVkUserAgent(original: String): String {
	val version = Regex("Chrome/([0-9.]+)").find(original)?.groupValues?.get(1) ?: "124.0.0.0"
	return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"
}
