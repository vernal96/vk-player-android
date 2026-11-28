package dev.vernal.vkplayer.ui.account

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import coil.compose.SubcomposeAsyncImage
import androidx.compose.ui.layout.ContentScale
import dev.vernal.vkplayer.auth.SessionStatus
import dev.vernal.vkplayer.auth.VkSessionState
import dev.vernal.vkplayer.auth.cleanAccountName
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.ui.UpdatePanel
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.ui.theme.ThemeMode
import kotlinx.coroutines.delay

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun AccountTab(state: VkSessionState, controller: MediaController?, onLogin: () -> Unit, onLogout: () -> Unit) {
	val context = LocalContext.current
	val services = context.playerServices
	val uriHandler = LocalUriHandler.current
	val theme by services.settings.theme.collectAsState()
	val storage by services.storage.collectAsState()
	val updateState by services.updates.state.collectAsState()
	val colors = MaterialTheme.colorScheme
	var confirm by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(Unit) { while (true) { services.refreshStorage(); delay(1500) } }
	val size = Formatter.formatFileSize(context, storage.bytes)
	if (confirm) AlertDialog(onDismissRequest = { confirm = false },
		containerColor = colors.surface,
		title = { Text("Удалить скачанную музыку?") },
		text = { Text("Будут удалены музыкальные файлы и обложки всех аккаунтов ($size), а незавершённые загрузки отменены. Списки треков и плейлистов останутся.") },
		confirmButton = { TextButton(onClick = {
			confirm = false
			val id = controller?.currentMediaItem?.mediaId
			if (id != null && services.downloads.statuses.value[id]?.complete == true) { controller.stop(); controller.clearMediaItems() }
			services.clearDownloads()
		}) { Text("Удалить") } },
		dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp)) {
		state.account?.let { account ->
			PlayerPanel(Modifier.fillMaxWidth()) {
				Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(14.dp)) {
					SubcomposeAsyncImage(services.avatars.model(account), "Аватар", Modifier.size(68.dp).clip(CircleShape),
						contentScale = ContentScale.Crop,
						loading = { AvatarPlaceholder() }, error = { AvatarPlaceholder() })
					Column(Modifier.weight(1f)) {
						Text(cleanAccountName(account.name).ifBlank { "Пользователь VK" },
							Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
							fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
						TextButton(onClick = { uriHandler.openUri(account.profileUrl) },
							contentPadding = PaddingValues(horizontal = 4.dp)) { Text("vk.com/id${account.id}") }
					}
				}
			}
		}
		PlayerPanel(Modifier.fillMaxWidth()) {
			Column(Modifier.padding(12.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
				Text("Тема", Modifier.padding(start = 4.dp, bottom = 4.dp).semantics { heading() },
					style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
				ThemeMode.entries.forEach { mode ->
					val selected = theme == mode
					Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
						.background(if (selected) colors.secondaryContainer else Color.Transparent)
						.selectable(selected = selected, role = Role.RadioButton, onClick = { services.settings.setTheme(mode) })
						.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
						RadioButton(selected = selected, onClick = null)
						Text(mode.label, Modifier.padding(start = 12.dp),
							color = if (selected) colors.onSecondaryContainer else colors.onSurface)
					}
				}
			}
		}
		PlayerPanel(Modifier.fillMaxWidth()) {
			Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Text("Память", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold)
				Text("Скачанная музыка и обложки: $size", style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant)
				storage.message?.let { Text(it, style = MaterialTheme.typography.bodySmall,
					color = if (storage.error) colors.error else colors.onSurfaceVariant) }
				OutlinedButton(onClick = { confirm = true }, enabled = !storage.clearing) {
					Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp))
					Spacer(Modifier.width(8.dp))
					Text(if (storage.clearing) "Удаляем…" else "Удалить скачанную музыку")
				}
				if (storage.clearing) LinearProgressIndicator(Modifier.fillMaxWidth())
			}
		}
		UpdatePanel(updateState) { services.updates.check(manual = true) }
		if (state.status != SessionStatus.AUTHENTICATED) Button(onClick = onLogin, enabled = !storage.clearing,
			modifier = Modifier.fillMaxWidth()) { Text("Войти в VK") }
		if (state.account != null) OutlinedButton(onClick = onLogout, enabled = !storage.clearing,
			modifier = Modifier.fillMaxWidth()) { Text("Выйти") }
	}
}

@Composable
private fun AvatarPlaceholder() {
	Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
		Icon(Icons.Default.Person, "Аватар", Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}
