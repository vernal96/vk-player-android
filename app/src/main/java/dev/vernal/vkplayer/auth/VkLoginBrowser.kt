package dev.vernal.vkplayer.auth

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONTokener

/** All login windows share Android's cookie store; no credentials cross a JS bridge. */
class VkLoginBrowser(
	context: Context,
	private val onLoading: (Boolean) -> Unit,
	private val onMessage: (String?) -> Unit,
	private val onSignedIn: (VkWebLoginIdentity) -> Unit,
) : FrameLayout(context) {
	private val windows = mutableListOf<WebView>()
	private val sessionChecks = mutableSetOf<WebView>()
	private val handler = Handler(Looper.getMainLooper())
	private var released = false
	private var completed = false
	private val sessionCheck = object : Runnable {
		override fun run() {
			if (released || completed) return
			windows.toList().forEach(::checkSession)
			handler.postDelayed(this, 1200)
		}
	}

	init {
		CookieManager.getInstance().setAcceptCookie(true)
		createWindow()
		handler.post(sessionCheck)
	}

	private fun createWindow(): WebView = WebView(context).apply {
		settings.javaScriptEnabled = true
		settings.domStorageEnabled = true
		settings.allowFileAccess = false
		settings.allowContentAccess = false
		settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
		settings.mediaPlaybackRequiresUserGesture = true
		settings.userAgentString = desktopVkUserAgent(settings.userAgentString)
		settings.useWideViewPort = true
		settings.loadWithOverviewMode = true
		settings.setSupportZoom(true)
		settings.builtInZoomControls = true
		settings.displayZoomControls = false
		settings.setSupportMultipleWindows(true)
		settings.javaScriptCanOpenWindowsAutomatically = false
		// VK ID is embedded on a different VK origin during QR/phone login.
		CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
		webViewClient = object : WebViewClient() {
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
				val target = request.url.toString()
				if (!request.isForMainFrame && request.url.scheme == "https") return false
				if (target == "about:blank" || isTrustedVkLoginUrl(target)) return false
				val fallback = vkLoginFallback(target)
				if (fallback != null && isTrustedVkLoginUrl(view.url.orEmpty())) view.loadUrl(fallback)
				else {
					onLoading(false)
					onMessage("Не удалось продолжить этот переход. Выберите на странице «Другие способы входа» или нажмите «Повторить вход».")
				}
				return true
			}
			override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
				if (released) return
				onLoading(true); onMessage(null)
			}
			override fun onPageFinished(view: WebView, url: String?) {
				if (released) return
				onLoading(false)
				if (url?.toHttpUrlOrNull()?.encodedPath == "/badbrowser.php") {
					onMessage("VK не поддерживает установленную версию браузера. Обновите Android System WebView через магазин приложений, затем заново откройте VK Player.")
				}
				CookieManager.getInstance().flush()
				checkSession(view)
			}
			override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
				if (!released && request.isForMainFrame) {
					onLoading(false)
					onMessage("Страница входа не загрузилась. Проверьте сеть, обновите Android System WebView и повторите вход.")
				}
			}
			override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
				if (!released && request.isForMainFrame) {
					onLoading(false)
					onMessage("Сайт VK не открыл страницу входа (HTTP ${response.statusCode}). Повторите попытку.")
				}
			}
		}
		webChromeClient = object : WebChromeClient() {
			override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
				if (released || !isUserGesture || !isTrustedVkLoginUrl(view.url.orEmpty()) || windows.size >= 3) {
					onMessage("Окно входа не открылось. Повторите нажатие на странице VK.")
					return false
				}
				val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
				transport.webView = createWindow()
				resultMsg.sendToTarget()
				return true
			}
			override fun onCloseWindow(window: WebView) { closeWindow(window) }
		}
		windows.lastOrNull()?.visibility = GONE
		windows.add(this)
		this@VkLoginBrowser.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
	}

	private fun checkSession(view: WebView) {
		if (released || completed) return
		val origin = vkAccountOrigin(view.url.orEmpty()) ?: return
		if (!sessionChecks.add(view)) return
		view.evaluateJavascript("""(() => {
			const id = Number(window.vk?.id);
			return Number.isSafeInteger(id) && id > 0 && location.origin === ${JSONObject.quote(origin)} ? String(id) : null;
		})()""") { result ->
			sessionChecks.remove(view)
			if (released || completed || view !in windows || vkAccountOrigin(view.url.orEmpty()) != origin) return@evaluateJavascript
			val id = runCatching { JSONTokener(result ?: "null").nextValue() as? String }.getOrNull()
				?.takeIf { it.matches(Regex("[1-9][0-9]*")) } ?: return@evaluateJavascript
			completed = true
			CookieManager.getInstance().flush()
			onSignedIn(VkWebLoginIdentity(id, origin, view.settings.userAgentString))
		}
	}

	private fun closeWindow(view: WebView) {
		if (windows.size < 2 || view !in windows) return
		sessionChecks.remove(view)
		windows.remove(view); removeView(view); view.stopLoading(); view.destroy()
		windows.lastOrNull()?.apply { visibility = VISIBLE; requestFocus(); checkSession(this) }
	}

	fun back(): Boolean {
		val view = windows.lastOrNull() ?: return false
		if (view.canGoBack()) { view.goBack(); return true }
		if (windows.size > 1) { closeWindow(view); return true }
		return false
	}

	fun retry() {
		completed = false
		while (windows.size > 1) closeWindow(windows.last())
		onMessage(null)
		windows.firstOrNull()?.loadUrl(VK_WEB_LOGIN_URL)
		handler.removeCallbacks(sessionCheck)
		handler.post(sessionCheck)
	}

	fun resume() { windows.forEach { it.onResume() } }
	fun pause() { windows.forEach { it.onPause() }; CookieManager.getInstance().flush() }
	fun release() {
		released = true
		handler.removeCallbacksAndMessages(null)
		removeAllViews()
		windows.forEach { it.stopLoading(); it.destroy() }
		windows.clear()
		sessionChecks.clear()
	}
}
