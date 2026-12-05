package dev.vernal.vkplayer.ui.playback

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.ui.PlayerView
import dev.vernal.vkplayer.playback.WebStreamRegistry
import kotlin.math.abs

private tailrec fun Context.activity(): Activity? = when (this) {
	is Activity -> this
	is ContextWrapper -> baseContext.activity()
	else -> null
}

@Composable
fun KeepVideoScreenOn(enabled: Boolean) {
	val activity = LocalContext.current.activity()
	DisposableEffect(activity, enabled) {
		val window = activity?.window
		val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
		val alreadySet = window?.attributes?.flags?.and(flag) != 0
		if (enabled) window?.addFlags(flag)
		onDispose { if (enabled && !alreadySet) window?.clearFlags(flag) }
	}
}

@Composable
fun FullScreenEffect(enabled: Boolean, vertical: Boolean) {
	val activity = LocalContext.current.activity()
	val originalOrientation = rememberSaveable { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
	DisposableEffect(activity, enabled, vertical) {
		val insets = activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) }
		if (enabled && activity != null) {
			activity.requestedOrientation = if (vertical) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
			insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
			insets?.hide(WindowInsetsCompat.Type.systemBars())
		}
		onDispose {
			// Rotating recreates the Activity. Restoring orientation during that
			// destruction starts another rotation and can create an endless loop.
			if (enabled && activity?.isChangingConfigurations != true) {
				insets?.show(WindowInsetsCompat.Type.systemBars())
				activity?.requestedOrientation = originalOrientation
			}
		}
	}
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoSurface(
	controller: MediaController?,
	state: PlaybackState,
	fullScreen: Boolean,
	controlsVisible: Boolean,
	onControlsVisible: (Boolean) -> Unit,
	onClose: () -> Unit,
	onFullScreen: (Boolean) -> Unit,
	modifier: Modifier,
) {
	KeepVideoScreenOn(state.error == null && (state.playing || state.buffering && state.playWhenReady))
	var menu by remember { mutableStateOf(false) }
	var seeking by remember { mutableStateOf(false) }
	var interaction by remember { mutableIntStateOf(0) }
	val collapse by rememberUpdatedState(onClose)
	LaunchedEffect(controlsVisible, state.playing, menu, seeking, interaction) {
		if (controlsVisible && state.playing && !menu && !seeking) {
			kotlinx.coroutines.delay(4_000)
			onControlsVisible(false)
		}
	}

	Box(modifier.background(Color.Black).pointerInput(Unit) {
		val swipeThreshold = 72.dp.toPx()
		awaitEachGesture {
			val down = awaitFirstDown(requireUnconsumed = false)
			val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
				val travel = change.position - down.position
				if (travel.y > abs(travel.x) * 1.5f) change.consume()
			} ?: return@awaitEachGesture
			var end = start.position
			val finished = verticalDrag(start.id) { change ->
				end = change.position
				change.consume()
			}
			val travel = end - down.position
			if (finished && travel.y >= swipeThreshold && travel.y > abs(travel.x) * 1.5f) collapse()
		}
	}) {
		AndroidView(modifier = Modifier.fillMaxSize(), factory = { context -> PlayerView(context).apply {
			useController = false
			player = controller
		} }, update = { if (it.player !== controller) it.player = controller }, onRelease = { it.player = null })
		val toggleControls by rememberUpdatedState {
			onControlsVisible(!controlsVisible)
			menu = false
			seeking = false
			interaction++
		}
		Box(Modifier.matchParentSize()
			.pointerInput(controller) {
				detectTapGestures(onTap = { toggleControls() }, onDoubleTap = { point ->
					if (controller?.isCurrentMediaItemSeekable == true) {
						if (point.x < size.width / 2f) controller.seekBack() else controller.seekForward()
						interaction++
					}
				})
			}
			.semantics {
				contentDescription = if (controlsVisible) "Скрыть управление видео" else "Показать управление видео"
				onClick { toggleControls(); true }
			})

		if (controlsVisible) {
			val overlayColors = IconButtonDefaults.filledIconButtonColors(
				containerColor = Color.Black.copy(alpha = .55f), contentColor = Color.White,
			)
			Box(Modifier.matchParentSize().background(Brush.verticalGradient(
				0f to Color.Black.copy(alpha = .72f),
				.42f to Color.Black.copy(alpha = .12f),
				.58f to Color.Black.copy(alpha = .12f),
				1f to Color.Black.copy(alpha = .78f),
			)).windowInsetsPadding(WindowInsets.displayCutout)) {
				FilledIconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
					colors = overlayColors) {
					Icon(Icons.Default.KeyboardArrowDown, "Свернуть видео")
				}
				Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
					VideoQualityMenu(controller, state, menu, onMenu = { menu = it; interaction++ })
				}

				val pause = state.playing || state.buffering && state.playWhenReady
				FilledIconButton(
					onClick = { togglePlayback(controller); interaction++ },
					enabled = state.hasItem,
					modifier = Modifier.align(Alignment.Center).size(52.dp),
					colors = overlayColors,
					shape = MaterialTheme.shapes.extraLarge,
				) {
					Icon(if (pause) Icons.Default.Pause else Icons.Default.PlayArrow,
						if (pause) "Пауза" else "Воспроизвести", Modifier.size(28.dp))
				}

				Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 4.dp),
					verticalAlignment = Alignment.CenterVertically) {
					PlaybackPosition(state, Modifier.weight(1f), overVideo = true, onSeekingChange = { seeking = it }) {
						controller?.seekTo(it)
						interaction++
					}
					IconButton(onClick = { interaction++; onFullScreen(!fullScreen) }) {
						Icon(if (fullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
							if (fullScreen) "Выйти из полного экрана" else "Полный экран", tint = Color.White)
					}
				}
			}
		}
	}
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoQualityMenu(
	controller: MediaController?,
	state: PlaybackState,
	expanded: Boolean,
	onMenu: (Boolean) -> Unit,
) {
	val groups = state.tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
	val available = groups.flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { index -> group to index } }
		.filter { it.first.getTrackFormat(it.second).height > 0 }.distinctBy { it.first.getTrackFormat(it.second).height }
		.sortedByDescending { it.first.getTrackFormat(it.second).height }
	val current = controller?.currentMediaItem
	val source = current?.mediaId?.let(WebStreamRegistry::get)
	val adaptive = source?.mimeType in setOf("application/x-mpegURL", "application/dash+xml")
	val fixed = source?.variants.orEmpty().filter { !it.adaptive && it.height != null }.distinctBy { it.height }.sortedByDescending { it.height }
	val override = state.trackParameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
	val selected = if (adaptive) {
		available.firstOrNull { override != null && it.first.mediaTrackGroup == override.mediaTrackGroup && it.second in override.trackIndices }
			?.let { "${it.first.getTrackFormat(it.second).height}p" } ?: "Авто"
	} else fixed.firstOrNull { it.url == source?.url }?.let { "${it.height}p" }
		?: available.firstOrNull()?.let { "${it.first.getTrackFormat(it.second).height}p" }

	FilledTonalButton(
		onClick = { onMenu(true) },
		modifier = Modifier.semantics { contentDescription = "Качество видео" },
		enabled = (adaptive && available.isNotEmpty()) || fixed.isNotEmpty(),
		colors = ButtonDefaults.filledTonalButtonColors(
			containerColor = Color.Black.copy(alpha = .55f), contentColor = Color.White,
			disabledContainerColor = Color.Black.copy(alpha = .30f), disabledContentColor = Color.White.copy(alpha = .5f),
		),
	) {
		Icon(Icons.Default.Settings, null, Modifier.size(18.dp))
		if (selected != null) Text(selected, Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
	}
	DropdownMenu(expanded = expanded, onDismissRequest = { onMenu(false) }) {
		if (adaptive) {
			DropdownMenuItem(text = { Text("Авто") }, onClick = {
				controller?.let {
					it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
				}
				onMenu(false)
			})
			available.forEach { (group, index) ->
				val height = group.getTrackFormat(index).height
				DropdownMenuItem(text = { Text("${height}p") },
					modifier = Modifier.semantics { contentDescription = "Качество ${height}p" }, onClick = {
						controller?.let {
							it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
								.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
						}
						onMenu(false)
					})
			}
		} else fixed.forEach { variant ->
			DropdownMenuItem(text = { Text("${variant.height}p") },
				modifier = Modifier.semantics { contentDescription = "Качество ${variant.height}p" }, onClick = {
					if (controller != null && current != null && variant.url != source?.url) {
						WebStreamRegistry.changeVariant(current, variant)?.let { replacement ->
							val position = controller.currentPosition
							val playing = controller.playWhenReady
							controller.setMediaItem(replacement, position)
							controller.prepare()
							controller.playWhenReady = playing
						}
					}
					onMenu(false)
				})
		}
	}
}
