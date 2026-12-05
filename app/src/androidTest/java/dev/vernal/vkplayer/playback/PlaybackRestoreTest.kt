package dev.vernal.vkplayer.playback

import android.content.ComponentName
import android.net.Uri
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.WritableDownloadIndex
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.auth.VkAccount
import dev.vernal.vkplayer.auth.VkWebLoginIdentity
import dev.vernal.vkplayer.music.MusicLibraryStore
import dev.vernal.vkplayer.music.VkPlaylist
import dev.vernal.vkplayer.music.VkTrack
import dev.vernal.vkplayer.offline.OfflineDownloads
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.web.WebStream
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

@UnstableApi
class PlaybackRestoreTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private val device = UiDevice.getInstance(instrumentation)
	private val account = "990000000055"
	private fun <T> main(block: () -> T): T {
		val result = java.util.concurrent.FutureTask(block)
		instrumentation.runOnMainSync(result)
		return result.get()
	}

	private fun await(message: String, condition: () -> Boolean) {
		val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
		while (!condition()) {
			if (System.nanoTime() >= deadline) fail(message)
			Thread.sleep(100)
		}
	}

	// Use a complete cached file for each track, so the restored queue must play without VK.
	private fun cacheTracks(downloads: OfflineDownloads, tracks: List<VkTrack>, media: File) {
		val cache = OfflineDownloads::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(downloads) as SimpleCache
		val index = downloads.manager.downloadIndex as WritableDownloadIndex
		for (track in tracks) {
			val uri = Uri.parse("https://fixture.vkuseraudio.ru/${track.id}.mp4")
			val size = media.length()
			val span = cache.startReadWrite(track.mediaId, 0, size)
			if (!span.isCached) {
				try {
					val target = cache.startFile(track.mediaId, 0, size)
					media.copyTo(target, overwrite = true)
					cache.commitFile(target, size)
					cache.applyContentMetadataMutations(track.mediaId,
						ContentMetadataMutations.setContentLength(ContentMetadataMutations(), size))
				} finally { cache.releaseHoleSpan(span) }
			}
			val request = DownloadRequest.Builder(track.mediaId, uri).setCustomCacheKey(track.mediaId).setMimeType("video/mp4").build()
			index.putDownload(Download(request, Download.STATE_COMPLETED, 1, 1, size, 0, 0, DownloadProgress()))
		}
	}

	@Test fun taskRemovalRestoresVideoPositionAndMusicQueue() {
		val tracks = (1..4).map { VkTrack(account, "-9_$it", "Fixture $it", "Artist", 45) }
		val playlist = VkPlaylist(account, "-8", "7", "Fixture playlist", tracks.size)
		MusicLibraryStore(context).use {
			org.junit.Assume.assumeTrue("Use a signed-out test installation", it.activeAccount() in setOf(null, account))
			it.saveAccount(VkAccount(account))
			it.replace(account, tracks)
			it.replacePlaylists(account, listOf(playlist))
			it.replace(account, tracks, playlist.key)
		}
		val file = File(context.cacheDir, "restore-test.mp4")
		instrumentation.context.assets.open("screen-timeout.mp4").use { input -> file.outputStream().use(input::copyTo) }
		device.wakeUp()
		device.pressMenu()
		var activity = ActivityScenario.launch(MainActivity::class.java)
		val player = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
			.buildAsync().get(15, TimeUnit.SECONDS)
		val services = main { context.playerServices }
		cacheTracks(services.downloads, tracks, file)
		fun reopen() {
			activity.onActivity { it.finishAndRemoveTask() }
			await("Removed task must stop the service queue") { main { player.mediaItemCount == 0 } }
			activity.close()
			activity = ActivityScenario.launch(MainActivity::class.java)
		}
		fun findDesc(label: String) = requireNotNull(device.wait(Until.findObject(By.desc(label)), 12_000)) { label }
		fun seekTwice(right: Boolean) {
			val surface = device.findObject(By.desc("Показать управление видео")) ?: findDesc("Скрыть управление видео")
			val bounds = surface.visibleBounds
			val x = bounds.left + bounds.width() * (if (right) 3 else 1) / 4
			val y = bounds.centerY()
			device.click(x, y)
			Thread.sleep(80)
			device.click(x, y)
		}
		val page = "https://vk.com/video-1_4"
		fun video(url: String) = WebStreamRegistry.register(WebStream(Uri.fromFile(file).toString(), url, "Video fixture", "VK",
			"video/mp4", true, 0, "Test"), account)
		try {
			main {
				if (services.session.value.account?.id != account) {
					services.refreshAccount(loginIdentity = VkWebLoginIdentity(account, "https://vk.com", "Playback fixture"))
				}
			}
			await("Account metadata must be available offline") { services.session.value.account?.id == account }
			main { player.setMediaItem(video(page), 15_000); player.prepare(); player.play() }
			await("Video must start") { main { player.isPlaying && player.duration > 30_000 } }
			main { player.pause(); player.seekTo(15_000) }
			findDesc("Развернуть плеер: Video fixture").click()
			findDesc("Показать управление видео")
			seekTwice(true)
			await("Right double tap must advance 10 seconds") { main { player.currentPosition == 25_000L } }
			seekTwice(false)
			await("Left double tap must rewind 10 seconds") { main { player.currentPosition == 15_000L } }
			findDesc("Показать управление видео").click()
			findDesc("Полный экран").click()
			findDesc("Выйти из полного экрана")
			seekTwice(false)
			await("Double tap in full screen") { main { player.currentPosition == 5_000L } }
			seekTwice(false)
			await("Must clamp at zero") { main { player.currentPosition == 0L } }
			main { player.seekTo(44_000) }
			seekTwice(true)
			await("Must clamp at duration") { main { player.currentPosition in player.duration - 1..player.duration } }
			main {
				player.seekTo(16_000)
				player.setMediaItem(video("https://vk.com/clip-1_5"), 8_000)
				player.prepare()
				player.play()
			}
			await("Second video must start") { main { player.isPlaying } }
			reopen()
			findDesc("Развернуть плеер: Video fixture")
			assertFalse(device.hasObject(By.desc("Показать управление видео")))
			assertTrue(main { !player.playWhenReady && player.currentPosition in 8_000..12_000 })
			assertEquals(16_000L, services.playbackHistory.videoPosition(account, "https://vkvideo.ru/video-1_4"))
			assertNull(services.playbackHistory.videoPosition("22", page))

			main {
				player.setMediaItems(tracks.map { services.mediaItem(it, playlist.key) }, 1, 21_000)
				player.removeMediaItem(2)
			}
			await("Edited queue must be persisted") { services.playbackHistory.restore(account, services)?.items?.size == 3 }
			main { player.prepare(); player.play() }
			await("Offline track must play before closing the task") { main { player.isPlaying && player.currentPosition >= 21_000 } }
			reopen()
			await("The saved queue must load") { main { player.mediaItemCount == 3 } }
			assertTrue(main { !player.playWhenReady && player.currentPosition == 0L && player.currentMediaItemIndex == 1 })
			findDesc("Развернуть плеер: Fixture 2")
			assertNotNull(device.wait(Until.findObject(By.text(playlist.title)), 10_000))
			findDesc("Развернуть плеер: Fixture 2").click()
			findDesc("Воспроизвести").click()
			await("Restored track must play from the cache") { main { player.isPlaying } }
			findDesc("Следующий").click()
			await("Next must skip the removed track") { main { player.isPlaying && player.currentMediaItem?.mediaId == tracks[3].mediaId } }
			findDesc("Предыдущий").click()
			await("Previous must return to the selected track") { main { player.isPlaying && player.currentMediaItem?.mediaId == tracks[1].mediaId } }
			findDesc("Предыдущий").click()
			await("Previous must reach the first track") { main { player.isPlaying && player.currentMediaItem?.mediaId == tracks[0].mediaId } }
			main { player.stop(); player.clearMediaItems() }
			await("Explicit stop clears the restored selection") { services.playbackHistory.restore(account, services) == null }
			assertEquals(16_000L, services.playbackHistory.videoPosition(account, page))
		} finally {
			main { player.stop(); player.clearMediaItems(); player.release() }
			activity.close()
			val downloads = services.downloads
			val cache = OfflineDownloads::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(downloads) as SimpleCache
			val index = downloads.manager.downloadIndex as WritableDownloadIndex
			tracks.forEach { index.removeDownload(it.mediaId); cache.removeResource(it.mediaId) }
			MusicLibraryStore(context).use { if (it.activeAccount() == account) it.forgetAccount() }
			file.delete()
		}
	}
}
