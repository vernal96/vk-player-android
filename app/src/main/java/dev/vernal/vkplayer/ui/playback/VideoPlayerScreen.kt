package dev.vernal.vkplayer.ui.playback

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.ui.video.VideoResultRow
import dev.vernal.vkplayer.ui.video.rememberVideoPublicationClock
import dev.vernal.vkplayer.video.VideoKind
import dev.vernal.vkplayer.video.VkWebVideo
import java.time.ZoneId

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayerScreen(
	controller: MediaController?,
	state: PlaybackState,
	results: List<VkWebVideo>,
	fullScreen: Boolean,
	onFullScreen: (Boolean) -> Unit,
	onClose: () -> Unit,
	onOpenVideo: (String) -> Unit,
	onSource: (String) -> Unit,
) {
	var controlsVisible by rememberSaveable { mutableStateOf(false) }
	var fullscreenPortrait by rememberSaveable { mutableStateOf(false) }
	var lastPage by rememberSaveable { mutableStateOf<String?>(null) }
	val listState = rememberLazyListState()
	val page = state.pageUrl
	val selected = remember(results, page) { results.firstOrNull { it.pageUrl == page } }
	val aspect = state.videoAspectRatio ?: if (selected?.kind == VideoKind.CLIP) 9f / 16f else 16f / 9f

	BackHandler { if (fullScreen) onFullScreen(false) else onClose() }
	FullScreenEffect(fullScreen, fullscreenPortrait)
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	// Keep audio in the service after collapsing the video or leaving the app.
	DisposableEffect(controller, lifecycle) {
		fun video(enabled: Boolean) {
			controller?.let {
				it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
					.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
			}
		}
		val observer = LifecycleEventObserver { _, event ->
			if (event == Lifecycle.Event.ON_RESUME) video(true)
			if (event == Lifecycle.Event.ON_PAUSE) video(false)
		}
		lifecycle.addObserver(observer)
		video(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
		onDispose { lifecycle.removeObserver(observer); video(false) }
	}

	LaunchedEffect(page) {
		if (page != null && page != lastPage) {
			if (lastPage != null) controlsVisible = false
			lastPage = page
			listState.requestScrollToItem(0)
		}
	}
	val toggleFullscreen: (Boolean) -> Unit = {
		if (it) fullscreenPortrait = aspect < 1f
		onFullScreen(it)
	}

	if (fullScreen) {
		VideoSurface(controller, state, true, controlsVisible, { controlsVisible = it }, onClose,
			toggleFullscreen, Modifier.fillMaxSize())
		return
	}

	val otherVideos = remember(results, page) { results.filter { it.kind == VideoKind.VIDEO && it.pageUrl != page } }
	val now = rememberVideoPublicationClock()
	val zone = ZoneId.systemDefault()
	BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
		// Leave room for the list even when a portrait clip fills most of the screen.
		val videoHeight = minOf(maxWidth / aspect, maxHeight * .7f)
		Column(Modifier.fillMaxSize()) {
			VideoSurface(controller, state, false, controlsVisible, { controlsVisible = it }, onClose,
				toggleFullscreen, Modifier.fillMaxWidth().height(videoHeight).clip(MaterialTheme.shapes.extraLarge))
			LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState,
				contentPadding = PaddingValues(vertical = 10.dp),
				verticalArrangement = Arrangement.spacedBy(8.dp)) {
				item("title") {
					PlayerPanel(Modifier.fillMaxWidth()) {
						Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
							Text(selected?.title ?: state.title.takeIf { state.isVideo && it.isNotBlank() } ?: "Видео VK",
								modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
							state.error?.let { error ->
								Text(error, color = MaterialTheme.colorScheme.error)
								OutlinedButton(onClick = { controller?.prepare(); controller?.play() }) { Text("Повторить") }
								page?.let { source -> TextButton(onClick = { onSource(source) }) { Text("Открыть источник VK") } }
							}
						}
					}
				}
				items(otherVideos, key = { it.pageUrl }) { video ->
					VideoResultRow(video, now, zone) { onOpenVideo(video.pageUrl) }
				}
			}
		}
	}
}
