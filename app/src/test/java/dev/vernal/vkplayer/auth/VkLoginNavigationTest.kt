package dev.vernal.vkplayer.auth

import org.junit.Assert.*
import org.junit.Test

class VkLoginNavigationTest {
	@Test fun recognizesAuthenticatedVkPagesButNotLoginServiceOrigins() {
		assertEquals("https://vk.ru", vkAccountOrigin("https://vk.ru/feed"))
		assertEquals("https://m.vk.ru", vkAccountOrigin("https://m.vk.ru/feed"))
		assertNull(vkAccountOrigin("https://id.vk.ru/auth"))
		assertNull(vkAccountOrigin("https://vk.ru.evil.test/feed"))
	}

	@Test fun allowsExplicitVkAuthOriginsOnly() {
		listOf("https://vk.com/login", "https://id.vk.ru/auth", "https://login.vk.com/", "https://oauth.vk.ru/authorize").forEach {
			assertTrue(it, isTrustedVkLoginUrl(it))
		}
		listOf("http://vk.com/", "https://id.vk.ru.evil.test/", "https://user:pass@vk.com/", "https://vk.com:8443/", "file:///sdcard/auth.html").forEach {
			assertFalse(it, isTrustedVkLoginUrl(it))
		}
	}
	@Test fun acceptsOnlyTrustedBrowserFallbackAndIgnoresIntentComponents() {
		val intent = "intent://auth#Intent;scheme=vk;component=evil/.Activity;S.browser_fallback_url=https%3A%2F%2Fid.vk.ru%2Fauth%3Fstate%3Da%252Bb;end"
		assertEquals("https://id.vk.ru/auth?state=a%2Bb", vkLoginFallback(intent))
		assertNull(vkLoginFallback(intent.replace("id.vk.ru", "evil.test")))
		assertNull(vkLoginFallback(intent.replace("https%3A", "http%3A")))
		assertNull(vkLoginFallback("vk://auth"))
		assertNull(vkLoginFallback("intent://auth#Intent;S.browser_fallback_url=%xx;end"))
	}
	@Test fun rejectsAmbiguousFallbacks() {
		assertNull(vkLoginFallback("intent://auth#Intent;S.browser_fallback_url=https%3A%2F%2Fvk.com;S.browser_fallback_url=https%3A%2F%2Fid.vk.ru;end"))
	}
	@Test fun desktopAgentPreservesInstalledWebViewVersion() {
		val result = desktopVkUserAgent("Mozilla/5.0 (Linux; Android 11; wv) Chrome/123.0.1.2 Mobile Safari/537.36")
		assertTrue(result.contains("Chrome/123.0.1.2"))
		assertFalse(result.contains("Android"))
		assertFalse(result.contains("wv"))
	}
}
