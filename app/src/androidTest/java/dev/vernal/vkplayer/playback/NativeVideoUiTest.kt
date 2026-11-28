package dev.vernal.vkplayer.playback

import android.content.ComponentName
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@UnstableApi
@RunWith(AndroidJUnit4::class)
class NativeVideoUiTest {
	@Test fun searchAndClickOpensNativeVideoWithBackgroundAudio() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveVk") == "true")
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val device = UiDevice.getInstance(instrumentation)
		device.wakeUp(); device.pressMenu()
		val activity = ActivityScenario.launch(MainActivity::class.java)
		lateinit var searchState: dev.vernal.vkplayer.ui.video.VideoSearchState
		activity.onActivity { searchState = androidx.lifecycle.ViewModelProvider(it)[dev.vernal.vkplayer.ui.video.VideoSearchViewModel::class.java].state }
		var controller: MediaController? = null
		fun <T> read(block: () -> T): T {
			var result: T? = null
			instrumentation.runOnMainSync { result = block() }
			@Suppress("UNCHECKED_CAST") return result as T
		}
		fun showControls() {
			if (device.hasObject(By.desc("Скрыть управление видео"))) return
			device.wait(Until.findObject(By.desc("Показать управление видео")), 10_000).click()
		}
		try {
			controller = MediaController.Builder(context, SessionToken(context,
				ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
			val player = controller
			device.wait(Until.findObject(By.text("Видео")), 60_000).click()
			val search = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000)
			assertNotNull("Native search field must be visible", search)
			search.text = "Природа"
			device.findObject(By.desc("Найти")).click()
			val searchDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
			while (read { searchState.isLoading.value || searchState.items.value.none { it.kind == dev.vernal.vkplayer.video.VideoKind.VIDEO } } && System.nanoTime() < searchDeadline) Thread.sleep(200)
			assertTrue("Search must load video metadata", read { searchState.items.value.any { it.kind == dev.vernal.vkplayer.video.VideoKind.VIDEO } })
			device.waitForIdle()
			val result = device.wait(Until.findObject(By.descStartsWith("Смотреть видео:")), 10_000)
			if (result == null) {
				device.takeScreenshot(java.io.File(context.cacheDir, "video-search-failure.png"))
				device.dumpWindowHierarchy(java.io.File(context.cacheDir, "video-search-failure.xml"))
			}
			assertNotNull("Search must return native video cards", result)
			assertTrue("Clips must be a separate native section", device.hasObject(By.text("Клипы")))
			val selectedResult = result.contentDescription
			val selectedTitle = selectedResult.removePrefix("Смотреть видео: ")
			result.click()
			assertTrue("One click must open native player", device.wait(Until.hasObject(By.desc("Показать управление видео")), 60_000))
			assertTrue("The video tab must stay selected in the player", device.findObject(By.text("Видео"))?.parent?.isSelected == true)
			assertTrue(device.hasObject(By.text(selectedTitle)))
			assertTrue(device.hasObject(By.descStartsWith("Смотреть видео:")))
			assertFalse(device.hasObject(By.desc("Полный экран")))
			val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45)
			while (!read { player.isPlaying } && System.nanoTime() < deadline) {
				assertNull("Playback must not fail", read { player.playerError?.errorCode })
				Thread.sleep(200)
			}
			assertTrue(read { player.isPlaying })
			assertTrue(read { player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.isSelected } })
			read { player.seekTo(15_000) }
			val adaptive = read { WebStreamRegistry.get(player.currentMediaItem!!.mediaId)?.mimeType != "video/mp4" }
			val targetHeight = read {
				if (adaptive) player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
					(0 until group.length).filter { group.isTrackSupported(it) }.map { group.getTrackFormat(it).height }
				}.filter { it > 0 }.minOrNull()
				else WebStreamRegistry.get(player.currentMediaItem!!.mediaId)?.variants?.mapNotNull { it.height }?.minOrNull()
			}
			showControls()
			device.findObject(By.desc("Качество видео")).click()
			val quality = device.wait(Until.findObject(By.desc("Качество ${targetHeight}p")), 10_000)
			assertNotNull("Video must expose available qualities", quality)
			quality.click()
			val qualityDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
			while (adaptive && read { player.trackSelectionParameters.overrides.isEmpty() } && System.nanoTime() < qualityDeadline) Thread.sleep(100)
			if (adaptive) assertTrue("Quality command must reach the service", read { player.trackSelectionParameters.overrides.isNotEmpty() })
			val beforeFullScreen = read { player.currentPosition }
			showControls()
			device.findObject(By.desc("Полный экран")).click()
			val enteredFullScreen = device.wait(Until.hasObject(By.desc("Выйти из полного экрана")), 15_000)
			if (!enteredFullScreen) device.takeScreenshot(java.io.File(context.cacheDir, "fullscreen-failure.png"))
			assertTrue("Full screen controls must appear", enteredFullScreen)
			// Fresh Android installs show a system immersive-mode tutorial.
			device.wait(Until.findObject(By.text("Got it")), 3000)?.click()
			assertFalse(device.hasObject(By.text("Аккаунт")))
			device.takeScreenshot(java.io.File(context.cacheDir, "video-fullscreen.png"))
			assertTrue("Full screen must preserve position: before=$beforeFullScreen, after=${read { player.currentPosition }}", read { player.currentPosition >= beforeFullScreen - 1000 })
			device.pressBack()
			val exitedFullScreen = device.wait(Until.hasObject(By.text(selectedTitle)), 15_000)
			if (!exitedFullScreen) {
				device.takeScreenshot(java.io.File(context.cacheDir, "fullscreen-exit-failure.png"))
				device.dumpWindowHierarchy(java.io.File(context.cacheDir, "fullscreen-exit-failure.xml"))
			}
			assertTrue("Back must exit full screen", exitedFullScreen)
			if (adaptive) assertTrue(read { player.trackSelectionParameters.overrides.isNotEmpty() })
			val stream = read { WebStreamRegistry.get(player.currentMediaItem!!.mediaId)!! }
			val fixed = stream.variants.filter { !it.adaptive && it.height != null }.distinctBy { it.height }.sortedBy { it.height }
			if (fixed.size >= 2) {
				read {
					player.pause()
					player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
					player.setMediaItem(WebStreamRegistry.register(stream.copy(url = fixed[0].url, mimeType = "video/mp4")), 10_000)
					player.prepare()
				}
				val mp4Deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
				while (read { player.playbackState != androidx.media3.common.Player.STATE_READY } && System.nanoTime() < mp4Deadline) Thread.sleep(150)
				showControls()
				device.findObject(By.desc("Качество видео")).click()
				device.wait(Until.findObject(By.desc("Качество ${fixed[1].height}p")), 5000).click()
				val replacementDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
				while (read { player.playbackState != androidx.media3.common.Player.STATE_READY } && System.nanoTime() < replacementDeadline) Thread.sleep(150)
				assertEquals(fixed[1].url, read { WebStreamRegistry.get(player.currentMediaItem!!.mediaId)?.url })
				assertFalse(read { player.playWhenReady })
				assertTrue("MP4 quality switch must preserve paused position", kotlin.math.abs(read { player.currentPosition } - 10_000) < 1000)
				android.util.Log.i("VkVideoTest", "MP4 quality switch preserved pause and position")
				read { player.play() }
			}
			val resumeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
			while (!read { player.isPlaying } && System.nanoTime() < resumeDeadline) Thread.sleep(150)
			val before = read { player.currentPosition }
			device.sleep(); Thread.sleep(2500)
			assertFalse(device.isScreenOn)
			assertTrue("Audio must advance after full screen and screen off: before=$before, after=${read { player.currentPosition }}, state=${read { player.playbackState }}", read { player.isPlaying && player.currentPosition > before + 1000 })
			assertTrue("Video decoding must stop in background", read { player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) })
			device.wakeUp(); device.pressMenu()
			val frame = By.descEndsWith("управление видео")
			val videoBounds = device.wait(Until.findObject(frame), 10_000).visibleBounds
			val related = By.descStartsWith("Смотреть видео:")
			val beforeScroll = device.findObjects(related).map { it.contentDescription to it.visibleBounds }
			device.findObject(By.scrollable(true)).scroll(Direction.DOWN, 0.75f)
			assertNotEquals("Related results must scroll", beforeScroll,
				device.findObjects(related).map { it.contentDescription to it.visibleBounds })
			assertEquals("Scrolling must keep the video pinned", videoBounds, device.findObject(frame).visibleBounds)
			val x = videoBounds.left + videoBounds.width() / 4
			device.swipe(x, videoBounds.top + videoBounds.height() / 5, x, videoBounds.bottom - videoBounds.height() / 5, 30)
			assertTrue("Search must survive full screen rotation", device.wait(Until.hasObject(By.descStartsWith("Смотреть видео:")), 10_000))
			assertEquals("Природа", device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000).text)
		} finally {
			device.wakeUp()
			controller?.let { player -> instrumentation.runOnMainSync { player.stop(); player.clearMediaItems(); player.release() } }
			activity.close()
		}
	}
}
