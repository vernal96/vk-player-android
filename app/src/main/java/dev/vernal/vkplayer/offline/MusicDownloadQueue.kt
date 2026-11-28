package dev.vernal.vkplayer.offline

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import dev.vernal.vkplayer.music.ArtworkStore
import dev.vernal.vkplayer.music.MusicLibraryStore
import dev.vernal.vkplayer.music.VkMusicRepository
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.web.VkWebException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** The durable queue stores identities, never expiring stream URLs or cookies. */
data class DownloadQueueState(val pending: Set<String> = emptySet(), val running: Boolean = false,
	val remaining: Int = 0, val failed: Int = 0, val error: String? = null, val clearing: Boolean = false)

@UnstableApi
class MusicDownloadQueue(private val context: Context, private val scope: CoroutineScope,
	private val store: MusicLibraryStore, private val music: VkMusicRepository,
	private val downloads: MusicDownloadBackend, private val artwork: ArtworkStore,
	private val account: () -> String?,
	private val startPreparation: () -> Unit = { ContextCompat.startForegroundService(context, Intent(context, DownloadPreparationService::class.java)); Unit },
	private val connected: () -> Boolean = {
		val manager = context.getSystemService(ConnectivityManager::class.java)
		manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
	}) {
	private val mutable = MutableStateFlow(DownloadQueueState())
	val state = mutable.asStateFlow()
	private var worker: Job? = null
	private var generation = 0
	private val mutations = Mutex()
	private val cancelled = mutableSetOf<String>()
	private var preparing: String? = null
	private var preparation: Deferred<Unit>? = null

	private suspend fun <T> database(block: () -> T): T = withContext(Dispatchers.IO) { block() }

	fun enqueue(tracks: List<VkTrack>) {
		if (mutable.value.clearing) return
		val owner = account() ?: return
		val requestedGeneration = generation
		scope.launch {
			try {
				mutations.withLock {
					if (requestedGeneration != generation || owner != account() || mutable.value.clearing) return@withLock
					val eligible = tracks.filter { it.accountId == owner && downloads.statuses.value[it.mediaId]?.let { d -> d.complete || d.active } != true }.distinctBy { it.mediaId }
					val failed = eligible.filter { downloads.statuses.value[it.mediaId]?.state == Download.STATE_FAILED }
					failed.forEach { downloads.remove(it.mediaId) }
					withTimeout(20_000) {
						while (failed.any { downloads.statuses.value.containsKey(it.mediaId) }) delay(100)
					}
					cancelled.removeAll(eligible.map { it.mediaId }.toSet())
					database { store.enqueue(eligible) }
				}
				// If an existing worker is just finishing, it can miss newly committed rows.
				// Await its completion and recheck, while it processes additions normally.
				worker?.join()
				if (requestedGeneration == generation && owner == account()) resume()
			} catch (e: Exception) {
				if (e is CancellationException && e !is TimeoutCancellationException) throw e
				mutable.value = mutable.value.copy(error = "Не удалось поставить треки в очередь. Повторите попытку.")
			}
		}
	}

	/** Called from a visible screen; foreground service starts are never attempted at boot. */
	fun resume() {
		if (worker?.isActive == true || mutable.value.clearing) return
		val owner = account() ?: return
		val operation = generation
		worker = scope.launch {
			try {
				downloads.awaitInitialized()
				var queued = database { store.queued(owner) }
				if (queued.isEmpty()) { publish(owner); return@launch }
				mutable.value = mutable.value.copy(running = true, error = null, remaining = queued.size)
				startPreparation()
				downloads.resumeAccount(owner)
				while (isActive && account() == owner && operation == generation) {
					queued = database { store.queued(owner) }
					for (track in queued) {
						val status = downloads.statuses.value[track.mediaId]
						if (status?.complete == true) database { store.finishDownload(track) }
						else if (status?.state == Download.STATE_FAILED) {
							database { store.finishDownload(track, failed = true) }
							mutable.value = mutable.value.copy(error = "Некоторые треки не скачались. Нажмите «Скачать все», чтобы повторить.")
						}
					}
					queued = publish(owner)
					if (queued.isEmpty()) break
					if (!connected()) {
						mutable.value = mutable.value.copy(error = "Нет сети. Загрузка продолжится после подключения.")
						delay(2000); continue
					}
					val next = queued.firstOrNull { it.mediaId !in cancelled && downloads.statuses.value[it.mediaId]?.let { d -> d.active || d.state == Download.STATE_REMOVING } != true }
					if (next == null || downloads.statuses.value.values.count { it.active } >= 2) { delay(300); continue }
					preparing = next.mediaId
					try {
						preparation = scope.async {
							val stream = music.resolveStream(next)
							ensureActive()
							if (operation != generation || account() != owner || next.mediaId in cancelled) return@async
							downloads.add(next, stream)
							// Await acknowledgement before another iteration can enqueue this identity again.
							withTimeout(15_000) {
								while (downloads.statuses.value[next.mediaId]?.let { it.active || it.complete || it.state == Download.STATE_FAILED } != true) delay(100)
							}
							artwork.cache(next)
						}
						preparation?.await()
					} catch (e: CancellationException) {
						if (e is TimeoutCancellationException) {
							database { store.finishDownload(next, failed = true) }
							mutable.value = mutable.value.copy(error = "Не удалось начать загрузку трека. Повторите попытку.")
						} else if (next.mediaId !in cancelled) throw e
					} catch (e: Exception) {
						if (e is VkWebException && e.code in setOf("LOGIN_REQUIRED", "ACCOUNT_CHANGED")) {
							mutable.value = mutable.value.copy(error = "Войдите в VK и возобновите загрузку."); break
						}
						if (e is IOException && e !is VkWebException) {
							mutable.value = mutable.value.copy(error = "VK временно недоступен. Повторим загрузку после подключения.")
							delay(5000)
						} else {
							database { store.finishDownload(next, failed = true) }
							mutable.value = mutable.value.copy(error = "Некоторые треки недоступны. Остальные продолжают скачиваться.")
						}
					} finally { preparation?.cancel(); preparing = null; preparation = null }
				}
			} catch (e: Exception) {
				if (e is CancellationException) throw e
				mutable.value = mutable.value.copy(error = "Не удалось продолжить загрузки. Откройте музыку и повторите попытку.")
			} finally {
				if (operation == generation) mutable.value = mutable.value.copy(running = false)
			}
		}
	}

	private suspend fun publish(owner: String): List<VkTrack> {
		val (queued, failures) = database { store.queued(owner) to store.queued(owner, failed = true).size }
		mutable.value = mutable.value.copy(remaining = queued.size, failed = failures,
			pending = queued.filter { downloads.statuses.value[it.mediaId]?.active != true }.map { it.mediaId }.toSet())
		return queued
	}

	fun pause() {
		generation++
		worker?.cancel(); worker = null
		preparation?.cancel(); preparation = null; preparing = null
		mutable.value = DownloadQueueState(clearing = mutable.value.clearing)
	}

	fun cancel(track: VkTrack) {
		cancelled.add(track.mediaId)
		if (preparing == track.mediaId) preparation?.cancel()
		scope.launch {
			mutations.withLock { database { store.finishDownload(track) } }
			if (downloads.statuses.value.containsKey(track.mediaId)) downloads.remove(track.mediaId)
			account()?.let { publish(it) }
		}
	}

	fun cancelRemaining() {
		val owner = account() ?: return
		pause()
		scope.launch {
			mutations.withLock {
				database { store.clearQueue(owner) }
				downloads.statuses.value.filter { (id, d) -> id.startsWith("vk-audio:$owner:") && !d.complete }.keys.forEach(downloads::remove)
			}
		}
	}

	suspend fun clearAll() {
		val previous = worker
		pause()
		mutable.value = mutable.value.copy(clearing = true)
		try {
			previous?.join()
			mutations.withLock {
				database { store.clearQueue() }
				downloads.clearAll()
				artwork.clear()
			}
		} finally { mutable.value = DownloadQueueState() }
	}
}
