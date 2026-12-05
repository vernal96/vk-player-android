package dev.vernal.vkplayer.ui

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.vernal.vkplayer.BuildConfig
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.ui.music.MusicLibraryTab
import dev.vernal.vkplayer.ui.auth.VkWebLogin
import androidx.activity.compose.BackHandler
import dev.vernal.vkplayer.music.LocalAudioLibrary
import dev.vernal.vkplayer.playback.PLAYBACK_ACCOUNT
import dev.vernal.vkplayer.playback.PlaybackService
import dev.vernal.vkplayer.playback.WebStreamRegistry
import dev.vernal.vkplayer.ui.playback.MiniPlayer
import dev.vernal.vkplayer.ui.playback.NowPlaying
import dev.vernal.vkplayer.ui.playback.VideoPlayerScreen
import dev.vernal.vkplayer.ui.playback.rememberPlaybackState
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.ui.video.VideoSearchState
import dev.vernal.vkplayer.ui.video.VideoSearchTab
import dev.vernal.vkplayer.ui.video.VkVideoBrowser
import dev.vernal.vkplayer.web.WebStream
import dev.vernal.vkplayer.video.NativeVideoResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException

private enum class PlayerScreen { AUDIO, VIDEO }

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerApp(videoSearch: VideoSearchState) {
	val context = LocalContext.current
	var tab by rememberSaveable { mutableStateOf(Tab.MUSIC) }
	val services = context.playerServices
	val updates = services.updates
	val updateState by updates.state.collectAsState()
	LifecycleStartEffect(updates) {
		updates.check()
		onStopOrDispose {}
	}
	val accountState by services.session.collectAsState()
	val musicScreens = rememberSaveableStateHolder()
	var musicAccount by rememberSaveable { mutableStateOf<String?>(null) }
	LaunchedEffect(accountState.account?.id) {
		val id = accountState.account?.id
		if (musicAccount != id) musicAccount?.let { musicScreens.removeState("music:$it") }
		musicAccount = id
	}
	var fullScreen by rememberSaveable { mutableStateOf(false) }
	var controller by remember { mutableStateOf<MediaController?>(null) }
	var playbackAccount by remember { mutableStateOf<String?>(null) }
	var connectionError by remember { mutableStateOf<String?>(null) }
	var connectionAttempt by remember { mutableIntStateOf(0) }
	var playerScreen by rememberSaveable { mutableStateOf<PlayerScreen?>(null) }
	var loginOpen by rememberSaveable { mutableStateOf(false) }
	var finishingLogin by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(finishingLogin, accountState.status) {
		if (finishingLogin && accountState.status == dev.vernal.vkplayer.auth.SessionStatus.AUTHENTICATED) {
			finishingLogin = false
			loginOpen = false
			tab = Tab.MUSIC
		}
	}
	var browserUrl by rememberSaveable { mutableStateOf<String?>(null) }
	val state = rememberPlaybackState(controller)
	val videoResolver = remember { NativeVideoResolver(context.applicationContext) }
	val videoScope = rememberCoroutineScope()
	var videoJob by remember { mutableStateOf<Job?>(null) }
	var resolvingVideo by remember { mutableStateOf<String?>(null) }
	var videoError by remember { mutableStateOf<String?>(null) }
	DisposableEffect(videoResolver) { onDispose { videoResolver.reset() } }


	DisposableEffect(context, connectionAttempt) {
		var disposed = false
		connectionError = null
		val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
		val future = MediaController.Builder(context, token).buildAsync()
		future.addListener({
			if (!disposed) runCatching { future.get() }
				.onSuccess { controller = it }
				.onFailure { connectionError = "Не удалось подключиться к плееру." }
		}, ContextCompat.getMainExecutor(context))
		onDispose {
			disposed = true
			controller = null
			MediaController.releaseFuture(future)
		}
	}

	var restoredCollection by rememberSaveable { mutableStateOf<String?>(null) }
	LaunchedEffect(controller, accountState.account?.id) {
		val player = controller ?: return@LaunchedEffect
		val account = accountState.account?.id
		val changedAccount = playbackAccount != null && playbackAccount != account
		playbackAccount = account
		if (account == null && !changedAccount) return@LaunchedEffect
		val current = player.currentMediaItem
		val owner = current?.mediaMetadata?.extras?.getString(PLAYBACK_ACCOUNT)
			?: current?.mediaId?.takeIf { it.startsWith("vk-audio:") }?.substringAfter(':')?.substringBefore(':')
		if (changedAccount || owner != null && owner != account) {
			player.stop()
			player.clearMediaItems()
			WebStreamRegistry.clear()
		}
		if (account == null || player.mediaItemCount != 0) return@LaunchedEffect
		val saved = withContext(Dispatchers.IO) { services.playbackHistory.restore(account, services) } ?: return@LaunchedEffect
		if (player.mediaItemCount != 0 || services.session.value.account?.id != account) return@LaunchedEffect
		player.pause()
		player.setMediaItems(saved.items, saved.index, saved.position)
		player.repeatMode = saved.repeat
		player.shuffleModeEnabled = saved.shuffle
		tab = if (saved.video) Tab.VIDEO else Tab.MUSIC
		playerScreen = null
		fullScreen = false
		browserUrl = null
		restoredCollection = if (saved.video) null else saved.playlist ?: "library"
	}

	fun playStream(stream: WebStream) {
		val player = controller ?: return
		player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_VIDEO).build()
		val account = accountState.account?.id
		val position = if (stream.isVideo && account != null) {
			services.playbackHistory.videoPosition(account, stream.pageUrl) ?: stream.positionMs
		} else stream.positionMs
		player.setMediaItem(WebStreamRegistry.register(stream, account), position)
		player.prepare()
		player.play()
		browserUrl = null
		playerScreen = if (stream.isVideo) PlayerScreen.VIDEO else null
		fullScreen = false
	}
	fun collapsePlayer() {
		fullScreen = false
		playerScreen = null
	}

	fun openWebsite(url: String) {
		controller?.pause()
		collapsePlayer()
		browserUrl = url
	}

	fun openWebLogin() {
		controller?.pause()
		collapsePlayer()
		browserUrl = null
		loginOpen = true
	}

	fun openVideo(url: String) {
		if (dev.vernal.vkplayer.ui.video.vkEmbedUrl(url) == null && !url.contains("video_ext.php")) {
			openWebsite(url)
			return
		}
		videoJob?.cancel()
		videoError = null
		resolvingVideo = url
		videoJob = videoScope.launch {
			try {
				val account = accountState.account?.id
				val stream = videoResolver.resolve(url)
				if (services.session.value.account?.id == account) playStream(stream)
				resolvingVideo = null
			}
			catch (e: Exception) {
				if (e is CancellationException) throw e
				videoError = "Не удалось открыть видео. Проверьте сеть или войдите в VK."
			}
		}
	}
	if (resolvingVideo != null) AlertDialog(
		onDismissRequest = { videoJob?.cancel(); resolvingVideo = null },
		containerColor = MaterialTheme.colorScheme.surface,
		title = { Text(if (videoError == null) "Открываем видео" else "Видео недоступно") },
		text = { if (videoError == null) CircularProgressIndicator() else Text(videoError.orEmpty()) },
		confirmButton = { TextButton(onClick = {
			val url = resolvingVideo
			videoJob?.cancel(); resolvingVideo = null
			if (url != null) openWebsite(url)
		}) { Text("Открыть VK") } },
		dismissButton = { TextButton(onClick = { videoJob?.cancel(); resolvingVideo = null }) { Text("Отмена") } },
	)

	if (!fullScreen && resolvingVideo == null) UpdateDialog(updateState, updates)

	Scaffold(
		bottomBar = {
			if (!loginOpen && accountState.canUseLibrary && browserUrl == null && !fullScreen) {
				PlayerBottomBar(
					selectedTab = when (playerScreen) {
						PlayerScreen.VIDEO -> Tab.VIDEO
						PlayerScreen.AUDIO -> Tab.MUSIC
						null -> tab
					},
					onSelect = { tab = it; collapsePlayer() },
				) {
					if (playerScreen == null) MiniPlayer(controller, state) {
						playerScreen = if (state.isVideo) PlayerScreen.VIDEO else PlayerScreen.AUDIO
					}
				}
			}
		},
	) { padding ->
		Column(Modifier.fillMaxSize().then(if (fullScreen) Modifier else Modifier.padding(padding).consumeWindowInsets(padding))) {
			connectionError?.let {
				PlayerPanel(Modifier.fillMaxWidth().padding(16.dp)) {
					Column(Modifier.padding(12.dp)) {
						Text(it, color = MaterialTheme.colorScheme.error)
						TextButton(onClick = { connectionAttempt++ }) { Text("Подключить снова") }
					}
				}
			}
			val page = browserUrl
			when {
				!loginOpen && accountState.status == dev.vernal.vkplayer.auth.SessionStatus.CHECKING && !accountState.canUseLibrary ->
					Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
				loginOpen || !accountState.canUseLibrary -> VkWebLogin(
					canClose = accountState.canUseLibrary,
					onClose = { loginOpen = false; finishingLogin = false },
					completing = finishingLogin && accountState.status == dev.vernal.vkplayer.auth.SessionStatus.CHECKING,
					completionFailed = finishingLogin && accountState.status in setOf(dev.vernal.vkplayer.auth.SessionStatus.SIGNED_OUT,
						dev.vernal.vkplayer.auth.SessionStatus.OFFLINE, dev.vernal.vkplayer.auth.SessionStatus.EXPIRED),
					onSignedIn = { identity ->
						loginOpen = true
						finishingLogin = true
						services.refreshAccount(sync = true, loginIdentity = identity)
					},
				)
				page != null -> VkVideoBrowser(
					url = page,
					onClose = { browserUrl = null },
					onOpenExternally = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) } },
					onStream = if (controller != null) ::playStream else null,
				)
				playerScreen == PlayerScreen.VIDEO -> VideoPlayerScreen(
					controller = controller, state = state, results = videoSearch.items.value,
					fullScreen = fullScreen, onFullScreen = { fullScreen = it },
					onClose = ::collapsePlayer,
					onOpenVideo = ::openVideo, onSource = ::openWebsite,
				)
				playerScreen == PlayerScreen.AUDIO -> NowPlaying(controller, state, onClose = ::collapsePlayer, onSource = ::openWebsite)
				tab == Tab.VIDEO -> VideoSearchTab(onOpenVideo = ::openVideo, state = videoSearch, account = requireNotNull(accountState.account).id)
				tab == Tab.MUSIC -> musicScreens.SaveableStateProvider("music:${accountState.account?.id}") {
					MusicLibraryTab(controller, restoredCollection) { restoredCollection = null }
				}
				else -> dev.vernal.vkplayer.ui.account.AccountTab(accountState, controller, onLogin = ::openWebLogin, onLogout = {
					controller?.stop(); controller?.clearMediaItems()
					videoJob?.cancel(); videoResolver.reset()
					videoSearch.clear()
					WebStreamRegistry.clear(); services.logout()
				})
			}
		}
	}
}
