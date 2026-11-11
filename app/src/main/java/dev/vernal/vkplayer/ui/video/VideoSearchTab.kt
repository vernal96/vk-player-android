package dev.vernal.vkplayer.ui.video

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.vernal.vkplayer.video.VkWebVideo
import dev.vernal.vkplayer.video.mergeWebVideoResults
import dev.vernal.vkplayer.video.vkPublicVideoSearchUrl
import dev.vernal.vkplayer.video.vkStandaloneVideoSearchUrl
import kotlinx.coroutines.flow.collectLatest

/**
 * A real native results list. WebView lives in the background only as a DOM
 * source, and remains alive while we request more results through page scrolling.
 */
@Composable
fun VideoSearchTab() {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var activeQuery by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<VkWebVideo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var loadMoreRequests by remember { mutableIntStateOf(0) }
    var lastLoadRequestedForSize by remember { mutableIntStateOf(-1) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<VkWebVideo?>(null) }
    var showWebFallback by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun search() {
        val clean = query.trim()
        if (clean.isEmpty()) return
        items = emptyList()
        loadError = null
        selected = null
        showWebFallback = false
        isLoading = true
        lastLoadRequestedForSize = -1
        loadMoreRequests = 0
        activeQuery = clean
        generation++
    }

    LaunchedEffect(listState, activeQuery, generation, items.size, isLoading) {
        if (activeQuery == null || items.isEmpty() || isLoading) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collectLatest { lastVisible ->
                if (lastVisible >= items.lastIndex - 4 &&
                    lastLoadRequestedForSize != items.size
                ) {
                    lastLoadRequestedForSize = items.size
                    loadMoreRequests++
                    isLoading = true
                }
            }
    }

    fun openExternally(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        val search = activeQuery
        if (search != null) {
            key(generation) {
                VkVideoSearchWorker(
                    query = search,
                    requestMore = loadMoreRequests,
                    onItems = { additional ->
                        items = mergeWebVideoResults(items, additional)
                        loadError = null
                    },
                    onLoading = { busy -> isLoading = busy },
                    onError = { message -> loadError = message },
                    modifier = Modifier.fillMaxSize().alpha(0.01f),
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Поиск VK Видео") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = { search() }, enabled = query.isNotBlank()) {
                        Icon(Icons.Default.Search, contentDescription = "Найти")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                modifier = Modifier.weight(1f),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items, key = { it.pageUrl }) { video ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selected = video },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = video.thumbnail,
                                contentDescription = null,
                                modifier = Modifier.size(width = 112.dp, height = 72.dp),
                                contentScale = ContentScale.Crop,
                            )
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    video.title,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                video.duration?.let {
                                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Icon(Icons.Default.PlayArrow, contentDescription = "Смотреть")
                        }
                    }
                }
                if (isLoading) {
                    item("loading") {
                        Box(Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (items.isEmpty() && activeQuery != null) {
                    item("empty") {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                loadError?.takeIf { it.isNotBlank() }
                                    ?: "Карточки пока не найдены. Возможно, VK изменил страницу.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            androidx.compose.material3.OutlinedButton(
                                onClick = { showWebFallback = true },
                            ) {
                                Text("Открыть веб-поиск VK")
                            }
                            loadError?.takeIf { it.isNotBlank() }?.let { diagnostic ->
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(
                                            Context.CLIPBOARD_SERVICE
                                        ) as ClipboardManager
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText("VK search diagnostic", diagnostic)
                                        )
                                    },
                                ) {
                                    Text("Скопировать диагностику")
                                }
                            }
                        }
                    }
                }
            }
        }

        val fallbackQuery = activeQuery
        if (showWebFallback && fallbackQuery != null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                VkVideoBrowser(
                    url = vkStandaloneVideoSearchUrl(fallbackQuery),
                    onClose = { showWebFallback = false },
                    onExtracted = { collected ->
                        items = mergeWebVideoResults(items, collected)
                        showWebFallback = false
                        loadError = null
                    },
                    onOpenExternally = {
                        openExternally(vkStandaloneVideoSearchUrl(fallbackQuery))
                    },
                )
            }
        }

        val selectedVideo = selected
        if (selectedVideo != null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                VkVideoBrowser(
                    url = selectedVideo.pageUrl,
                    onClose = { selected = null },
                    onOpenExternally = { openExternally(selectedVideo.pageUrl) },
                )
            }
        }
    }
}
