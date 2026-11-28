package dev.vernal.vkplayer.music

import android.content.ComponentName
import android.webkit.CookieManager
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.playback.PlaybackService
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Session fixture is supplied privately at runtime, never compiled into the APK. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class VkMusicIntegrationTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private val device = UiDevice.getInstance(instrumentation)
	private lateinit var controller: MediaController

	@Test fun completeLibraryQueueAndOfflinePlayback() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveMusic") == "true")
		device.wakeUp(); device.pressMenu()
		val activity = ActivityScenario.launch(MainActivity::class.java)
		try {
			importPrivateSession()
			lateinit var services: dev.vernal.vkplayer.PlayerServices
			onMain { services = context.playerServices; services.refreshAccount() }
			await(60) { services.session.value.status == dev.vernal.vkplayer.auth.SessionStatus.AUTHENTICATED }
			assertTrue("Authenticated profile must include a name", services.session.value.account?.name?.isNotBlank() == true)
			onMain { services.syncLibrary() }
			await(120) { !services.library.value.syncing }
			assertNull("Library sync must succeed", services.library.value.error)
			android.util.Log.i("VkMusicTest", "Library synchronized: ${services.library.value.tracks.size}")
			val tracks = services.library.value.tracks
			assertTrue("The test account must contain at least three tracks", tracks.size >= 3)
			assertEquals(tracks.size, tracks.map { it.id }.toSet().size)
			assertEquals(services.library.value.total, tracks.size)
			assertEquals(tracks, services.store.tracks(requireNotNull(services.library.value.account)))
			val resolved = kotlinx.coroutines.runBlocking {
				tracks.take(3).map { services.music.resolveStream(it).forTrack(it) }
			}
			assertEquals("Three distinct test songs must resolve to different transports", 3, resolved.map { it.url }.toSet().size)
			assertTrue("Real library must include album artwork", tracks.any { it.artwork != null })
			controller = MediaController.Builder(context, SessionToken(context,
				ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
			onMain {
				controller.setMediaItems(tracks.map(VkTrack::mediaItem))
				controller.prepare(); controller.play()
			}
			await(60) { controller.isPlaying }
			android.util.Log.i("VkMusicTest", "First track playing")
			assertTrue(read { controller.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } })
			assertTrackDuration(tracks[0])
			// Manual list/queue selection must change the decoded media, not just its title.
			onMain { controller.seekToDefaultPosition(2); controller.prepare(); controller.play() }
			await(60) { controller.currentMediaItemIndex == 2 && controller.isPlaying }
			assertTrackDuration(tracks[2])
			onMain { controller.seekToPreviousMediaItem() }
			await(60) { controller.currentMediaItemIndex == 1 && controller.isPlaying }
			assertTrackDuration(tracks[1])
			onMain { controller.seekToDefaultPosition(0) }
			await(60) { controller.currentMediaItemIndex == 0 && controller.isPlaying }
			onMain { controller.seekTo((controller.duration - 1500).coerceAtLeast(0)) }
			device.sleep()
			await(60) { controller.currentMediaItemIndex == 1 && controller.isPlaying }
			android.util.Log.i("VkMusicTest", "Queue advanced with screen off")
			assertTrackDuration(tracks[1])
			assertFalse(device.isScreenOn)
			val before = read { controller.currentPosition }
			Thread.sleep(2000)
			assertTrue(read { controller.currentPosition } > before + 1000)
			onMain { controller.seekTo((controller.duration - 1500).coerceAtLeast(0)) }
			await(60) { controller.currentMediaItemIndex == 2 && controller.isPlaying }
			assertFalse(device.isScreenOn)
			android.util.Log.i("VkMusicTest", "Second queue transition with screen off passed")
			assertTrackDuration(tracks[2])
			device.wakeUp(); device.pressMenu()
			onMain { controller.stop(); controller.clearMediaItems() }
			if (services.downloads.statuses.value.containsKey(tracks[2].mediaId)) {
				onMain { services.downloads.remove(tracks[2].mediaId) }
				await(15) { !services.downloads.statuses.value.containsKey(tracks[2].mediaId) }
			}
			onMain { services.download(tracks[2]) }
			device.pressHome()
			await(120) {
				assertNull("Download preparation must succeed", services.library.value.error)
				assertNotEquals("Download must not fail", androidx.media3.exoplayer.offline.Download.STATE_FAILED,
					services.downloads.statuses.value[tracks[2].mediaId]?.state)
				services.downloads.statuses.value[tracks[2].mediaId]?.complete == true
			}
			android.util.Log.i("VkMusicTest", "Download completed with Activity in background")
			if (tracks[2].artwork != null) await(20) { services.artwork.uri(tracks[2])?.startsWith("file:") == true }
			device.executeShellCommand("am start -n dev.vernal.vkplayer/.MainActivity")
			device.waitForIdle()
			// Kill only the resolver: offline playback must not need the website.
			onMain { services.music.reset() }
			device.executeShellCommand("svc wifi disable")
			device.executeShellCommand("svc data disable")
			onMain {
				controller.setMediaItem(tracks[2].mediaItem()); controller.prepare(); controller.play()
			}
			await(30) { controller.isPlaying }
			assertTrackDuration(tracks[2])
			Thread.sleep(1500)
			assertTrue(read { controller.currentPosition } > 500)
			assertNull(read { controller.playerError })
			onMain { controller.seekTo(90_000) }
			await(15) { controller.isPlaying && controller.currentPosition >= 90_000 }
		} finally {
			device.executeShellCommand("svc wifi enable")
			device.executeShellCommand("svc data enable")
			device.wakeUp()
			if (::controller.isInitialized) onMain { controller.stop(); controller.clearMediaItems(); controller.release() }
			activity.close()
		}
	}

	@Test fun downloadedMusicSurvivesProcessRestartWithoutNetwork() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("offlineRestart") == "true")
		device.wakeUp(); device.pressMenu()
		device.executeShellCommand("svc wifi disable")
		device.executeShellCommand("svc data disable")
		val activity = ActivityScenario.launch(MainActivity::class.java)
		try {
			lateinit var services: dev.vernal.vkplayer.PlayerServices
			onMain { services = context.playerServices }
			await(15) { services.library.value.tracks.isNotEmpty() && services.downloads.statuses.value.values.any { it.complete } }
			val track = services.library.value.tracks.first { services.downloads.statuses.value[it.mediaId]?.complete == true }
			controller = MediaController.Builder(context, SessionToken(context,
				ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
			device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("Музыка")), 10_000).click()
			device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("Скачанные")), 10_000).click()
			val savedRow = device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text(track.title)), 10_000)
			assertNotNull("Offline track must appear in the native list", savedRow)
			savedRow.click()
			val miniPlayer = device.wait(androidx.test.uiautomator.Until.findObject(
				androidx.test.uiautomator.By.descStartsWith("Развернуть плеер:")), 10_000)
			assertNotNull("Offline playback must open in the mini player", miniPlayer)
			assertFalse(device.hasObject(androidx.test.uiautomator.By.text("Сейчас играет")))
			await(15) { controller.isPlaying }
			Thread.sleep(1500)
			assertTrue(read { controller.currentPosition } > 500)
			onMain { controller.seekTo(60_000) }
			await(15) { controller.isPlaying && controller.currentPosition >= 60_000 }
			assertFalse(services.library.value.syncing)
			miniPlayer.click()
			device.findObject(androidx.test.uiautomator.By.desc("Открыть очередь")).click()
			assertTrue(device.wait(androidx.test.uiautomator.Until.hasObject(androidx.test.uiautomator.By.textStartsWith("Очередь ·")), 5000))
			android.util.Log.i("VkMusicTest", "Offline playback after process restart passed")
		} finally {
			device.executeShellCommand("svc wifi enable")
			device.executeShellCommand("svc data enable")
			if (::controller.isInitialized) onMain { controller.stop(); controller.clearMediaItems(); controller.release() }
			activity.close()
		}
	}

	@Test fun downloadedTrackCanBeReplacedAndPlayedOffline() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("redownload") == "true")
		device.wakeUp(); device.pressMenu()
		ActivityScenario.launch(MainActivity::class.java).use {
			val services = read { context.playerServices }
			await(30) { services.library.value.tracks.isNotEmpty() && services.downloads.statuses.value.values.any { it.complete } }
			val track = services.library.value.tracks.first { services.downloads.statuses.value[it.mediaId]?.complete == true }
			device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("Скачанные")), 10_000).click()
			device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.desc("Скачанный трек")), 5000).click()
			device.wait(androidx.test.uiautomator.Until.findObject(androidx.test.uiautomator.By.text("Перескачать")), 5000).click()
			await(15) { services.downloads.statuses.value[track.mediaId]?.complete != true }
			await(120) {
				assertNull(services.library.value.error)
				services.downloads.statuses.value[track.mediaId]?.complete == true
			}
			try {
				device.executeShellCommand("svc wifi disable"); device.executeShellCommand("svc data disable")
				controller = MediaController.Builder(context, SessionToken(context,
					ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
				onMain { services.music.reset(); controller.setMediaItem(services.mediaItem(track)); controller.prepare(); controller.play() }
				await(30) { controller.isPlaying }
				assertTrackDuration(track)
				android.util.Log.i("VkMusicTest", "Redownload UI and replacement offline playback passed")
			} finally {
				device.executeShellCommand("svc wifi enable"); device.executeShellCommand("svc data enable")
				if (::controller.isInitialized) onMain { controller.stop(); controller.clearMediaItems(); controller.release() }
			}
		}
	}

	private fun importPrivateSession() {
		val file = File(context.filesDir, "test-web-session.json")
		if (!file.exists()) return
		val rows = JSONArray(file.readText())
		file.delete()
		val done = CountDownLatch(rows.length())
		onMain {
			for (i in 0 until rows.length()) {
				val row = rows.getJSONObject(i)
				val domain = row.getString("domain")
				require(domain.removePrefix(".") in setOf("vk.com", "vk.ru", "vkvideo.ru") || domain.endsWith(".vk.com") || domain.endsWith(".vk.ru"))
				val path = row.optString("path", "/")
				val cookie = "${row.getString("name")}=${row.getString("value")}; Domain=$domain; Path=$path" +
					(if (row.optBoolean("secure")) "; Secure" else "") +
					(if (row.optBoolean("httpOnly")) "; HttpOnly" else "") + "; SameSite=${row.optString("sameSite", "Lax")}"
				CookieManager.getInstance().setCookie("https://${domain.removePrefix(".")}$path", cookie) { done.countDown() }
			}
		}
		assertTrue(done.await(10, TimeUnit.SECONDS))
		onMain { CookieManager.getInstance().flush() }
	}
	private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
	private fun assertTrackDuration(track: VkTrack) {
		assertEquals(track.mediaId, read { controller.currentMediaItem?.mediaId })
		assertTrue("Decoded stream must match selected song duration", kotlin.math.abs(read { controller.duration } - track.durationSeconds * 1000L) < 2500)
	}
	private fun <T> read(block: () -> T): T { var value: T? = null; onMain { value = block() }; @Suppress("UNCHECKED_CAST") return value as T }
	private fun await(seconds: Long, condition: () -> Boolean) {
		val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
		while (!read(condition)) {
			if (::controller.isInitialized && read { controller.playerError } != null) fail("Playback error code: ${read { controller.playerError?.errorCode }}")
			if (System.nanoTime() > end) fail("Timed out waiting for music state")
			Thread.sleep(150)
		}
	}
}
