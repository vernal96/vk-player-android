package dev.vernal.vkplayer.web

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import kotlin.coroutines.resume

/** A serialized, muted website session owned by the app, independent of any Activity. */
class VkWebSession(private val context: Context, private val playback: Boolean = true) {
	private val mutex = Mutex()
	private var browser: WebView? = null
	private var loadedUrl: String? = null
	private var generation = 0

	suspend fun <T> use(url: String, reload: Boolean = false, block: suspend (WebView) -> T): T = withContext(Dispatchers.Main.immediate) {
		mutex.withLock {
			try {
				withTimeout(45_000) {
					require(isTrustedVkWebsiteUrl(url))
					if (reload) reset()
					val view = browser ?: create().also { browser = it }
					if (loadedUrl != url) {
						var finished = false
						view.webViewClient = object : WebViewClient() {
							override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
								request.isForMainFrame && !isTrustedVkWebsiteUrl(request.url.toString())
							override fun onPageFinished(view: WebView, url: String?) { finished = true }
						}
						view.loadUrl(url)
						while (!finished) delay(100)
						loadedUrl = url
					}
					block(view)
				}
			} catch (error: Exception) {
				reset()
				if (error is kotlinx.coroutines.TimeoutCancellationException) throw IOException("VK долго не отвечает. Проверьте сеть и повторите попытку.")
				throw error
			}
		}
	}

	private fun create(): WebView = WebView(context.applicationContext).apply {
		settings.javaScriptEnabled = true
		settings.domStorageEnabled = true
		settings.allowFileAccess = false
		settings.allowContentAccess = false
		settings.mediaPlaybackRequiresUserGesture = !playback
		settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
		val version = Regex("Chrome/([0-9.]+)").find(settings.userAgentString)?.groupValues?.get(1) ?: "124.0.0.0"
		settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"
		if (!playback) return@apply
		val observe = context.assets.open("vk_media_observe.js").bufferedReader().use { it.readText() }
		// Resolver pages only supply transport URLs. Starting even muted WebView
		// audio steals Android audio focus from the native queue.
		val mute = context.assets.open("vk_media_silent.js").bufferedReader().use { it.readText() }
		if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
			WebViewCompat.addDocumentStartJavaScript(this, mute + observe,
				setOf("https://vk.com", "https://vk.ru", "https://vkvideo.ru", "https://www.vkvideo.ru"))
		} else {
			destroy()
			throw IOException("Обновите Android System WebView, чтобы открыть медиатеку VK.")
		}
		measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
			android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY))
		layout(0, 0, 1080, 1920)
	}

	fun reset() {
		generation++
		browser?.apply { stopLoading(); destroy() }
		browser = null
		loadedUrl = null
	}

	suspend fun promise(view: WebView, expression: String): JSONObject {
		val id = ++generation
		view.evaluateJavascript("window.__vkNativeResult=null;Promise.resolve().then(function(){return $expression}).then(function(value){window.__vkNativeResult={id:$id,value:value}},function(error){window.__vkNativeResult={id:$id,error:String(error.message||'WEB_ERROR')}});", null)
		while (true) {
			delay(100)
			val raw = evaluate(view, "JSON.stringify(window.__vkNativeResult)")
			val decoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: continue
			val result = runCatching { JSONObject(decoded) }.getOrNull() ?: continue
			if (result.optInt("id") != id) continue
			view.evaluateJavascript("if(window.__vkNativeResult?.id===$id) window.__vkNativeResult=null", null)
			if (result.has("error")) throw VkWebException(result.optString("error"))
			return result.getJSONObject("value")
		}
	}

	companion object {
		suspend fun evaluate(view: WebView, script: String): String = suspendCancellableCoroutine { continuation ->
			view.evaluateJavascript(script) { if (continuation.isActive) continuation.resume(it ?: "null") }
		}
	}
}

class VkWebException(val code: String) : IOException(when (code) {
	"LOGIN_REQUIRED", "ACCOUNT_CHANGED" -> "Войдите в нужный аккаунт VK и повторите запрос."
	"VERIFICATION_REQUIRED" -> "VK просит подтвердить вход. Откройте VK в разделе «Аккаунт»."
	"RATE_LIMITED" -> "VK временно ограничил частоту запросов. Повторите позже."
	"TRACK_UNAVAILABLE", "DRM", "STREAM_UNAVAILABLE", "UNSUPPORTED_STREAM" -> "Этот трек сейчас недоступен для воспроизведения."
	"INCOMPLETE_CATALOG", "REPEATED_PAGE" -> "VK вернул неполный список. Сохранённые данные доступны. Повторите обновление."
	"MUSIC_SECTION", "PLAYLIST_SECTION", "INVALID_RESPONSE", "BAD_TRACK", "BAD_PLAYLIST" ->
		"Не удалось прочитать список VK. Повторите обновление."
	"SESSION_UNAVAILABLE", "API_SESSION_UNAVAILABLE" -> "Не удалось подключиться к сеансу VK. Проверьте сеть или войдите заново."
	"VIDEO_RESPONSE" -> "Не удалось прочитать результаты поиска VK. Повторите запрос."
	else -> "VK не обработал запрос. Повторите попытку."
})
