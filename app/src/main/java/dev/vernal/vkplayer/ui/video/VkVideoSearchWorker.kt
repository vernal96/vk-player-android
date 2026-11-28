package dev.vernal.vkplayer.ui.video

import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import dev.vernal.vkplayer.video.VkWebVideo
import dev.vernal.vkplayer.video.VideoSort
import dev.vernal.vkplayer.video.VkWebVideoParser
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import dev.vernal.vkplayer.video.isVkVideoSearchPageUrl
import dev.vernal.vkplayer.video.vkPublicVideoSearchUrl
import org.json.JSONObject
import org.json.JSONTokener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Loads an official VK video search page in a single persistent WebView, scans
 * the DOM after dynamic rendering, and scrolls it when the native list nears
 * its end. No cookies, private API calls, or media URLs are extracted.
 *
 * This WebView is not a streaming/player service and is removed when the tab
 * leaves composition. The callback data consists only of page metadata.
 */
@Composable
fun VkVideoSearchWorker(
    query: String,
    sort: VideoSort = VideoSort.RELEVANCE,
    requestMore: Int,
    onItems: (List<VkWebVideo>) -> Unit,
    onLoading: (Boolean) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val onItemsLatest by rememberUpdatedState(onItems)
    val onLoadingLatest by rememberUpdatedState(onLoading)
    val onErrorLatest by rememberUpdatedState(onError)
    val extractor = remember(context) {
        context.assets.open("vk_video_extract.js").bufferedReader().use { it.readText() }
    }
    val nextPageScript = remember(context) {
        context.assets.open("vk_video_next.js").bufferedReader().use { it.readText() }
    }
    val correctQueryScript = remember(context, query) {
        val source = context.assets.open("vk_video_correct_query.js")
            .bufferedReader().use { it.readText() }
        source.replace("__EXPECTED_QUERY_JSON__", JSONObject.quote(query))
    }
    val handler = remember { Handler(Looper.getMainLooper()) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var lastMoreRequest by remember { mutableIntStateOf(0) }
    var epoch by remember { mutableIntStateOf(0) }
    var searchStarted by remember { mutableStateOf(false) }
    var fallbackOpened by remember { mutableStateOf(false) }
    var searchAttempts by remember { mutableIntStateOf(0) }
    var foundAny by remember { mutableStateOf(false) }
    var lastDiagnostic by remember { mutableStateOf<String?>(null) }
    var disposed by remember { mutableStateOf(false) }
    var correctedSortHost by remember { mutableStateOf<String?>(null) }

    fun isSearchPage(view: WebView): Boolean =
        view.url?.let(::isVkVideoSearchPageUrl) == true

    fun scan(view: WebView, currentEpoch: Int, finalScan: Boolean) {
        if (disposed || browser !== view || epoch != currentEpoch) return
        if (!isSearchPage(view)) {
            if (finalScan) {
                val current = view.url.orEmpty()
                if (isTrustedVkWebsiteUrl(current)) {
                    onErrorLatest("VK перенаправил поиск на другую страницу. " +
                        "Откройте веб-поиск, чтобы проверить адрес или войти на сайте.")
                } else {
                    onErrorLatest("VK открыл неизвестный адрес вместо страницы поиска.")
                }
                onLoadingLatest(false)
            }
            return
        }
        view.evaluateJavascript(extractor) { raw ->
            if (disposed || browser !== view || epoch != currentEpoch) return@evaluateJavascript
            val snapshot = VkWebVideoParser.scanFromJavascriptResult(raw)
            if (snapshot != null && snapshot.matchesRequestedQuery(query, sort)) {
                if (snapshot.videos.isNotEmpty()) {
                    foundAny = true
                    onItemsLatest(snapshot.videos)
                }
            } else if (snapshot != null) {
                // Don't call every mismatch an encoding error. This may be
                // the wrong search input or a VK landing page instead.
                lastDiagnostic = snapshot.safeDiagnostic(query)
            }
            if (finalScan) {
                if (!foundAny && !fallbackOpened) {
                    fallbackOpened = true
                    view.loadUrl(vkPublicVideoSearchUrl(query, sort))
                    return@evaluateJavascript
                }
                if (!foundAny) {
                    onErrorLatest(
                        "Не удалось подтвердить выдачу по запросу. " +
                            (lastDiagnostic ?: "Поисковая форма VK не дала результатов.")
                    )
                }
                onLoadingLatest(false)
            }
        }
    }

    fun scheduleScans(view: WebView, currentEpoch: Int) {
        listOf(1300L, 3300L, 5800L, 9000L).forEachIndexed { index, delay ->
            handler.postDelayed({
                scan(view, currentEpoch, index == 3)
            }, delay)
        }
    }

    fun advanceSearch(view: WebView, currentEpoch: Int) {
        // VK's feed may need several intersection/scroll events before
        // another batch is mounted. Capture the DOM between each attempt,
        // even when the site's list is virtualized.
        listOf(0L, 2000L, 4500L, 7500L).forEachIndexed { index, delay ->
            handler.postDelayed({
                if (disposed || browser !== view || epoch != currentEpoch) return@postDelayed
                view.evaluateJavascript(nextPageScript) {
                    if (disposed || browser !== view || epoch != currentEpoch) {
                        return@evaluateJavascript
                    }
                    handler.postDelayed({
                        scan(view, currentEpoch, finalScan = index == 3)
                    }, 900L)
                }
            }, delay)
        }
    }

    DisposableEffect(handler) {
        disposed = false
        onDispose {
            disposed = true
            epoch++
            handler.removeCallbacksAndMessages(null)
        }
    }

    AndroidView(
        modifier = modifier.clearAndSetSemantics { hideFromAccessibility() },
        factory = { ctx ->
            WebView(ctx).apply {
                // This is a DOM worker behind the native list. Exposing its
                // virtual nodes can obscure Compose cards in accessibility.
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                val chromeVersion = Regex("Chrome/([0-9.]+)").find(settings.userAgentString)?.groupValues?.get(1) ?: "124.0.0.0"
                settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mediaPlaybackRequiresUserGesture = true
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean {
                        if (!request.isForMainFrame) return false
                        return !isTrustedVkWebsiteUrl(request.url.toString())
                    }

                    override fun onPageStarted(
                        view: WebView,
                        url: String?,
                        favicon: android.graphics.Bitmap?,
                    ) {
                        epoch++
                        onLoadingLatest(true)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        val currentEpoch = epoch
                        // A trusted VKVideo root URL is a valid search route.
                        // For other VK redirects, still scan after dynamic
                        // rendering before reporting that no results appeared.
                        if (!isTrustedVkWebsiteUrl(view.url.orEmpty())) {
                            onErrorLatest("Страница поиска перешла на неизвестный адрес.")
                            onLoadingLatest(false)
                            return
                        }

                        val currentUrl = view.url.orEmpty()
                        // VK's desktop-to-mobile redirect preserves q but can
                        // drop sort. Reapply it on the final trusted search host.
                        val address = currentUrl.toHttpUrlOrNull()
                        if (address != null && isSearchPage(view) &&
                            address.queryParameter("q") == query &&
                            address.queryParameter("sort")?.takeIf { it.isNotBlank() } != sort.parameter &&
                            correctedSortHost != address.host
                        ) {
                            correctedSortHost = address.host
                            view.loadUrl(address.newBuilder().removeAllQueryParameters("sort")
                                .apply { sort.parameter?.let { addQueryParameter("sort", it) } }.build().toString())
                            return
                        }
                        // When VK navigates after submitting the search form,
                        // don't resubmit on every onPageFinished callback.
                        if (!searchStarted && currentUrl.contains("?q=")) {
                            searchStarted = true
                        }
                        if (searchStarted) {
                            scheduleScans(view, currentEpoch)
                        } else {
                            // Start on VK's homepage and type the actual
                            // Unicode string through its own search control.
                            // That avoids guessing VK's query-string encoding.
                            listOf(350L, 1400L, 2700L, 4100L).forEachIndexed { index, delay ->
                                handler.postDelayed({
                                    if (disposed || browser !== view ||
                                        currentEpoch != epoch || searchStarted
                                    ) return@postDelayed
                                    searchAttempts++
                                    view.evaluateJavascript(correctQueryScript) { raw ->
                                        if (disposed || browser !== view ||
                                            currentEpoch != epoch
                                        ) return@evaluateJavascript
                                        val status = runCatching {
                                            JSONTokener(raw).nextValue() as? String
                                        }.getOrNull().orEmpty()
                                        if (status in setOf(
                                                "already-searching",
                                                "form-submitted",
                                                "button-clicked",
                                                "field-updated",
                                            )
                                        ) {
                                            searchStarted = true
                                            scheduleScans(view, currentEpoch)
                                        } else if (index == 3 && !fallbackOpened) {
                                            fallbackOpened = true
                                            searchStarted = true
                                            view.loadUrl(vkPublicVideoSearchUrl(query, sort))
                                        }
                                    }
                                }, delay)
                            }
                        }
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame) {
                            onErrorLatest("Не удалось открыть VK Видео. Проверьте подключение.")
                            onLoadingLatest(false)
                        }
                    }
                }
                browser = this
                // Prefer VK's own search UI. Loading a prebuilt Unicode URL
                // is only a fallback when no search form can be found.
                loadUrl(if (sort == VideoSort.RELEVANCE) "https://vkvideo.ru/" else vkPublicVideoSearchUrl(query, sort))
            }
        },
        onRelease = { view ->
            handler.removeCallbacksAndMessages(null)
            browser = null
            view.stopLoading()
            view.loadUrl("about:blank")
            view.destroy()
        },
    )

    LaunchedEffect(browser, requestMore) {
        val view = browser
        if (view != null && requestMore > lastMoreRequest && !disposed && searchStarted) {
            lastMoreRequest = requestMore
            onLoadingLatest(true)
            val currentEpoch = epoch
            advanceSearch(view, currentEpoch)
        }
    }
}
