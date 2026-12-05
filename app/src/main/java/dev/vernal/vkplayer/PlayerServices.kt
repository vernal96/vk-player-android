package dev.vernal.vkplayer

import dev.vernal.vkplayer.playback.PlaybackHistory
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import dev.vernal.vkplayer.auth.*
import androidx.media3.common.util.UnstableApi
import dev.vernal.vkplayer.music.MusicLibraryStore
import dev.vernal.vkplayer.music.VkMusicPage
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.music.WebVkMusicRepository
import dev.vernal.vkplayer.music.VkPlaylist
import dev.vernal.vkplayer.offline.MusicDownloadQueue
import dev.vernal.vkplayer.offline.OfflineDownloads
import dev.vernal.vkplayer.web.VkWebsiteClient
import dev.vernal.vkplayer.web.VkWebException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

data class LibraryState(val account: String? = null, val tracks: List<VkTrack> = emptyList(),
	val syncing: Boolean = false, val progress: Int = 0, val total: Int = 0, val error: String? = null,
	val pendingDownloads: Set<String> = emptySet())

data class StorageState(val bytes: Long = 0, val clearing: Boolean = false, val message: String? = null, val error: Boolean = false)

data class PlaylistsState(val account: String? = null, val items: List<VkPlaylist> = emptyList(),
	val tracks: Map<String, List<VkTrack>> = emptyMap(), val loaded: Set<String> = emptySet(),
	val syncing: Boolean = false, val loading: Set<String> = emptySet(), val error: String? = null)

@UnstableApi
class PlayerServices(private val context: Context) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	internal val updates by lazy { dev.vernal.vkplayer.update.AppUpdates(context, scope) }
	val settings = dev.vernal.vkplayer.ui.theme.AppSettings(context)
	val store = MusicLibraryStore(context)
	internal val playbackHistory = PlaybackHistory(context)
	private val mutableStorage = MutableStateFlow(StorageState())
	val storage = mutableStorage.asStateFlow()
	private var clearGeneration = 0
	private val website = VkWebsiteClient(context)
	internal val avatars = AvatarStore(context)
	internal val videoSearch = dev.vernal.vkplayer.video.VkVideoSearchCatalog(website)
	val artwork = dev.vernal.vkplayer.music.ArtworkStore(context)
	val downloads = OfflineDownloads(context, scope)
	private val accounts = VkAccountRepository(website)
	private val mutableSession = MutableStateFlow(VkSessionState())
	val session = mutableSession.asStateFlow()
	private var sessionJob: Job? = null
	private val mutable = MutableStateFlow(LibraryState())
	val library = mutable.asStateFlow()
	val music = WebVkMusicRepository(context, website) { mutable.value.account }
	private var epoch = 0
	private var syncJob: Job? = null
	private val mutablePlaylists = MutableStateFlow(PlaylistsState())
	val playlists = mutablePlaylists.asStateFlow()
	private val playlistJobs = mutableMapOf<String, Job>()
	private val catalog = Mutex()
	val downloadQueue = MusicDownloadQueue(context, scope, store, music, downloads, artwork, account = { mutable.value.account })
	private val persistence = Mutex()
	private var logoutJob: Job? = null
	private val restoreJob: Job

	init {
		val initialEpoch = epoch
		restoreJob = scope.launch {
			val saved = withContext(Dispatchers.IO) {
				store.activeAccount()?.let { it to store.tracks(it) }
			}
			if (saved != null && epoch == initialEpoch) mutable.value = mutable.value.copy(
				account = saved.first, tracks = saved.second,
				total = if (mutable.value.syncing) mutable.value.total else saved.second.size)
			val account = withContext(Dispatchers.IO) { store.account() }
			if (epoch == initialEpoch && account != null) {
				mutableSession.value = VkSessionState(SessionStatus.OFFLINE, account)
				restorePlaylists(account.id)
			}
		}
		scope.launch { downloadQueue.state.collect { queue -> mutable.value = mutable.value.copy(pendingDownloads = queue.pending) } }
		refreshAccount()
	}

	fun refreshAccount(sync: Boolean = false, loginIdentity: VkWebLoginIdentity? = null) {
		sessionJob?.cancel()
		if (loginIdentity != null) mutableSession.value = mutableSession.value.copy(status = SessionStatus.CHECKING)
		val operationEpoch = epoch
		sessionJob = scope.launch {
			restoreJob.join()
			logoutJob?.join()
			try {
				val id = loginIdentity?.accountId ?: accounts.identity()
				if (epoch != operationEpoch) return@launch
				if (id == null) {
					mutableSession.value = mutableSession.value.copy(status =
						if (mutableSession.value.account == null) SessionStatus.SIGNED_OUT else SessionStatus.EXPIRED)
					return@launch
				}
				val accountChanged = mutable.value.account != null && mutable.value.account != id
				if (loginIdentity != null) {
					syncJob?.cancel()
					cancelPlaylistJobs()
					website.acceptLogin(loginIdentity)
				}
				if (accountChanged) {
					syncJob?.cancel()
					cancelPlaylistJobs()
					cancelPendingDownloads()
					downloads.pause()
					music.reset()
				}
				val (account, stored) = withContext(Dispatchers.IO) {
					persistence.withLock {
						ensureActive()
						val previous = store.account(id) ?: VkAccount(id)
						store.saveAccount(previous)
						previous to store.tracks(id)
					}
				}
				mutable.value = if (accountChanged) LibraryState(account = id, tracks = stored, total = stored.size)
					else mutable.value.copy(account = id, tracks = stored, total = stored.size,
						syncing = loginIdentity == null && mutable.value.syncing)
				mutableSession.value = VkSessionState(SessionStatus.AUTHENTICATED, account)
				if (accountChanged || mutablePlaylists.value.account != id) restorePlaylists(id)
				if (sync || stored.isEmpty()) syncLibrary()
				refreshProfile(account)

			} catch (e: Exception) {
				if (e is CancellationException) throw e
				if (epoch == operationEpoch) mutableSession.value = mutableSession.value.copy(status =
					if (mutableSession.value.account == null) SessionStatus.SIGNED_OUT else SessionStatus.OFFLINE)
			}
		}
	}

	private suspend fun refreshProfile(previous: VkAccount) {
		val profile = try {
			accounts.profile(previous.id)
		} catch (e: IOException) {
			logFailure("VkProfile", e)
			return
		}
		val account = profile.account.copy(
			name = profile.account.name.ifBlank { previous.name },
			avatar = avatars.refresh(profile.account.copy(avatar = profile.account.avatar ?: previous.avatar),
				previous.avatar, profile.photoRemoved),
		)
		if (mutableSession.value.account?.id != account.id) return
		withContext(Dispatchers.IO) {
			persistence.withLock { ensureActive(); store.saveAccount(account) }
		}
		mutableSession.value = mutableSession.value.copy(account = account)
	}

	private suspend fun readLibrary(account: String, fetch: suspend (String?) -> VkMusicPage): List<VkTrack> {
		var cursor: String? = null
		val tracks = LinkedHashMap<String, VkTrack>()
		val cursors = HashSet<String>()
		do {
			val page = fetch(cursor)
			if (page.accountId != account || mutable.value.account != account) throw VkWebException("ACCOUNT_CHANGED")
			val previousSize = tracks.size
			page.tracks.forEach { tracks[it.id] = it }
			if (cursor != null && page.next != null && tracks.size == previousSize) throw VkWebException("REPEATED_PAGE")
			cursor = page.next
			if (cursor != null && !cursors.add(cursor)) throw VkWebException("REPEATED_PAGE")
			mutable.value = mutable.value.copy(progress = tracks.size, total = page.total)
		} while (cursor != null)
		return tracks.values.toList()
	}

	fun syncLibrary() {
		if (mutable.value.syncing) return
		mutable.value = mutable.value.copy(syncing = true, progress = 0, total = 0, error = null)
		val operationEpoch = epoch
		syncJob = scope.launch {
			try {
				restoreJob.join()
				logoutJob?.join()
				catalog.withLock {
					val account = mutable.value.account ?: throw VkWebException("LOGIN_REQUIRED")
					val tracks = try {
						readLibrary(account, music::getLibraryPage)
					} catch (e: VkWebException) {
						if (e.code !in setOf("INCOMPLETE_CATALOG", "REPEATED_PAGE", "MUSIC_SECTION", "BAD_TRACK")) throw e
						android.util.Log.i("VkMusic", "Retrying library through the VK website: " + e.code)
						readLibrary(account, music::getWebsiteLibraryPage)
					}
					withContext(Dispatchers.IO) {
						persistence.withLock { ensureActive(); store.replace(account, tracks) }
					}
					mutable.value = mutable.value.copy(account = account, tracks = tracks, total = tracks.size, syncing = false)
				}
			} catch (e: Exception) {
				if (e is CancellationException) throw e
				if (e is VkWebException && e.code == "LOGIN_REQUIRED") mutableSession.value = mutableSession.value.copy(status = SessionStatus.EXPIRED)
				logFailure("VkMusic", e)
				if (epoch == operationEpoch) mutable.value = mutable.value.copy(syncing = false, error = message(e))
			}
		}
	}

	fun download(track: VkTrack) = downloadQueue.enqueue(listOf(track))
	fun downloadAll(tracks: List<VkTrack>) = downloadQueue.enqueue(tracks)
	fun cancelPendingDownloads() = downloadQueue.pause()

	fun mediaItem(track: VkTrack, playlist: String? = null) = track.mediaItem(artwork.uri(track), playlist)

	fun redownload(track: VkTrack) {
		val requestedEpoch = epoch
		val requestedClearGeneration = clearGeneration
		if (mutableStorage.value.clearing) return
		scope.launch {
			downloads.remove(track.mediaId)
			try {
				kotlinx.coroutines.withTimeout(20_000) {
					while (downloads.statuses.value.containsKey(track.mediaId)) kotlinx.coroutines.delay(150)
				}
				if (epoch == requestedEpoch && requestedClearGeneration == clearGeneration && !mutableStorage.value.clearing) download(track)
			} catch (_: kotlinx.coroutines.TimeoutCancellationException) {
				if (epoch == requestedEpoch) mutable.value = mutable.value.copy(error = "Не удалось перескачать трек. Повторите попытку.")
			}
		}
	}

	fun cancelDownload(id: String) {
		val parts = id.split(':')
		if (parts.size != 3 || parts[1] != mutable.value.account) return
		scope.launch { withContext(Dispatchers.IO) { store.track(parts[1], parts[2]) }?.let(downloadQueue::cancel) }
	}

	private suspend fun restorePlaylists(account: String) {
		val saved = withContext(Dispatchers.IO) {
			val items = store.playlists(account)
			val loaded = items.filter { store.playlistLoaded(account, it.key) }.map { it.key }.toSet()
			PlaylistsState(account, items, loaded.associateWith { store.tracks(account, it) }, loaded)
		}
		if (mutable.value.account == account) mutablePlaylists.value = saved
	}

	private fun cancelPlaylistJobs() {
		playlistJobs.values.toList().forEach { it.cancel() }; playlistJobs.clear()
	}

	fun syncPlaylists() {
		val account = mutable.value.account ?: return
		if (mutablePlaylists.value.syncing) return
		mutablePlaylists.value = mutablePlaylists.value.copy(syncing = true, error = null)
		playlistJobs["catalog"] = scope.launch {
			try {
				catalog.withLock {
					val all = LinkedHashMap<String, VkPlaylist>()
					val cursors = HashSet<String>()
					var cursor: String? = null
					var total: Int
					do {
						val page = music.getPlaylistsPage(cursor)
						if (page.accountId != account || mutable.value.account != account) throw VkWebException("ACCOUNT_CHANGED")
						page.playlists.forEach { all[it.key] = it }; total = page.total; cursor = page.next
						if (cursor != null && !cursors.add(cursor)) throw IOException("VK повторяет страницу плейлистов.")
					} while (cursor != null)
					if (all.size != total) throw IOException("VK вернул неполный список плейлистов. Прежний список сохранён.")
					withContext(Dispatchers.IO) { persistence.withLock { ensureActive(); store.replacePlaylists(account, all.values.toList()) } }
					mutablePlaylists.value = mutablePlaylists.value.copy(items = all.values.toList(), syncing = false)
				}
			} catch (e: Exception) {
				if (e is CancellationException) throw e
				if (mutable.value.account == account) mutablePlaylists.value = mutablePlaylists.value.copy(syncing = false, error = message(e))
			} finally { playlistJobs.remove("catalog") }
		}
	}

	fun loadPlaylist(playlist: VkPlaylist, refresh: Boolean = false) {
		val account = mutable.value.account ?: return
		if (playlist.accountId != account || playlist.key in mutablePlaylists.value.loading ||
			(!refresh && playlist.key in mutablePlaylists.value.loaded)) return
		mutablePlaylists.value = mutablePlaylists.value.copy(loading = mutablePlaylists.value.loading + playlist.key, error = null)
		playlistJobs[playlist.key] = scope.launch {
			try {
				catalog.withLock {
					val all = LinkedHashMap<String, VkTrack>()
					val cursors = HashSet<String>()
					var cursor: String? = null
					do {
						val page = music.getPlaylistTracksPage(playlist, cursor)
						if (page.accountId != account || mutable.value.account != account) throw VkWebException("ACCOUNT_CHANGED")
						page.tracks.forEach { all[it.id] = it }; cursor = page.next
						if (cursor != null && !cursors.add(cursor)) throw IOException("VK повторяет страницу плейлиста.")
					} while (cursor != null)
					val tracks = all.values.toList()
					withContext(Dispatchers.IO) { persistence.withLock { ensureActive(); store.replace(account, tracks, playlist.key) } }
					mutablePlaylists.value = mutablePlaylists.value.copy(tracks = mutablePlaylists.value.tracks + (playlist.key to tracks),
						loaded = mutablePlaylists.value.loaded + playlist.key,
						items = mutablePlaylists.value.items.map { if (it.key == playlist.key) it.copy(trackCount = tracks.size) else it })
				}
			} catch (e: Exception) {
				if (e is CancellationException) throw e
				if (mutable.value.account == account) mutablePlaylists.value = mutablePlaylists.value.copy(error = message(e))
			} finally {
				if (mutable.value.account == account) mutablePlaylists.value = mutablePlaylists.value.copy(loading = mutablePlaylists.value.loading - playlist.key)
				playlistJobs.remove(playlist.key)
			}
		}
	}

	suspend fun refreshStorage() {
		val bytes = withContext(Dispatchers.IO) { downloads.sizeBytes + artwork.sizeBytes }
		mutableStorage.value = mutableStorage.value.copy(bytes = bytes)
	}

	fun clearDownloads() {
		if (mutableStorage.value.clearing) return
		clearGeneration++
		mutableStorage.value = mutableStorage.value.copy(clearing = true, message = null, error = false)
		scope.launch {
			try {
				downloadQueue.clearAll()
				refreshStorage()
				mutableStorage.value = mutableStorage.value.copy(clearing = false, message = "Скачанная музыка удалена.")
			} catch (e: Exception) {
				if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
				refreshStorage()
				mutableStorage.value = mutableStorage.value.copy(clearing = false, error = true, message = "Не удалось удалить все файлы. Повторите очистку.")
			}
		}
	}

	fun logout() {
		mutableSession.value.account?.id?.let(playbackHistory::clearSelection)
		epoch++
		sessionJob?.cancel()
		website.reset()
		restoreJob.cancel()
		syncJob?.cancel()
		cancelPlaylistJobs()
		cancelPendingDownloads()
		downloads.pause()
		music.reset()
		mutable.value = LibraryState()
		mutablePlaylists.value = PlaylistsState()
		mutableSession.value = VkSessionState(SessionStatus.CHECKING)
		logoutJob = scope.launch {
			withContext(Dispatchers.IO) { persistence.withLock { store.forgetAccount() } }
			WebStorage.getInstance().deleteAllData()
			kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
				CookieManager.getInstance().removeAllCookies {
					CookieManager.getInstance().flush()
					if (continuation.isActive) continuation.resume(Unit) { _, _, _ -> }
				}
			}
			mutableSession.value = VkSessionState(SessionStatus.SIGNED_OUT)
		}
	}

	private fun logFailure(tag: String, e: Exception) {
		val code = (e as? VkWebException)?.code?.takeIf { it.matches(Regex("[A-Z_0-9]{1,48}")) } ?: "NETWORK"
		if (BuildConfig.DEBUG) android.util.Log.d(tag, "VK request failed: $code")
	}

	private fun message(e: Exception): String = when (e) {
		is VkWebException -> e.message.orEmpty()
		is IOException -> "Не удалось обновить данные VK. Проверьте подключение и повторите попытку."
		else -> "Не удалось обработать ответ VK. Обновите страницу входа и повторите попытку."
	}
}

@androidx.annotation.OptIn(UnstableApi::class)
val Context.playerServices: PlayerServices get() = (applicationContext as VkPlayerApplication).services
