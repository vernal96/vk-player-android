package dev.vernal.vkplayer.ui.video

import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl

/**
 * Temporary, browser-based VK Video search.
 *
 * This WebView is *not* a background media engine. Future screen-off audio/video
 * requires an authorized stream played by the shared Media3 PlaybackService.
 */
@Composable
fun VkVideoBrowser(
    url: String,
    onClose: () -> Unit,
    onOpenExternally: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) {
            view.goBack()
            canGoBack = view.canGoBack()
        } else {
            onClose()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = {
                val view = webView
                if (view?.canGoBack() == true) {
                    view.goBack()
                    canGoBack = view.canGoBack()
                } else {
                    onClose()
                }
            }) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
            }
            Text(
                if (canGoBack) "VK Видео — просмотр" else "Поиск VK Видео",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(onClick = onOpenExternally) {
                Icon(Icons.Default.OpenInNew, contentDescription = "Открыть в VK Видео")
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        pageError?.let { error ->
            Text(
                error,
                modifier = Modifier.padding(12.dp),
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                onClick = onOpenExternally,
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text("Открыть в VK Видео") }
        }
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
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
                            favicon: Bitmap?,
                        ) {
                            loading = true
                            pageError = null
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            canGoBack = view.canGoBack()
                        }

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError,
                        ) {
                            if (request.isForMainFrame) {
                                loading = false
                                pageError = "Не удалось загрузить страницу VK Видео. " +
                                    "Можно открыть поиск во внешнем приложении."
                            }
                        }
                    }
                    webView = this
                    loadUrl(url)
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            onRelease = { view ->
                webView = null
                view.stopLoading()
                view.loadUrl("about:blank")
                view.destroy()
            },
        )
    }
}
