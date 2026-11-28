package dev.vernal.vkplayer.playback

import android.content.ComponentName
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.ui.video.VideoSearchViewModel
import dev.vernal.vkplayer.ui.video.VideoSearchState
import dev.vernal.vkplayer.video.VideoKind
import dev.vernal.vkplayer.video.VideoSort
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

@UnstableApi
class VideoSearchPresentationTest {
	@Test fun datesSortsAndPortraitClipPlayback() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveVk") == "true")
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val device = UiDevice.getInstance(instrumentation)
		device.wakeUp(); device.pressMenu()
		fun <T> read(block: () -> T): T { var result: T? = null; instrumentation.runOnMainSync { result = block() }; @Suppress("UNCHECKED_CAST") return result as T }
		fun await(block: () -> Boolean) {
			val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
			while (!read(block)) { if (System.nanoTime() > end) fail("Video UI state timed out"); Thread.sleep(200) }
		}
		ActivityScenario.launch(MainActivity::class.java).use { activity ->
			lateinit var state: VideoSearchState
			activity.onActivity { state = ViewModelProvider(it)[VideoSearchViewModel::class.java].state }
			val player = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
			try {
				device.wait(Until.findObject(By.text("Видео")), 60_000).click()
				device.findObject(By.clazz("android.widget.EditText")).text = "Природа"
				device.findObject(By.desc("Найти")).click()
				await { !state.isLoading.value && state.items.value.any { it.kind == VideoKind.CLIP } }
				assertTrue(read { state.items.value.any { it.kind == VideoKind.VIDEO && it.publishedAt != null } })
				device.takeScreenshot(java.io.File(context.cacheDir, "video-results.png"))
				for (sort in listOf(VideoSort.NEWEST, VideoSort.LONGEST, VideoSort.RELEVANCE)) {
					device.findObject(By.textStartsWith("Сортировка:")).click()
					device.wait(Until.findObject(By.text(sort.label)), 5000).click()
					await { state.sort.value == sort && !state.isLoading.value && state.items.value.any { it.kind == VideoKind.VIDEO } }
					assertNull(read { state.loadError.value })
				}
				await { state.items.value.any { it.kind == VideoKind.CLIP } }
				val clip = device.wait(Until.findObject(By.descStartsWith("Смотреть клип:")), 10_000)
				assertNotNull("Portrait clip card must be visible", clip)
				clip.click()
				assertTrue(device.wait(Until.hasObject(By.desc("Показать управление видео")), 60_000))
				await { player.isPlaying && player.videoSize.height > 0 }
				assertTrue("Clip must keep its portrait picture", read { player.videoSize.height > player.videoSize.width })
				device.findObject(By.desc("Показать управление видео")).click()
				device.findObject(By.desc("Полный экран")).click()
				assertTrue(device.wait(Until.hasObject(By.desc("Выйти из полного экрана")), 10_000))
				device.wait(Until.findObject(By.text("Got it")), 3000)?.click()
				assertTrue(device.displayHeight > device.displayWidth)
				device.takeScreenshot(java.io.File(context.cacheDir, "clip-fullscreen.png"))
				device.pressBack()
				assertTrue(device.wait(Until.hasObject(By.desc("Полный экран")), 10_000))
			} finally { read { player.stop(); player.clearMediaItems(); player.release() } }
		}
	}
}
