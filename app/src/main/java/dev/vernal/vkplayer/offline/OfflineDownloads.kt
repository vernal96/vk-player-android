package dev.vernal.vkplayer.offline

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.music.ResolvedMusicStream
import dev.vernal.vkplayer.playback.VkNetwork
import dev.vernal.vkplayer.web.WebStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

@UnstableApi
data class DownloadStatus(val state: Int, val percent: Float, val bytes: Long) {
	val complete: Boolean get() = state == Download.STATE_COMPLETED
	val active: Boolean get() = state in setOf(Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING)
}

@UnstableApi
class OfflineDownloads(private val context: Context, scope: CoroutineScope) : MusicDownloadBackend {
	private val database = StandaloneDatabaseProvider(context)
	private val cache = SimpleCache(File(context.filesDir, "offline-music"), NoOpCacheEvictor(), database)
	private val executor = Executors.newFixedThreadPool(3)
	private val index = DefaultDownloadIndex(database)
	private val mutable = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
	override val statuses = mutable.asStateFlow()
	val manager = DownloadManager(context, index, DownloaderFactory { request ->
		val stream = decodeContext(request)
		DefaultDownloaderFactory(CacheDataSource.Factory().setCache(cache)
			.setUpstreamDataSourceFactory(VkNetwork.factory(stream)), executor).createDownloader(request)
	}).apply {
		maxParallelDownloads = 2
		minRetryCount = 2
		requirements = Requirements(Requirements.NETWORK)
		addListener(object : DownloadManager.Listener {
			override fun onInitialized(downloadManager: DownloadManager) { scope.launch { refresh() } }
			override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
				scope.launch { refresh() }
			}
			override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) { scope.launch { refresh() } }
		})
	}

	init {
		scope.launch {
			while (true) { refresh(); delay(1000) }
		}
	}

	private suspend fun refresh() {
		val result = withContext(Dispatchers.IO) {
			index.getDownloads().use { cursor ->
				buildMap {
					while (cursor.moveToNext()) {
						val d = cursor.download
						put(d.request.id, DownloadStatus(d.state, d.percentDownloaded, d.bytesDownloaded))
					}
				}
			}
		}.toMutableMap()
		manager.currentDownloads.forEach { d -> result[d.request.id] = DownloadStatus(d.state, d.percentDownloaded, d.bytesDownloaded) }
		mutable.value = result
	}

	override fun add(track: VkTrack, resolved: ResolvedMusicStream) {
		val stream = resolved.forTrack(track)
		val data = JSONObject().put("page", stream.pageUrl).put("ua", stream.userAgent)
			.put("title", track.title).put("artist", track.artist).put("account", track.accountId).put("track", track.id)
			.put("resolverVersion", 2).put("resolvedTrack", resolved.trackId)
		val request = DownloadRequest.Builder(track.mediaId, Uri.parse(stream.url)).setMimeType(stream.mimeType)
			.setData(data.toString().toByteArray(Charsets.UTF_8)).build()
		DownloadService.sendAddDownload(context, MusicDownloadService::class.java, request, true)
		DownloadService.sendResumeDownloads(context, MusicDownloadService::class.java, true)
	}

	override fun remove(id: String) = DownloadService.sendRemoveDownload(context, MusicDownloadService::class.java, id, true)

	val sizeBytes: Long get() = cache.cacheSpace

	override suspend fun awaitInitialized() {
		withTimeout(30_000) { while (!manager.isInitialized) delay(100) }
		refresh()
	}

	override suspend fun clearAll() {
		awaitInitialized()
		manager.removeAllDownloads()
		withTimeout(60_000) {
			do {
				delay(100)
				refresh()
			} while (statuses.value.isNotEmpty() || manager.currentDownloads.isNotEmpty())
		}
		// Remove unreferenced partial spans only after every downloader is gone.
		withContext(Dispatchers.IO) { cache.keys.toList().forEach(cache::removeResource) }
	}

	override fun resumeAccount(account: String) {
		manager.setStopReason(null, 1)
		statuses.value.keys.filter { it.startsWith("vk-audio:$account:") }.forEach { manager.setStopReason(it, Download.STOP_REASON_NONE) }
		DownloadService.sendResumeDownloads(context, MusicDownloadService::class.java, false)
	}
	fun pause() {
		// Persist the stop reason so logging into another account cannot restart
		// this account's partial downloads after a process restart.
		manager.setStopReason(null, 1)
		manager.pauseDownloads()
	}

	fun resumePending(account: String) {
		if (manager.currentDownloads.any { it.request.id.startsWith("vk-audio:$account:") &&
			it.stopReason == Download.STOP_REASON_NONE })
			DownloadService.sendResumeDownloads(context, MusicDownloadService::class.java, false)
	}

	suspend fun offlineSource(item: MediaItem): MediaSource? = withContext(Dispatchers.IO) {
		val saved = index.getDownload(item.mediaId)?.takeIf { it.state == Download.STATE_COMPLETED } ?: return@withContext null
		val localItem = saved.request.toMediaItem().buildUpon().setMediaId(item.mediaId).setMediaMetadata(item.mediaMetadata).build()
		// No upstream is configured: completed downloads must play without a
		// network connection or renewal of expired signed URLs.
		DefaultMediaSourceFactory(context).setDataSourceFactory(CacheDataSource.Factory().setCache(cache)
			.setUpstreamDataSourceFactory(null)).createMediaSource(localItem)
	}

	private fun decodeContext(request: DownloadRequest): WebStream {
		val value = JSONObject(request.data.toString(Charsets.UTF_8))
		return WebStream(request.uri.toString(), value.getString("page"), value.getString("title"),
			value.optString("artist"), request.mimeType, false, 0, value.getString("ua"))
	}
}
