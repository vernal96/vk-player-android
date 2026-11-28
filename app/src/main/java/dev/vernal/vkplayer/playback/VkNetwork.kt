package dev.vernal.vkplayer.playback

import android.webkit.CookieManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import dev.vernal.vkplayer.web.WebStream
import dev.vernal.vkplayer.web.isAllowedStreamUrl
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

@UnstableApi
object VkNetwork {
	private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
		.followSslRedirects(false)
		.cookieJar(object : CookieJar {
			override fun loadForRequest(url: HttpUrl): List<Cookie> = CookieManager.getInstance()
				.getCookie(url.toString()).orEmpty().split(';').mapNotNull { Cookie.parse(url, it.trim()) }
			override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
				cookies.forEach { CookieManager.getInstance().setCookie(url.toString(), it.toString()) }
			}
		})
		.addNetworkInterceptor { chain ->
			if (!isAllowedStreamUrl(chain.request().url.toString())) throw IOException("Unsupported media origin")
			chain.proceed(chain.request())
		}.build()

	fun factory(stream: WebStream): OkHttpDataSource.Factory {
		val page = stream.pageUrl.toHttpUrl()
		return OkHttpDataSource.Factory(client).setUserAgent(stream.userAgent).setDefaultRequestProperties(mapOf(
			"Referer" to stream.pageUrl, "Origin" to "${page.scheme}://${page.host}"))
	}
}
