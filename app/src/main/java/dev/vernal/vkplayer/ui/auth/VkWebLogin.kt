package dev.vernal.vkplayer.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.vernal.vkplayer.auth.VkLoginBrowser
import dev.vernal.vkplayer.auth.VkWebLoginIdentity
import dev.vernal.vkplayer.ui.theme.PlayerHeader
import dev.vernal.vkplayer.ui.theme.PlayerPanel

@Composable
fun VkWebLogin(onClose: () -> Unit, onSignedIn: (VkWebLoginIdentity) -> Unit, canClose: Boolean = true,
	completing: Boolean = false, completionFailed: Boolean = false) {
	var browser by remember { mutableStateOf<VkLoginBrowser?>(null) }
	var loading by remember { mutableStateOf(true) }
	var message by remember { mutableStateOf<String?>(null) }
	val signedIn by rememberUpdatedState(onSignedIn)
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	fun back() { if (browser?.back() != true && canClose) onClose() }
	BackHandler(onBack = ::back)
	DisposableEffect(lifecycle, browser) {
		val current = browser
		val observer = LifecycleEventObserver { _, event ->
			when (event) {
				Lifecycle.Event.ON_RESUME -> current?.resume()
				Lifecycle.Event.ON_PAUSE -> current?.pause()
				else -> Unit
			}
		}
		lifecycle.addObserver(observer)
		onDispose { lifecycle.removeObserver(observer) }
	}
	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)) {
		PlayerPanel(Modifier.fillMaxWidth()) {
			Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				PlayerHeader("Вход VK", leading = {
					FilledTonalIconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
				}) {
					if (canClose) TextButton(onClick = onClose) { Text("Закрыть") }
				}
				Text(if (completing) "Открываем медиатеку…" else
					"Войдите на сайте VK. Для входа по номеру выберите «Войти другим способом». После входа медиатека обновится автоматически.",
					Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
					style = MaterialTheme.typography.bodySmall)
				if (loading || completing) LinearProgressIndicator(Modifier.fillMaxWidth())
				if (completionFailed) Text("Не удалось завершить вход. Нажмите «Повторить вход».",
					Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.error,
					style = MaterialTheme.typography.bodySmall)
				message?.let { Text(it, Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.error,
					style = MaterialTheme.typography.bodySmall) }
				FilledTonalButton(onClick = { browser?.retry() }, enabled = !completing) { Text("Повторить вход") }
			}
		}
		AndroidView(modifier = Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.extraLarge), factory = { context ->
			VkLoginBrowser(context, { loading = it }, { message = it }, { identity -> signedIn(identity) }).also {
				browser = it
				it.retry()
			}
		}, onRelease = { it.release(); browser = null })
	}
}
