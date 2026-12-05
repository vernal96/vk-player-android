package dev.vernal.vkplayer.ui.music

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.session.MediaController
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.ui.theme.PlayerHeader
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.ui.theme.PlayerSearchField

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun MusicLibraryTab(controller: MediaController?, restoredCollection: String? = null, onRestored: () -> Unit = {}) {
	val services = LocalContext.current.playerServices
	val library by services.library.collectAsState()
	val playlists by services.playlists.collectAsState()
	var showPlaylists by rememberSaveable { mutableStateOf(false) }
	var selected by rememberSaveable { mutableStateOf<String?>(null) }
	LaunchedEffect(restoredCollection) {
		if (restoredCollection != null) {
			selected = restoredCollection.takeUnless { it == "library" }
			showPlaylists = selected != null
			onRestored()
		}
	}
	val playlist = playlists.items.firstOrNull { it.key == selected }
	val holder = rememberSaveableStateHolder()
	LaunchedEffect(library.account) { services.downloadQueue.resume() }
	LaunchedEffect(showPlaylists, library.account) {
		if (showPlaylists && playlists.items.isEmpty()) services.syncPlaylists()
	}
	LaunchedEffect(selected, playlist?.accountId) { playlist?.let { services.loadPlaylist(it) } }
	BackHandler(selected != null) { selected = null }
	Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
		PlayerHeader(
			title = playlist?.title ?: "Моя музыка",
			modifier = Modifier.padding(horizontal = 16.dp),
			leading = if (selected != null) {
				{ FilledTonalIconButton(onClick = { selected = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "К плейлистам") } }
			} else null,
		) {
			val busy = if (selected != null) selected in playlists.loading else if (showPlaylists) playlists.syncing else library.syncing
			FilledTonalIconButton(onClick = {
				when { playlist != null -> services.loadPlaylist(playlist, refresh = true)
					showPlaylists -> services.syncPlaylists(); else -> services.syncLibrary() }
			}, enabled = !busy) { Icon(Icons.Default.Refresh, "Обновить медиатеку") }
		}
		if (selected == null) MusicSections(showPlaylists) { showPlaylists = it }
		if (showPlaylists && selected == null) holder.SaveableStateProvider("playlists") {
			if (playlists.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
			playlists.error?.let {
				Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
			}
			if (!playlists.syncing && playlists.items.isEmpty()) {
				PlayerPanel(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
					Column(Modifier.padding(16.dp)) {
						Text("Здесь будут ваши и сохранённые плейлисты VK.")
						TextButton(onClick = services::syncPlaylists) { Text("Обновить плейлисты") }
					}
				}
			}
			val listState = rememberLazyListState()
			LazyColumn(state = listState, modifier = Modifier.weight(1f),
				contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp)) {
				items(playlists.items, key = { it.key }) { item ->
					PlayerPanel(shape = MaterialTheme.shapes.large) {
						ListItem(headlineContent = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
							style = MaterialTheme.typography.titleSmall) },
							supportingContent = { Text("${item.trackCount} треков") },
							leadingContent = { Artwork(item.artwork, Modifier.size(52.dp)) },
							trailingContent = { Icon(Icons.Default.ChevronRight, null) },
							colors = ListItemDefaults.colors(containerColor = Color.Transparent),
							modifier = Modifier.clickable { selected = item.key })
					}
				}
			}
		} else holder.SaveableStateProvider(selected ?: "library") {
			MusicTracks(controller, selected,
				allTracks = if (selected == null) library.tracks else playlists.tracks[selected].orEmpty(),
				loaded = selected == null || selected in playlists.loaded,
				syncing = if (selected == null) library.syncing else selected in playlists.loading,
				error = if (selected == null) library.error else playlists.error,
				onRefresh = { if (playlist == null) services.syncLibrary() else services.loadPlaylist(playlist, refresh = true) })
		}
	}
}

@Composable
private fun MusicSections(showPlaylists: Boolean, onSelect: (Boolean) -> Unit) {
	val colors = MaterialTheme.colorScheme
	PlayerPanel(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
		Row(Modifier.padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			listOf("Треки", "Плейлисты").forEachIndexed { index, title ->
				val playlists = index == 1
				val selected = showPlaylists == playlists
				Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.large)
					.background(if (selected) colors.secondaryContainer else Color.Transparent)
					.selectable(selected, role = Role.Tab, onClick = { onSelect(playlists) }).padding(6.dp),
					contentAlignment = Alignment.Center) {
					Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
						fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
						color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
				}
			}
		}
	}
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ColumnScope.MusicTracks(controller: MediaController?, playlist: String?,
	allTracks: List<VkTrack>, loaded: Boolean, syncing: Boolean, error: String?, onRefresh: () -> Unit) {
	val context = LocalContext.current
	val services = context.playerServices
	val downloads by services.downloads.statuses.collectAsState()
	val queue by services.downloadQueue.state.collectAsState()
	var search by rememberSaveable { mutableStateOf("") }
	var offlineOnly by rememberSaveable { mutableStateOf(false) }
	var afterPermission by remember { mutableStateOf<List<VkTrack>>(emptyList()) }
	val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
		services.downloadAll(afterPermission); afterPermission = emptyList()
	}
	fun download(tracks: List<VkTrack>) {
		if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
			afterPermission = tracks; permission.launch(Manifest.permission.POST_NOTIFICATIONS)
		} else services.downloadAll(tracks)
	}
	val tracks = remember(allTracks, search, offlineOnly, downloads) {
		allTracks.filter { (!offlineOnly || downloads[it.mediaId]?.complete == true) &&
			(search.isBlank() || (it.title + " " + it.artist).contains(search.trim(), ignoreCase = true)) }
	}
	Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
		PlayerSearchField(search, { search = it }, "Поиск по трекам",
			Modifier.fillMaxWidth().padding(top = 6.dp))
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			FilterChip(selected = offlineOnly, onClick = { offlineOnly = !offlineOnly }, label = { Text("Скачанные") },
				shape = MaterialTheme.shapes.large)
			Text("${tracks.size} треков", Modifier.weight(1f).padding(horizontal = 8.dp),
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
			FilledTonalButton(onClick = { download(allTracks) }, enabled = loaded && allTracks.isNotEmpty() && !syncing && !queue.clearing &&
				allTracks.any { downloads[it.mediaId]?.let { d -> d.complete || d.active } != true && it.mediaId !in queue.pending },
				contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
				Icon(Icons.Default.Download, null, Modifier.size(16.dp))
				Spacer(Modifier.width(4.dp))
				Text("Скачать все", style = MaterialTheme.typography.labelMedium)
			}
		}
		if (queue.remaining > 0) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text("Осталось скачать: ${queue.remaining}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
			if (!queue.running) TextButton(onClick = services.downloadQueue::resume) { Text("Продолжить") }
			IconButton(onClick = services.downloadQueue::cancelRemaining) { Icon(Icons.Default.Close, "Отменить оставшиеся загрузки") }
		}
		if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
		(error ?: queue.error)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
		if (allTracks.isEmpty() && !syncing) {
			Text(if (!loaded) "Откройте плейлист с интернетом, чтобы загрузить его состав." else "Треков пока нет. Обновите список.", Modifier.padding(vertical = 16.dp))
			TextButton(onClick = onRefresh) { Text("Обновить список") }
		} else if (tracks.isEmpty() && !syncing) Text(if (offlineOnly) "Скачанных треков по этому запросу пока нет." else "Треки не найдены.")
	}
	val listState = rememberLazyListState()
	LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp)) {
		items(tracks, key = { it.mediaId }) { track ->
			var menu by remember { mutableStateOf(false) }
			val status = downloads[track.mediaId]
			PlayerPanel(shape = MaterialTheme.shapes.large) {
				ListItem(
					headlineContent = { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
						style = MaterialTheme.typography.titleSmall) },
					supportingContent = { Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
					leadingContent = { Artwork(services.artwork.uri(track), Modifier.size(48.dp)) },
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
					trailingContent = {
						Row(verticalAlignment = Alignment.CenterVertically) {
							Text("${track.durationSeconds / 60}:%02d".format(track.durationSeconds % 60),
								style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
							when {
								track.mediaId in queue.pending -> IconButton(onClick = { services.cancelDownload(track.mediaId) },
									modifier = Modifier.semantics { contentDescription = "Отменить подготовку загрузки" }) {
									CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
								}
								status?.active == true -> IconButton(onClick = { services.cancelDownload(track.mediaId) }) {
									if (status.percent >= 0) Text("${status.percent.toInt()}%", style = MaterialTheme.typography.labelSmall,
										modifier = Modifier.semantics { contentDescription = "Отменить загрузку" })
									else Icon(Icons.Default.Close, "Отменить загрузку")
								}
								status?.complete == true -> Box {
									IconButton(onClick = { menu = true }, enabled = !queue.clearing) {
										Icon(Icons.Default.OfflinePin, "Скачанный трек", tint = MaterialTheme.colorScheme.primary)
									}
									DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
										fun stopCurrent() { if (controller?.currentMediaItem?.mediaId == track.mediaId) { controller.stop(); controller.clearMediaItems() } }
										DropdownMenuItem(text = { Text("Перескачать") }, onClick = { menu = false; stopCurrent(); services.redownload(track) })
										DropdownMenuItem(text = { Text("Удалить") }, onClick = {
											menu = false; stopCurrent(); services.cancelDownload(track.mediaId); services.artwork.remove(track)
										})
									}
								}
								else -> IconButton(onClick = { download(listOf(track)) }, enabled = !queue.clearing) {
									Icon(if (status?.state == Download.STATE_FAILED) Icons.Default.Refresh else Icons.Default.Download,
										if (status?.state == Download.STATE_FAILED) "Повторить загрузку" else "Скачать для офлайн")
								}
							}
						}
					},
					modifier = Modifier.clickable(enabled = controller != null && !queue.clearing) {
						controller?.setMediaItems(tracks.map { services.mediaItem(it, playlist) }, tracks.indexOf(track), 0)
						controller?.prepare(); controller?.play()
					})
			}
		}
	}
}
