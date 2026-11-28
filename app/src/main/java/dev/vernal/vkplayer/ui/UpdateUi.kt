package dev.vernal.vkplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.vernal.vkplayer.BuildConfig
import dev.vernal.vkplayer.ui.theme.PlayerPanel
import dev.vernal.vkplayer.update.AppUpdates
import dev.vernal.vkplayer.update.UpdateState

@Composable
internal fun UpdatePanel(state: UpdateState, onCheck: () -> Unit) {
	val message = when (state) {
		UpdateState.Idle -> null
		UpdateState.Checking -> "Проверяем обновления…"
		is UpdateState.Status -> state.message
		is UpdateState.Downloading -> "Скачиваем обновление…"
		is UpdateState.Offer -> "Доступна версия ${state.release.version}."
	}
	val colors = MaterialTheme.colorScheme
	PlayerPanel(Modifier.fillMaxWidth()) {
		Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Text("Обновления", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
				fontWeight = FontWeight.SemiBold)
			Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
			FilledTonalButton(onClick = onCheck, enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading) {
				Text("Проверить обновления")
			}
			message?.let {
				Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
					style = MaterialTheme.typography.bodySmall,
					color = if (state is UpdateState.Status && state.error) colors.error else colors.onSurfaceVariant)
			}
		}
	}
}

@Composable
internal fun UpdateDialog(state: UpdateState, updates: AppUpdates) {
	val context = LocalContext.current
	when {
		state is UpdateState.Offer && state.show -> {
			val ready = state.apk != null
			AlertDialog(
				onDismissRequest = updates::dismiss,
				containerColor = MaterialTheme.colorScheme.surface,
				title = { Text(if (ready) "Обновление скачано" else "Доступно обновление") },
				text = {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
						Text("VK Player ${state.release.version}")
						state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
					}
				},
				confirmButton = {
					TextButton(onClick = { if (ready) updates.install(context) else updates.download() }) {
						Text(if (ready) "Установить" else "Скачать")
					}
				},
				dismissButton = { TextButton(onClick = updates::dismiss) { Text("Позже") } },
			)
		}
		state is UpdateState.Downloading && state.show -> AlertDialog(
			onDismissRequest = updates::dismiss,
			containerColor = MaterialTheme.colorScheme.surface,
			title = { Text("Скачиваем обновление…") },
			text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
			confirmButton = { TextButton(onClick = updates::dismiss) { Text("Скрыть") } },
		)
	}
}
