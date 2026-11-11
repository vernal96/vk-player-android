package dev.vernal.vkplayer.ui

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import dev.vernal.vkplayer.BuildConfig
import dev.vernal.vkplayer.music.LocalAudioLibrary
import dev.vernal.vkplayer.music.LocalTrack
import dev.vernal.vkplayer.music.VkMusicAccessProbe
import dev.vernal.vkplayer.music.VkMusicProbeResult
import dev.vernal.vkplayer.music.describeMusicProbeDenial
import dev.vernal.vkplayer.playback.PlaybackService
import dev.vernal.vkplayer.video.VkVideo
import dev.vernal.vkplayer.video.VkVideoRepository
import dev.vernal.vkplayer.video.VkApiException
import dev.vernal.vkplayer.video.isTrustedPlayerUrl
import dev.vernal.vkplayer.video.vkPublicVideoSearchUrl
import dev.vernal.vkplayer.ui.video.VkVideoBrowser
import dev.vernal.vkplayer.video.VkWebVideo
import android.webkit.WebResourceRequest
import kotlinx.coroutines.launch

private enum class Tab { MUSIC, VIDEO, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerApp(
    accessToken: String?,
    accountName: String?,
    authError: String?,
    authBusy: Boolean,
    onLogin: () -> Unit,
    onRefreshSession: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.MUSIC) }
    var mediaController by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.onSuccess { mediaController = it }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            mediaController = null
            MediaController.releaseFuture(future)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VK Player", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = tab == Tab.MUSIC,
                    onClick = { tab = Tab.MUSIC },
                    label = { Text("Музыка") },
                    icon = { Icon(Icons.Default.MusicNote, contentDescription = null) },
                )
                NavigationBarItem(
                    selected = tab == Tab.VIDEO,
                    onClick = { tab = Tab.VIDEO },
                    label = { Text("Видео") },
                    icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null) },
                )
                NavigationBarItem(
                    selected = tab == Tab.SETTINGS,
                    onClick = { tab = Tab.SETTINGS },
                    label = { Text("Аккаунт") },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.MUSIC -> MusicTab(mediaController, accessToken)
                Tab.VIDEO -> VideoTab(mediaController, accessToken, onLogin, onRefreshSession, authBusy)
                Tab.SETTINGS -> AccountTab(accessToken, accountName, authError, authBusy, onLogin, onLogout)
            }
        }
    }
}

@Composable
private fun MusicTab(controller: MediaController?, accessToken: String?) {
    val context = LocalContext.current
    val library = remember { LocalAudioLibrary(context) }
    var tracks by remember { mutableStateOf(library.list()) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentTitle by remember { mutableStateOf("Нет воспроизведения") }
    val musicProbe = remember { VkMusicAccessProbe() }
    val probeScope = rememberCoroutineScope()
    var probing by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(accessToken) { probeResult = null }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) tracks = library.add(uris)
    }

    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                currentTitle = item?.mediaMetadata?.title?.toString() ?: "Нет воспроизведения"
            }
        }
        controller?.let {
            it.addListener(listener)
            isPlaying = it.isPlaying
            currentTitle = it.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Нет воспроизведения"
        }
        onDispose { controller?.removeListener(listener) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Моя музыка", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Интеграция с музыкальной библиотекой VK пока не подтверждена. " +
                "Плеер уже поддерживает ваши локальные аудиофайлы.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        if (accessToken != null) {
            OutlinedButton(onClick = {
                probeScope.launch {
                    probing = true
                    probeResult = null
                    try {
                        probeResult = when (val result = musicProbe.check(accessToken)) {
                            is VkMusicProbeResult.Available ->
                                "Метод audio.get доступен. В библиотеке треков: ${result.libraryCount}. " +
                                    if (result.containsStreamUrl) {
                                        "URL в ответе есть; воспроизведение ещё не проверено."
                                    } else {
                                        "URL потока в ответе нет."
                                    }
                            is VkMusicProbeResult.Denied ->
                                describeMusicProbeDenial(result.code)
                        }
                    } catch (_: Exception) {
                        probeResult = "Не удалось проверить аудио API. Проверьте подключение к интернету."
                    } finally {
                        probing = false
                    }
                }
            }, enabled = !probing) {
                Text(if (probing) "Проверка..." else "Проверить доступ к VK Музыке")
            }
            probeResult?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { picker.launch(arrayOf("audio/*")) }) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("Добавить аудиофайлы")
        }
        Spacer(Modifier.height(16.dp))
        Text("Локальная библиотека · ${tracks.size}", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        if (tracks.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Добавьте несколько треков для проверки плеера.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(tracks, key = { _, track -> track.uri }) { index, track ->
                    ListItem(
                        headlineContent = {
                            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = { Text("Файл на устройстве") },
                        leadingContent = {
                            Icon(Icons.Default.MusicNote, contentDescription = null)
                        },
                        modifier = Modifier.clickable { playTrack(controller, tracks, index) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = null)
                Text(
                    currentTitle,
                    Modifier.weight(1f).padding(start = 12.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { controller?.seekToPreviousMediaItem() }) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий")
                }
                IconButton(onClick = {
                    if (isPlaying) controller?.pause() else controller?.play()
                }) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Пауза" else "Играть"
                    )
                }
                IconButton(onClick = { controller?.seekToNextMediaItem() }) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Следующий")
                }
            }
        }
    }
}

private fun playTrack(controller: MediaController?, tracks: List<LocalTrack>, index: Int) {
    if (controller == null) return
    val items = tracks.map {
        MediaItem.Builder()
            .setUri(Uri.parse(it.uri))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).build())
            .build()
    }
    controller.setMediaItems(items, index, 0L)
    controller.prepare()
    controller.play()
}

@Composable
private fun VideoTab(
    controller: MediaController?,
    accessToken: String?,
    onLogin: () -> Unit,
    onRefreshSession: () -> Unit,
    authBusy: Boolean,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var videos by remember { mutableStateOf<List<VkVideo>>(emptyList()) }
    var page by remember { mutableStateOf(0) }
    var totalCount by remember { mutableStateOf(0) }
    var requiresRefresh by remember { mutableStateOf(false) }
    var apiSearchBlocked by remember { mutableStateOf(false) }
    var browserError by remember { mutableStateOf<String?>(null) }
    var embeddedSearchUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var webResults by remember { mutableStateOf<List<VkWebVideo>>(emptyList()) }
    var selectedWebVideo by remember { mutableStateOf<VkWebVideo?>(null) }
    var localVideoStatus by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<VkVideo?>(null) }
    val repo = remember { VkVideoRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val localVideoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            if (controller == null) {
                localVideoStatus = "Плеер ещё не подключён. Повторите попытку."
            } else {
                val item = MediaItem.Builder()
                    .setUri(uri)
                    .setMediaMetadata(
                        MediaMetadata.Builder().setTitle("Звук из локального видео").build()
                    )
                    .build()
                controller.setMediaItem(item)
                controller.prepare()
                controller.play()
                localVideoStatus = "Воспроизведение звука из видео запущено в Media3. " +
                    "Заблокируйте экран для проверки. Управление доступно в уведомлении и разделе «Музыка»."
            }
        }
    }

    LaunchedEffect(accessToken) {
        videos = emptyList()
        selected = null
        page = 0
        totalCount = 0
        requiresRefresh = false
        apiSearchBlocked = false
        browserError = null
        error = null
    }

    fun searchPage(targetPage: Int) {
        if (accessToken == null || query.isBlank() || loading || apiSearchBlocked) return
        scope.launch {
            loading = true
            error = null
            requiresRefresh = false
            try {
                val result = repo.search(accessToken, query, targetPage)
                videos = result.items
                totalCount = result.totalCount
                page = targetPage
            } catch (e: VkApiException) {
                error = e.message
                requiresRefresh = e.apiCode == 5
                if (e.apiCode == 1051 || e.apiCode == 3) apiSearchBlocked = true
            } catch (e: Exception) {
                error = e.message ?: "Неизвестная ошибка VK API."
            } finally {
                loading = false
            }
        }
    }

    if (selectedWebVideo != null) {
        val video = selectedWebVideo!!
        VkVideoBrowser(
            url = video.pageUrl,
            onClose = { selectedWebVideo = null },
            onOpenExternally = {
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(video.pageUrl))
                            .addCategory(Intent.CATEGORY_BROWSABLE)
                    )
                } catch (_: android.content.ActivityNotFoundException) {
                    browserError = "На устройстве не найден браузер."
                }
            },
        )
        return
    }

    if (embeddedSearchUrl != null) {
        val searchUrl = embeddedSearchUrl!!
        VkVideoBrowser(
            url = searchUrl,
            onClose = { embeddedSearchUrl = null },
            onExtracted = { extracted ->
                webResults = extracted
                embeddedSearchUrl = null
            },
            onOpenExternally = {
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl))
                            .addCategory(Intent.CATEGORY_BROWSABLE)
                    )
                    browserError = null
                } catch (_: android.content.ActivityNotFoundException) {
                    browserError = "На устройстве не найден браузер для открытия VK Видео."
                }
            },
        )
        return
    }

    if (selected != null) {
        VideoDetail(selected!!, onBack = { selected = null })
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("VK Видео", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Ищите видео внутри приложения через веб-страницу VK. " +
            "Если доступен VK API — используйте нативный поиск.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        if (accessToken == null) {
            Text("Для поиска через API требуется VK ID. Поиск на сайте VK доступен и без входа в наше приложение.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onLogin, enabled = BuildConfig.VK_AUTH_CONFIGURED && !authBusy) {
                Text(if (BuildConfig.VK_AUTH_CONFIGURED) "Войти через VK" else "VK ID не настроен")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Название видео") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                if (query.isNotBlank() && !loading && !apiSearchBlocked && accessToken != null) {
                    searchPage(0)
                }
            }),
        )
        Spacer(Modifier.height(10.dp))
        Button(
            enabled = accessToken != null && query.isNotBlank() && !loading && !apiSearchBlocked,
            onClick = { searchPage(0) },
        ) { Text("Поиск через VK API") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            enabled = query.isNotBlank(),
            onClick = { embeddedSearchUrl = vkPublicVideoSearchUrl(query) },
        ) { Text("Искать внутри VK Player") }
        OutlinedButton(
            enabled = query.isNotBlank(),
            onClick = {
                val url = vkPublicVideoSearchUrl(query)
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addCategory(Intent.CATEGORY_BROWSABLE))
                    browserError = null
                } catch (_: android.content.ActivityNotFoundException) {
                    browserError = "На устройстве не найден браузер для открытия VK Видео."
                }
            },
        ) { Text("Открыть поиск в VK Видео") }
        Text("Встроенная веб-страница может запросить отдельный вход в VK. " +
            "Звук при выключенном экране для WebView пока не гарантируется.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            enabled = controller != null,
            onClick = { localVideoPicker.launch(arrayOf("video/*")) },
        ) { Text("Проверить фоновый звук на локальном видео") }
        localVideoStatus?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        browserError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(12.dp))
        if (loading) {
            CircularProgressIndicator()
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (apiSearchBlocked) {
            Text("Этот тип токена VK не поддерживает используемый метод. " +
                "Повторный вход в тот же аккаунт обычно не решает проблему.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        if (requiresRefresh) {
            OutlinedButton(onClick = onRefreshSession, enabled = !authBusy) {
                Text("Обновить сессию VK")
            }
        }
        if (totalCount > 0 && !loading && error == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { searchPage(page - 1) }, enabled = page > 0) {
                    Text("Назад")
                }
                Text("  ${page + 1} / ${(totalCount + 19) / 20}  ",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { searchPage(page + 1) },
                    enabled = (page + 1) * 20 < totalCount) {
                    Text("Далее")
                }
            }
        }
        if (webResults.isNotEmpty()) {
            Text("С сайта VK · ${webResults.size} карточек",
                style = MaterialTheme.typography.titleMedium)
            Text("Ссылки и описания получены из видимой веб-страницы. " +
                "Для просмотра откроется веб-плеер, а не прямой поток.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
        } else if (!loading && videos.isEmpty() && error == null) {
            Text("Откройте поиск внутри VK Player, дождитесь результатов " +
                "и нажмите «Собрать карточки».",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(webResults, key = { _, item -> item.pageUrl }) { _, item ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { selectedWebVideo = item },
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = item.thumbnail,
                            contentDescription = null,
                            modifier = Modifier.size(width = 112.dp, height = 72.dp),
                            contentScale = ContentScale.Crop,
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(item.title, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            item.duration?.let {
                                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Icon(Icons.Default.PlayArrow, contentDescription = "Смотреть")
                    }
                }
            }
            if (videos.isNotEmpty()) {
                item {
                    Text("Через VK API", style = MaterialTheme.typography.titleMedium)
                }
            }
            itemsIndexed(videos, key = { _, video -> video.id }) { _, video ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { selected = video },
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = video.thumbnail,
                            contentDescription = null,
                            modifier = Modifier.size(width = 112.dp, height = 72.dp),
                            contentScale = ContentScale.Crop,
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(video.title, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                            Text(formatDuration(video.durationSeconds),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.PlayArrow, contentDescription = "Смотреть")
                    }
                }
            }
        }
    }
}

private fun formatDuration(seconds: Int): String =
    "%d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun VideoDetail(video: VkVideo, onBack: () -> Unit) {
    val context = LocalContext.current
    val embeddedUrl = video.embeddedUrl
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
            }
            Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(12.dp))
        if (embeddedUrl != null) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                return request.isForMainFrame &&
                                    !isTrustedPlayerUrl(request.url.toString())
                            }
                        }
                        loadUrl(embeddedUrl)
                    }
                },
                update = { if (it.url != embeddedUrl) it.loadUrl(embeddedUrl) },
                onRelease = { it.stopLoading(); it.destroy() },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            Text("VK не предоставил встраиваемый плеер для этого видео.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        OutlinedButton(
            onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(video.pageUrl)))
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Открыть страницу видео в VK")
        }
    }
}

@Composable
private fun AccountTab(
    accessToken: String?,
    accountName: String?,
    authError: String?,
    authBusy: Boolean,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("Аккаунт", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(
            if (accessToken == null) "Вы не вошли в VK"
            else "Вход выполнен${accountName?.let { ": $it" } ?: ""}. Сессию хранит VK ID SDK.",
        )
        Spacer(Modifier.height(16.dp))
        if (accessToken == null) {
            Button(onClick = onLogin, enabled = BuildConfig.VK_AUTH_CONFIGURED && !authBusy) {
                Text("Войти через VK")
            }
        } else {
            FilledTonalButton(onClick = onLogout, enabled = !authBusy) { Text("Выйти из VK") }
        }
        if (!BuildConfig.VK_AUTH_CONFIGURED) {
            Spacer(Modifier.height(16.dp))
            Text("В этой сборке VK ID не настроен. Укажите реквизиты приложения в local.properties.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        authError?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(22.dp))
        Text("VK Музыка", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Получение вашей библиотеки и ссылок для прослушивания пока не реализовано: " +
                "публичный API VK не предоставляет гарантированного доступа к этим данным. " +
                "Локальный плеер работает независимо от VK.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
