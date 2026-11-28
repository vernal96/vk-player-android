package dev.vernal.vkplayer.ui.video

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.*
import dev.vernal.vkplayer.video.VideoKind
import dev.vernal.vkplayer.video.VideoSort
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import dev.vernal.vkplayer.video.VkWebVideo
import dev.vernal.vkplayer.video.formatVideoPublication
import dev.vernal.vkplayer.video.mergeWebVideoResults
import dev.vernal.vkplayer.video.vkPublicVideoSearchUrl
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.ui.theme.PlayerSearchField
import dev.vernal.vkplayer.video.VideoCursor
import dev.vernal.vkplayer.web.VkWebException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import java.time.Instant
import java.time.ZoneId

/** Kept by the app while the user opens a video, account or native player. */
class VideoSearchState {
	val query = mutableStateOf("")
	val sort = mutableStateOf(VideoSort.RELEVANCE)
	val activeQuery = mutableStateOf<String?>(null)
	val generation = mutableIntStateOf(0)
	val items = mutableStateOf<List<VkWebVideo>>(emptyList())
	val isLoading = mutableStateOf(false)
	internal var section by mutableStateOf<VideoCursor?>(null)
	internal var request by mutableStateOf<SearchRequest?>(null)
	internal var owner: String? = null
	internal val loadedCursors = HashSet<VideoCursor>()
	internal var failedRequest by mutableStateOf<SearchRequest?>(null)
	val loadError = mutableStateOf<String?>(null)
	val listState = androidx.compose.foundation.lazy.LazyListState()
	val clipListState = androidx.compose.foundation.lazy.LazyListState()

	internal fun clear() {
		generation.intValue++
		activeQuery.value = null
		items.value = emptyList()
		section = null
		request = null
		failedRequest = null
		owner = null
		loadedCursors.clear()
		loadError.value = null
		isLoading.value = false
	}
}

@Composable
private fun MediaPreview(video: VkWebVideo, modifier: Modifier) {
	Box(modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
		contentAlignment = Alignment.Center) {
		if (video.thumbnail == null) Icon(Icons.Outlined.VideoLibrary, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
		else AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
		video.duration?.let { duration ->
			Text(duration, Modifier.align(Alignment.BottomEnd).padding(5.dp)
				.clip(MaterialTheme.shapes.extraSmall).background(Color.Black.copy(alpha = .78f))
				.padding(horizontal = 6.dp, vertical = 3.dp), color = Color.White,
				style = MaterialTheme.typography.labelSmall)
		}
	}
}

@Composable
private fun PublicationLabel(video: VkWebVideo, now: Instant, zone: ZoneId) {
	val label = video.publishedAt?.let { formatVideoPublication(it, now, zone) } ?: video.publication
	if (label != null) Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
		color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun VideoResultRow(video: VkWebVideo, now: Instant, zone: ZoneId, onOpen: () -> Unit) {
	PlayerPanel(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
		Row(Modifier.fillMaxWidth()
			.semantics { contentDescription = "Смотреть видео: ${video.title}" }
			.clickable(onClick = onOpen).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
			MediaPreview(video, Modifier.fillMaxWidth(.38f).aspectRatio(16f / 9f))
			Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
				Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
					style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
				PublicationLabel(video, now, zone)
			}
		}
	}
}

@Composable
internal fun rememberVideoPublicationClock(): Instant {
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	var now by remember { mutableStateOf(Instant.now()) }
	LaunchedEffect(lifecycle) {
		lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
			while (true) {
				now = Instant.now()
				delay(60_000)
			}
		}
	}
	return now
}

internal data class SearchRequest(val cursor: VideoCursor? = null)

class VideoSearchViewModel : androidx.lifecycle.ViewModel() {
	val state = VideoSearchState()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoSearchTab(onOpenVideo: (String) -> Unit, state: VideoSearchState, account: String) {
	val services = LocalContext.current.playerServices
	var query by state.query
	var activeQuery by state.activeQuery
	var generation by state.generation
	var items by state.items
	var isLoading by state.isLoading
	var loadError by state.loadError
	val listState = state.listState
	var sort by state.sort
	var sortMenu by remember { mutableStateOf(false) }
	val clips = items.filter { it.kind == VideoKind.CLIP }
	val videos = items.filter { it.kind == VideoKind.VIDEO }
	val now = rememberVideoPublicationClock()
	val zone = ZoneId.systemDefault()

	fun request(page: SearchRequest) {
		state.failedRequest = null
		loadError = null
		state.request = page
		isLoading = true
	}

	fun search() {
		val clean = query.trim()
		if (clean.isEmpty()) return
		if (dev.vernal.vkplayer.video.isTrustedVkWebsiteUrl(clean)) {
			onOpenVideo(clean)
			return
		}
		items = emptyList()
		state.section = null
		state.loadedCursors.clear()
		state.owner = account
		activeQuery = clean.take(200)
		generation++
		request(SearchRequest())
		listState.requestScrollToItem(0)
		state.clipListState.requestScrollToItem(0)
	}

	LaunchedEffect(account) {
		if (state.owner != null && state.owner != account) state.clear()
	}

	val pending = state.request
	LaunchedEffect(account, generation, pending) {
		val text = activeQuery ?: return@LaunchedEffect
		if (pending == null || state.owner != account) return@LaunchedEffect
		try {
			val cursor = pending.cursor
			val page = if (cursor == null) services.videoSearch.search(account, text, sort)
				else services.videoSearch.next(account, cursor)
			cursor?.let(state.loadedCursors::add)
			items = mergeWebVideoResults(items, page.items)
			state.section = page.videos?.takeUnless { it in state.loadedCursors }
		} catch (e: Exception) {
			if (e is CancellationException) throw e
			loadError = (e as? VkWebException)?.message ?: "Не удалось загрузить поиск VK. Проверьте сеть."
			state.failedRequest = pending
		}
		state.request = null
		isLoading = false
	}

	val moreVideos = state.section
	LaunchedEffect(listState, generation, moreVideos, isLoading, loadError) {
		if (moreVideos == null || isLoading || loadError != null) return@LaunchedEffect
		val lastVideo = videos.lastIndex + if (clips.isEmpty()) 0 else 1
		snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
			.first { it >= (lastVideo - 3).coerceAtLeast(0) }
		if (state.request == null) request(SearchRequest(moreVideos))
	}

	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
		PlayerSearchField(
			value = query,
			onValueChange = { query = it },
			label = "Поиск или ссылка VK Видео",
			modifier = Modifier.fillMaxWidth(),
			onSearch = ::search,
		)
		Box(Modifier.padding(top = 6.dp)) {
			FilledTonalButton(onClick = { sortMenu = true }) {
				Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp))
				Spacer(Modifier.width(8.dp))
				Text("Сортировка: ${sort.label}")
			}
			DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
				VideoSort.entries.forEach { option -> DropdownMenuItem(text = { Text(option.label) }, onClick = {
					sortMenu = false
					if (sort != option) { sort = option; search() }
				}) }
			}
		}
		Spacer(Modifier.height(10.dp))
		LazyColumn(
			modifier = Modifier.weight(1f),
			state = listState,
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			if (clips.isNotEmpty()) item("clips") {
				Column {
					Text("Клипы", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
					LazyRow(state = state.clipListState, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						items(clips, key = { it.pageUrl }) { clip ->
							PlayerPanel(Modifier.width(144.dp), shape = MaterialTheme.shapes.large) {
								Column(Modifier.fillMaxWidth().semantics { contentDescription = "Смотреть клип: ${clip.title}" }
									.clickable { onOpenVideo(clip.pageUrl) }.padding(6.dp)) {
									MediaPreview(clip, Modifier.fillMaxWidth().aspectRatio(9f / 16f))
									Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
										Text(clip.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
											style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
										PublicationLabel(clip, now, zone)
									}
								}
							}
						}
					}
				}
			}
			items(videos, key = { it.pageUrl }) { video ->
				VideoResultRow(video, now, zone) { onOpenVideo(video.pageUrl) }
			}
			if (isLoading) {
				item("loading") {
					Box(Modifier.fillMaxWidth().padding(16.dp),
						contentAlignment = Alignment.Center) {
						CircularProgressIndicator()
					}
				}
			} else if (activeQuery != null && (items.isEmpty() || loadError != null)) {
				item("search-status") {
					PlayerPanel(Modifier.fillMaxWidth()) {
						Column(Modifier.padding(16.dp)) {
							Text(loadError ?: "Ничего не найдено.", color = MaterialTheme.colorScheme.onSurfaceVariant)
							state.failedRequest?.let { failed ->
								TextButton(onClick = { request(failed) }) { Text("Повторить") }
							}
							OutlinedButton(onClick = { onOpenVideo(vkPublicVideoSearchUrl(activeQuery.orEmpty(), sort)) }) {
								Text("Открыть веб-поиск VK")
							}
						}
					}
				}
			}
		}
	}
}
