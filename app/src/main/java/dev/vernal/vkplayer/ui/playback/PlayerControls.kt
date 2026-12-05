package dev.vernal.vkplayer.ui.playback

import dev.vernal.vkplayer.playback.VIDEO_DURATION
import dev.vernal.vkplayer.playback.VIDEO_PAGE
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import dev.vernal.vkplayer.playback.WebStreamRegistry
import dev.vernal.vkplayer.ui.music.Artwork
import dev.vernal.vkplayer.ui.theme.PlayerHeader
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import kotlinx.coroutines.delay

@Stable
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackState {
	var title by mutableStateOf("")
	var artist by mutableStateOf("")
	var hasItem by mutableStateOf(false)
	var playing by mutableStateOf(false)
	var playWhenReady by mutableStateOf(false)
	var buffering by mutableStateOf(false)
	var isVideo by mutableStateOf(false)
	var position by mutableLongStateOf(0)
	var duration by mutableLongStateOf(0)
	var seekable by mutableStateOf(false)
	var error by mutableStateOf<String?>(null)
	var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
	var shuffle by mutableStateOf(false)
	var pageUrl by mutableStateOf<String?>(null)
	var queue by mutableStateOf<List<MediaItem>>(emptyList())
	var index by mutableIntStateOf(0)
	var artwork by mutableStateOf<String?>(null)
	var tracks by mutableStateOf(androidx.media3.common.Tracks.EMPTY)
	var trackParameters by mutableStateOf(androidx.media3.common.TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT)
	var videoAspectRatio by mutableStateOf<Float?>(null)
}

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
fun rememberPlaybackState(controller: MediaController?): PlaybackState {
	val state = remember { PlaybackState() }
	DisposableEffect(controller) {
		var lastMediaId: String? = null
		fun update() {
			val item = controller?.currentMediaItem
			if (item?.mediaId != lastMediaId) {
				lastMediaId = item?.mediaId
				state.videoAspectRatio = null
			}
			state.hasItem = item != null
			state.queue = controller?.let { player -> (0 until player.mediaItemCount).map(player::getMediaItemAt) }.orEmpty()
			state.index = controller?.currentMediaItemIndex ?: 0
			state.title = controller?.mediaMetadata?.title?.toString().orEmpty()
			state.artist = controller?.mediaMetadata?.artist?.toString().orEmpty()
			state.artwork = controller?.mediaMetadata?.artworkUri?.toString()
			state.tracks = controller?.currentTracks ?: androidx.media3.common.Tracks.EMPTY
			state.trackParameters = controller?.trackSelectionParameters ?: androidx.media3.common.TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
			controller?.videoSize?.let {
				if (it.width > 0 && it.height > 0) {
					state.videoAspectRatio = (it.width * it.pixelWidthHeightRatio / it.height).takeIf { ratio -> ratio.isFinite() && ratio > 0f }
				}
			}
			state.playing = controller?.isPlaying == true
			state.playWhenReady = controller?.playWhenReady == true
			state.buffering = controller?.playbackState == Player.STATE_BUFFERING
			state.isVideo = controller?.mediaMetadata?.mediaType in setOf(MediaMetadata.MEDIA_TYPE_VIDEO, MediaMetadata.MEDIA_TYPE_MOVIE)
			state.duration = controller?.duration?.takeIf { it > 0 } ?: item?.mediaMetadata?.extras?.getLong(VIDEO_DURATION) ?: 0
			state.position = controller?.currentPosition?.coerceAtLeast(0) ?: 0
			state.seekable = controller?.isCurrentMediaItemSeekable == true
			state.repeat = controller?.repeatMode ?: Player.REPEAT_MODE_OFF
			state.shuffle = controller?.shuffleModeEnabled == true
			state.error = controller?.playerError?.let(::playbackErrorMessage)
			state.pageUrl = controller?.currentMediaItem?.mediaId?.let { WebStreamRegistry.get(it)?.pageUrl } ?: item?.mediaMetadata?.extras?.getString(VIDEO_PAGE)
		}
		val listener = object : Player.Listener {
			override fun onEvents(player: Player, events: Player.Events) = update()
		}
		controller?.addListener(listener)
		update()
		onDispose { controller?.removeListener(listener) }
	}
	LaunchedEffect(controller) {
		while (controller != null) {
			state.position = controller.currentPosition.coerceAtLeast(0)
			delay(500)
		}
	}
	return state
}

fun playbackErrorMessage(error: PlaybackException): String = when (error.errorCode) {
	PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "VK отклонил запрос потока. Откройте источник и передайте материал в плеер заново."
	PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
	PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Нет соединения. Проверьте сеть и повторите воспроизведение."
	PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
	PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Файл недоступен. Перескачайте трек через меню скачанной записи."
	else -> "Не удалось воспроизвести материал (код ${error.errorCode}). Повторите попытку или откройте источник."
}

fun togglePlayback(controller: MediaController?) {
	controller ?: return
	if (controller.isPlaying || controller.playWhenReady && controller.playbackState == Player.STATE_BUFFERING) {
		controller.pause()
	} else {
		if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
		if (controller.playbackState == Player.STATE_ENDED) controller.seekToDefaultPosition()
		controller.play()
	}
}

@Composable
fun MiniPlayer(controller: MediaController?, state: PlaybackState, onExpand: () -> Unit) {
	if (!state.hasItem) return
	val title = state.title.ifBlank { "VK Player" }
	Column {
		Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 4.dp),
			verticalAlignment = Alignment.CenterVertically) {
			Row(Modifier.weight(1f).heightIn(min = 50.dp).clip(MaterialTheme.shapes.medium)
				.clickable(onClickLabel = "Развернуть плеер", onClick = onExpand)
				.semantics { contentDescription = "Развернуть плеер: $title" }.padding(start = 6.dp, end = 4.dp),
				verticalAlignment = Alignment.CenterVertically) {
				if (state.isVideo) {
					Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Icon(Icons.Default.VideoLibrary, null) }
				} else Artwork(state.artwork, Modifier.size(36.dp))
				Column(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp)) {
					Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
						style = MaterialTheme.typography.titleSmall)
					val subtitle = when {
						state.error != null -> "Ошибка воспроизведения · открыть"
						state.buffering -> "Загрузка…"
						else -> state.artist
					}
					if (subtitle.isNotBlank()) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
						style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
				}
			}
			IconButton(onClick = { togglePlayback(controller) }) {
				Icon(if (state.playing || state.buffering) Icons.Default.Pause else Icons.Default.PlayArrow,
					if (state.playing || state.buffering) "Пауза" else "Воспроизвести",
					tint = MaterialTheme.colorScheme.primary)
			}
			IconButton(onClick = { controller?.stop(); controller?.clearMediaItems() }) {
				Icon(Icons.Default.Close, "Остановить", tint = MaterialTheme.colorScheme.onSurfaceVariant)
			}
		}
		MiniPlayerProgress(state)
	}
}

@Composable
private fun MiniPlayerProgress(state: PlaybackState) {
	val duration = state.duration
	val progress = if (duration > 0) state.position.coerceIn(0, duration).toFloat() / duration else 0f
	val colors = MaterialTheme.colorScheme
	Box(
		Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(2.dp).clip(CircleShape)
			.background(colors.onSurface.copy(alpha = 0.10f)).semantics {
			if (duration > 0) progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
		},
	) {
		if (progress > 0) Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary))
	}
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlaying(controller: MediaController?, state: PlaybackState, onClose: () -> Unit, onSource: (String) -> Unit) {
	var showQueue by remember { mutableStateOf(false) }
	BackHandler(onBack = onClose)
	if (showQueue) ModalBottomSheet(onDismissRequest = { showQueue = false },
		containerColor = MaterialTheme.colorScheme.surface) {
		PlayerHeader("Очередь · ${state.queue.size}", Modifier.padding(horizontal = 16.dp))
		LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp),
			state = rememberLazyListState(state.index.coerceAtLeast(0)),
			contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
			verticalArrangement = Arrangement.spacedBy(6.dp)) {
			itemsIndexed(state.queue) { index, item ->
				val current = index == state.index
				ListItem(
					headlineContent = { Text(item.mediaMetadata.title?.toString().orEmpty(), maxLines = 1,
						overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
					supportingContent = { Text(item.mediaMetadata.artist?.toString().orEmpty(), maxLines = 1,
						overflow = TextOverflow.Ellipsis) },
					leadingContent = { Artwork(item.mediaMetadata.artworkUri?.toString(), Modifier.size(40.dp)) },
					trailingContent = { IconButton(onClick = { controller?.removeMediaItem(index) }) { Icon(Icons.Default.Close, "Убрать из очереди") } },
					colors = ListItemDefaults.colors(containerColor = if (current) MaterialTheme.colorScheme.secondaryContainer
						else MaterialTheme.colorScheme.surfaceContainerHigh),
					modifier = Modifier.clip(MaterialTheme.shapes.large).semantics { selected = current }.clickable {
						controller?.seekToDefaultPosition(index); controller?.prepare(); controller?.play()
					},
				)
			}
		}
	}
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
		PlayerHeader("Сейчас играет", leading = {
			FilledTonalIconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, "Свернуть плеер") }
		}) {
			FilledTonalIconButton(onClick = { showQueue = true }, enabled = state.queue.isNotEmpty()) {
				Icon(Icons.AutoMirrored.Filled.QueueMusic, "Открыть очередь")
			}
		}
		PlayerPanel(Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
			Artwork(state.artwork, Modifier.fillMaxWidth().aspectRatio(1f), shape = MaterialTheme.shapes.extraLarge)
		}
		Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
			Text(state.title.ifBlank { "Нет воспроизведения" }, style = MaterialTheme.typography.titleLarge,
				fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (state.artist.isNotBlank()) Text(state.artist, color = MaterialTheme.colorScheme.onSurfaceVariant,
				textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		PlayerPanel(Modifier.widthIn(max = 544.dp).fillMaxWidth()) {
			Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
					PlaybackPosition(state) { controller?.seekTo(it) }
				}
				Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceEvenly) {
					IconButton(onClick = { controller?.seekToPreviousMediaItem() }, enabled = controller?.hasPreviousMediaItem() == true) {
						Icon(Icons.Default.SkipPrevious, "Предыдущий")
					}
					IconButton(onClick = { controller?.seekBack() }, enabled = state.seekable) {
						Icon(Icons.Default.Replay10, "Назад на 10 секунд")
					}
					FilledIconButton(onClick = { togglePlayback(controller) }, enabled = state.hasItem,
						modifier = Modifier.size(62.dp), shape = MaterialTheme.shapes.extraLarge) {
						Icon(if (state.playing || state.buffering) Icons.Default.Pause else Icons.Default.PlayArrow,
							if (state.playing || state.buffering) "Пауза" else "Воспроизвести", Modifier.size(34.dp))
					}
					IconButton(onClick = { controller?.seekForward() }, enabled = state.seekable) {
						Icon(Icons.Default.Forward10, "Вперёд на 10 секунд")
					}
					IconButton(onClick = { controller?.seekToNext() }, enabled = controller?.hasNextMediaItem() == true) {
						Icon(Icons.Default.SkipNext, "Следующий")
					}
				}
				Row {
					FilledTonalIconToggleButton(checked = state.shuffle, onCheckedChange = { controller?.shuffleModeEnabled = it }) {
						Icon(Icons.Default.Shuffle, "Случайный порядок")
					}
					IconButton(onClick = { controller?.repeatMode = (state.repeat + 1) % 3 }) {
						Icon(if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
							"Повтор: ${state.repeat}", tint = if (state.repeat == Player.REPEAT_MODE_OFF)
								MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
					}
				}
			}
		}
		state.error?.let {
			Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
			OutlinedButton(onClick = { controller?.prepare(); controller?.play() }) { Text("Повторить") }
		}
		state.pageUrl?.let { page -> OutlinedButton(onClick = { onSource(page) }) { Text("Открыть источник VK") } }
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackPosition(
	state: PlaybackState,
	modifier: Modifier = Modifier,
	overVideo: Boolean = false,
	onSeekingChange: (Boolean) -> Unit = {},
	onSeek: (Long) -> Unit,
) {
	var seeking by remember(state.buffering) { mutableStateOf<Float?>(null) }
	LaunchedEffect(seeking != null) { onSeekingChange(seeking != null) }
	val seekEnabled = state.seekable && state.duration > 0
	val scheme = MaterialTheme.colorScheme
	val activeColor = if (overVideo) Color.White else scheme.primary
	val trackColor = if (overVideo) Color.White.copy(alpha = .45f) else scheme.outline
	val thumbSize = if (overVideo) 10.dp else 14.dp
	val trackHeight = if (overVideo) 3.dp else 4.dp
	val seekBar: @Composable (Modifier) -> Unit = { trackModifier ->
		Box(trackModifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
			if (state.buffering) {
				LinearProgressIndicator(
					modifier = Modifier.fillMaxWidth().padding(horizontal = thumbSize / 2)
						.height(trackHeight).clip(CircleShape).semantics { contentDescription = "Загрузка медиа" },
					color = activeColor,
					trackColor = trackColor,
					strokeCap = StrokeCap.Round,
					gapSize = 0.dp,
				)
			} else {
				val seekColors = SliderDefaults.colors(activeTrackColor = activeColor, inactiveTrackColor = trackColor,
					disabledInactiveTrackColor = if (overVideo) trackColor else Color.Unspecified)
				val range = 0f..state.duration.toFloat().coerceAtLeast(1f)
				Slider(
					value = seeking ?: state.position.toFloat().coerceIn(range),
					onValueChange = { seeking = it },
					onValueChangeFinished = { seeking?.let { onSeek(it.toLong()) }; seeking = null },
					modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Позиция воспроизведения" },
					valueRange = range,
					enabled = seekEnabled,
					colors = seekColors,
					thumb = {
						val color = if (seekEnabled) activeColor else if (overVideo) trackColor else scheme.onSurface.copy(alpha = 0.38f)
						// Material 3 reserves at least 16 dp for the thumb slot.
						Box(Modifier.size(width = thumbSize, height = 16.dp), contentAlignment = Alignment.Center) {
							Box(Modifier.size(thumbSize).background(color, CircleShape))
						}
					},
					track = { sliderState ->
						SliderDefaults.Track(
							sliderState = sliderState,
							modifier = Modifier.height(trackHeight),
							enabled = seekEnabled,
							colors = seekColors,
							drawStopIndicator = null,
							thumbTrackGapSize = 0.dp,
						)
					},
				)
			}
		}
	}

	val elapsed = formatTime(seeking?.toLong() ?: state.position)
	val duration = state.duration.takeIf { it > 0 }?.let(::formatTime)
	if (overVideo) {
		Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(elapsed, color = Color.White, style = MaterialTheme.typography.labelSmall)
			seekBar(Modifier.weight(1f))
			if (duration != null) Text(duration, color = Color.White, style = MaterialTheme.typography.labelSmall)
		}
	} else {
		Column(modifier.fillMaxWidth()) {
			seekBar(Modifier.fillMaxWidth())
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
				Text(elapsed, style = MaterialTheme.typography.labelMedium)
				Text(duration ?: "Прямой эфир / длительность неизвестна", style = MaterialTheme.typography.labelMedium)
			}
		}
	}
}

private fun formatTime(ms: Long): String {
	val seconds = ms / 1000
	return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
	else "%d:%02d".format(seconds / 60, seconds % 60)
}
