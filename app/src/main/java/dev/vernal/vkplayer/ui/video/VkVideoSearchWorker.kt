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
import dev.vernal.vkplayer.video.VkWebVideo
import dev.vernal.vkplayer.video.VkWebVideoParser
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl
import dev.vernal.vkplayer.video.isVkVideoSearchPageUrl
import dev.vernal.vkplayer.video.vkPublicVideoSearchUrl
import org.json.JSONObject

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
    var correctionAttempted by remember { mutableStateOf(false) }
    var foundAny by remember { mutableStateOf(false) }
    var rejectedWrongQuery by remember { mutableStateOf(false) }
    var disposed by remember { mutableStateOf(false) }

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
            if (snapshot != null && snapshot.matchesRequestedQuery(query)) {
                if (snapshot.videos.isNotEmpty()) {
                    foundAny = true
                    onItemsLatest(snapshot.videos)
                }
            } else if (snapshot != null) {
                // Never show popular/recommended videos as search results if
                // VK has displayed literal CP1251 escapes such as %EF%F3.
                rejectedWrongQuery = true
            }
            if (finalScan) {
                if (!foundAny) {
                    onErrorLatest(
                        if (rejectedWrongQuery)
                            "VK исказил поисковый запрос. Откройте веб-поиск " +
                                "и проверьте значение в строке поиска."
                        else
                            "Не удалось прочитать результаты VK. " +
                                "Можно открыть веб-поиск для проверки страницы."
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
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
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

                        // Some VK page variants rewrite the input with legacy
                        // percent escapes. Repair the displayed search field
                        // with actual Unicode input once per search, if needed.
                        if (!correctionAttempted) {
                            correctionAttempted = true
                            // The search form can mount *after* onPageFinished.
                            // Recheck a few times; the JS only acts on malformed values.
                            listOf(300L, 1700L, 3200L).forEach { delay ->
                                handler.postDelayed({
                                    if (!disposed && browser === view && currentEpoch == epoch) {
                                        view.evaluateJavascript(correctQueryScript, null)
                                    }
                                }, delay)
                            }
                        }
                        scheduleScans(view, currentEpoch)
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
                loadUrl(vkPublicVideoSearchUrl(query))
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
        if (view != null && requestMore > lastMoreRequest && !disposed) {
            lastMoreRequest = requestMore
            onLoadingLatest(true)
            val currentEpoch = epoch
            advanceSearch(view, currentEpoch)
        }
    }
}
