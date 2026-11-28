package dev.vernal.vkplayer.offline

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import androidx.test.platform.app.InstrumentationRegistry
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.playerServices
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
class OfflineStorageTest {
	@Test fun actualCachedMediaPlaysOfflineAndAllAccountFilesAreRemoved() = runBlocking {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val services = withContext(Dispatchers.Main) { context.playerServices }
		val downloads = services.downloads
		withContext(Dispatchers.Main) { downloads.awaitInitialized() }
		check(downloads.statuses.value.isEmpty()) { "Storage fixture requires an empty test installation" }
		// Seed valid cache spans through Media3's API; never replace an open cache directory.
		val cache = OfflineDownloads::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(downloads) as SimpleCache
		val index = downloads.manager.downloadIndex as WritableDownloadIndex
		val completed = VkTrack("990000000001", "-9_1", "Offline fixture", "Artist", 8)
		val partial = completed.copy(accountId = "990000000002", id = "-9_2")
		val audio = wav()
		val files = mutableListOf<File>()
		fun cacheBytes(key: String, data: ByteArray) {
			val hole = cache.startReadWrite(key, 0, data.size.toLong())
			try {
				val file = cache.startFile(key, 0, data.size.toLong())
				file.writeBytes(data); cache.commitFile(file, data.size.toLong()); files.add(file)
				cache.applyContentMetadataMutations(key, ContentMetadataMutations.setContentLength(ContentMetadataMutations(), data.size.toLong()))
			} finally { cache.releaseHoleSpan(hole) }
		}
		fun seed(track: VkTrack, data: ByteArray, state: Int) {
			cacheBytes(track.mediaId, data)
			val request = DownloadRequest.Builder(track.mediaId, Uri.parse("https://fixture.vkuseraudio.ru/${track.id}.wav"))
				.setMimeType("audio/wav").setCustomCacheKey(track.mediaId).setData(JSONObject()
					.put("page", "https://vk.com/audios${track.accountId}").put("ua", "test")
					.put("title", track.title).put("artist", track.artist).toString().toByteArray()).build()
			index.putDownload(Download(request, state, 1, 1, data.size.toLong(), 0,
				if (state == Download.STATE_FAILED) Download.FAILURE_REASON_UNKNOWN else 0,
				DownloadProgress().apply { bytesDownloaded = data.size.toLong(); percentDownloaded = 100f }))
		}
		val artworkFile = File(context.filesDir, "music-artwork/${completed.accountId}_${completed.id}.img")
		var player: ExoPlayer? = null
		try {
			seed(completed, audio, Download.STATE_COMPLETED)
			seed(partial, audio.copyOf(1000), Download.STATE_FAILED)
			cacheBytes("orphaned-partial-fixture", ByteArray(512))
			artworkFile.parentFile!!.mkdirs(); artworkFile.writeBytes(ByteArray(128))
			withContext(Dispatchers.Main) { downloads.awaitInitialized(); services.refreshStorage() }
			assertEquals(2, downloads.statuses.value.size)
			assertTrue(services.storage.value.bytes >= audio.size + 1000 + 512 + 128)
			val source = requireNotNull(downloads.offlineSource(completed.mediaItem()))
			withContext(Dispatchers.Main) {
				player = ExoPlayer.Builder(context).build().apply { setMediaSource(source); prepare(); play() }
			}
			withTimeout(15_000) { while (!withContext(Dispatchers.Main) { player!!.isPlaying }) delay(100) }
			delay(600)
			assertTrue(withContext(Dispatchers.Main) { player!!.currentPosition > 100 })
			withContext(Dispatchers.Main) { player!!.stop(); player!!.release(); player = null; services.clearDownloads() }
			withTimeout(15_000) { while (services.storage.value.clearing) delay(100) }
			assertFalse(services.storage.value.error)
			assertEquals(0L, services.storage.value.bytes)
			assertTrue(downloads.statuses.value.isEmpty())
			assertTrue(files.none { it.exists() }); assertFalse(artworkFile.exists())
			assertNull(downloads.offlineSource(completed.mediaItem()))
		} finally {
			withContext(Dispatchers.Main) { player?.release(); downloads.clearAll() }
			artworkFile.delete()
		}
	}

	private fun wav(): ByteArray {
		val rate = 8000; val count = rate * 8
		return ByteBuffer.allocate(44 + count * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
			put("RIFF".toByteArray()); putInt(36 + count * 2); put("WAVEfmt ".toByteArray())
			putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
			put("data".toByteArray()); putInt(count * 2)
			repeat(count) { putShort(0) }
		}.array()
	}
}
