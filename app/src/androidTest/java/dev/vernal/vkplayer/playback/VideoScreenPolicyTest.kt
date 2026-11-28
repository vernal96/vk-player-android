package dev.vernal.vkplayer.playback

import android.content.ComponentName
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.ui.playback.VideoPlayerScreen
import dev.vernal.vkplayer.ui.playback.rememberPlaybackState
import dev.vernal.vkplayer.ui.theme.VkPlayerTheme
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

@UnstableApi
class VideoScreenPolicyTest {
	@Test fun viewingPreventsTimeoutButManualSleepAndPauseStillWork() {
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val device = UiDevice.getInstance(instrumentation)
		val timeout = device.executeShellCommand("settings get system screen_off_timeout").trim()
		val plugged = device.executeShellCommand("settings get global stay_on_while_plugged_in").trim()
		val fixture = File(context.cacheDir, "timeout-test.mp4")
		instrumentation.context.assets.open("screen-timeout.mp4").use { input -> fixture.outputStream().use(input::copyTo) }
		fun <T> read(block: () -> T): T { var result: T? = null; instrumentation.runOnMainSync { result = block() }; @Suppress("UNCHECKED_CAST") return result as T }
		fun await(condition: () -> Boolean) {
			val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
			while (!condition()) { if (System.nanoTime() > end) fail("Video state timed out"); Thread.sleep(100) }
		}
		device.wakeUp(); device.pressMenu()
		val activity = ActivityScenario.launch(MainActivity::class.java)
		val controller = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
			.buildAsync().get(15, TimeUnit.SECONDS)
		var window: android.view.Window? = null
		try {
			device.executeShellCommand("settings put system screen_off_timeout 1000")
			device.executeShellCommand("settings put global stay_on_while_plugged_in 0")
			activity.onActivity {
				window = it.window
				it.setContent {
					VkPlayerTheme {
						VideoPlayerScreen(controller, rememberPlaybackState(controller), emptyList(),
							fullScreen = false, onFullScreen = {}, onClose = {}, onOpenVideo = {}, onSource = {})
					}
				}
			}
			read {
				controller.setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(fixture)).setMediaMetadata(
					MediaMetadata.Builder().setTitle("Screen timeout fixture").setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO).build()).build())
				controller.repeatMode = Player.REPEAT_MODE_ONE
				controller.prepare(); controller.play()
			}
			await { read { controller.isPlaying && window!!.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 } }
			val surface = requireNotNull(device.wait(Until.findObject(By.desc("Показать управление видео")), 5_000))
			assertEquals("The inline video surface must span the screen width", device.displayWidth, surface.visibleBounds.width())
			surface.click()
			val slider = requireNotNull(device.wait(Until.findObject(By.desc("Позиция воспроизведения")), 5_000))
			val fullScreen = requireNotNull(device.findObject(By.desc("Полный экран")))
			val sliderBounds = slider.visibleBounds
			assertTrue("The full-screen button must share the timeline row",
				fullScreen.visibleBounds.centerY() in sliderBounds.top until sliderBounds.bottom)
			// Android clamps short settings to its device minimum (normally 10 seconds).
			Thread.sleep(13_000)
			assertTrue("Automatic timeout must not turn off a playing video", device.isScreenOn)
			val before = read { controller.currentPosition }
			device.sleep(); Thread.sleep(2500)
			assertFalse("Power button must still turn off the screen", device.isScreenOn)
			assertTrue("Audio must continue after manual screen off", read { controller.isPlaying && controller.currentPosition > before + 1000 })
			device.wakeUp(); device.pressMenu()
			read { controller.pause() }
			await { read { window!!.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0 } }
			await { !device.isScreenOn }
			assertFalse("Paused video must allow automatic screen timeout", device.isScreenOn)
		} finally {
			device.executeShellCommand("settings put system screen_off_timeout $timeout")
			device.executeShellCommand("settings put global stay_on_while_plugged_in $plugged")
			device.wakeUp(); device.pressMenu()
			read { controller.stop(); controller.clearMediaItems(); controller.repeatMode = Player.REPEAT_MODE_OFF; controller.release() }
			activity.close(); fixture.delete()
		}
	}
}
