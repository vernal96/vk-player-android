package dev.vernal.vkplayer.ui.video

import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.vernal.vkplayer.ui.theme.PlayerHeader
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.video.VkWebVideo
import dev.vernal.vkplayer.video.VkWebVideoParser
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import dev.vernal.vkplayer.web.StreamScan
import dev.vernal.vkplayer.web.WebStream
import dev.vernal.vkplayer.web.WebStreamParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun VkVideoBrowser(
	url: String,
	onClose: () -> Unit,
	onOpenExternally: () -> Unit,
	onExtracted: ((List<VkWebVideo>) -> Unit)? = null,
	onStream: ((WebStream) -> Unit)? = null,
) {
	var webView by remember { mutableStateOf<WebView?>(null) }
	var loading by remember { mutableStateOf(true) }
	var message by remember { mutableStateOf<String?>(null) }
	var extracting by remember { mutableStateOf(false) }
	var disposed by remember { mutableStateOf(false) }
	var epoch by remember { mutableIntStateOf(0) }
	val context = LocalContext.current
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	val onStreamLatest by rememberUpdatedState(onStream)
	val cardScript = remember { context.assets.open("vk_video_extract.js").bufferedReader().use { it.readText() } }
	val mediaScript = remember { context.assets.open("vk_media_extract.js").bufferedReader().use { it.readText() } }
	val pauseScript = remember { context.assets.open("vk_media_pause.js").bufferedReader().use { it.readText() } }
	val observerScript = remember { context.assets.open("vk_media_observe.js").bufferedReader().use { it.readText() } }

	fun transfer() {
		val view = webView ?: return
		val page = view.url ?: return
		if (!isTrustedVkWebsiteUrl(page) || extracting) return
		val generation = epoch
		extracting = true
		message = null
		view.evaluateJavascript(mediaScript) { raw ->
			if (disposed || webView !== view || generation != epoch) return@evaluateJavascript
			extracting = false
			when (val result = WebStreamParser.parse(raw, page, view.settings.userAgentString)) {
				is StreamScan.Ready -> {
					view.evaluateJavascript(pauseScript, null)
					onStreamLatest?.invoke(result.stream)
				}
				is StreamScan.Unavailable -> message = result.message
			}
		}
	}

	fun back() {
		val view = webView
		if (view?.canGoBack() == true) view.goBack() else onClose()
	}
	BackHandler(onBack = ::back)
	DisposableEffect(lifecycle, webView) {
		val view = webView
		val observer = LifecycleEventObserver { _, event ->
			when (event) {
				Lifecycle.Event.ON_RESUME -> view?.onResume()
				Lifecycle.Event.ON_PAUSE -> {
					view?.evaluateJavascript(pauseScript, null)
					view?.onPause()
				}
				else -> Unit
			}
		}
		lifecycle.addObserver(observer)
		onDispose { lifecycle.removeObserver(observer) }
	}
	DisposableEffect(Unit) {
		disposed = false
		onDispose { disposed = true }
	}

	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)) {
		PlayerPanel(Modifier.fillMaxWidth()) {
			Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
				PlayerHeader("VK", leading = {
					FilledTonalIconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
				}) {
					IconButton(onClick = { webView?.reload() }) { Icon(Icons.Default.Refresh, "Обновить страницу") }
					IconButton(onClick = onOpenExternally) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Открыть в браузере") }
					TextButton(onClick = onClose, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Закрыть") }
				}
				if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
				if (onStream != null) {
					Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Text("Откройте материал и нажмите «В плеер».",
							Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant)
						Button(onClick = ::transfer, enabled = !loading && !extracting) {
							Text(if (extracting) "Поиск…" else "В плеер")
						}
					}
				}
				message?.let {
					Text(it, Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
						style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
					val embed = vkEmbedUrl(webView?.url.orEmpty())
					if (embed != null) TextButton(onClick = { webView?.loadUrl(embed) }) { Text("Открыть отдельный плеер VK") }
				}
				if (onExtracted != null) {
					TextButton(enabled = !loading && !extracting, onClick = {
						val view = webView ?: return@TextButton
						val generation = epoch
						extracting = true
						view.evaluateJavascript(cardScript) { raw ->
							if (disposed || generation != epoch) return@evaluateJavascript
							extracting = false
							val items = VkWebVideoParser.fromJavascriptResult(raw)
							if (items.isEmpty()) message = "Карточки пока не найдены. Дождитесь загрузки сайта."
							else onExtracted(items)
						}
					}) { Text("Показать найденное списком") }
				}
			}
		}
		AndroidView(
			modifier = Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.extraLarge),
			factory = { ctx ->
				WebView(ctx).apply {
					settings.javaScriptEnabled = true
					settings.domStorageEnabled = true
					settings.mediaPlaybackRequiresUserGesture = true
					settings.allowFileAccess = false
					settings.allowContentAccess = false
					settings.javaScriptCanOpenWindowsAutomatically = false
					settings.setSupportMultipleWindows(false)
					settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
					if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
						WebViewCompat.addDocumentStartJavaScript(this, observerScript, setOf(
							"https://vk.com", "https://m.vk.com", "https://vk.ru", "https://m.vk.ru",
							"https://vkvideo.ru", "https://www.vkvideo.ru", "https://m.vkvideo.ru",
						))
					}
					webChromeClient = WebChromeClient()
					webViewClient = object : WebViewClient() {
						override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
							request.isForMainFrame && !isTrustedVkWebsiteUrl(request.url.toString())

						override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
							epoch++
							extracting = false
							loading = true
							message = null
						}

						override fun onPageFinished(view: WebView, url: String?) {
							loading = false
							if (isTrustedVkWebsiteUrl(url.orEmpty())) view.evaluateJavascript(observerScript, null)
						}

						override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
							if (request.isForMainFrame) {
								loading = false
								message = "Не удалось загрузить VK. Проверьте сеть и обновите страницу."
							}
						}
					}
					webView = this
					if (isTrustedVkWebsiteUrl(url)) loadUrl(url)
					else { loading = false; message = "Поддерживаются только HTTPS-страницы VK." }
				}
			},
			onRelease = { view ->
				epoch++
				webView = null
				view.stopLoading()
				view.loadUrl("about:blank")
				view.destroy()
			},
		)
	}
}

/** The official embed can expose a stream when the main SPA uses a cross-origin frame. */
fun vkEmbedUrl(value: String): String? {
	if (!isTrustedVkWebsiteUrl(value)) return null
	val page = value.toHttpUrlOrNull() ?: return null
	val selectedPath = page.queryParameter("z")?.let { "/" + it.substringBefore('/') } ?: page.encodedPath
	val match = Regex("^/(?:video|clip)(-?\\d+)_(\\d+)$").find(selectedPath) ?: return null
	return page.newBuilder().host("vk.com").encodedPath("/video_ext.php").query(null)
		.addQueryParameter("oid", match.groupValues[1])
		.addQueryParameter("id", match.groupValues[2])
		.build().toString()
}
