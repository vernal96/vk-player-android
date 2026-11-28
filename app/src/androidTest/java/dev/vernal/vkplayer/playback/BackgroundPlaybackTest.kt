package dev.vernal.vkplayer.playback

import android.app.NotificationManager
import android.content.ComponentName
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.vernal.vkplayer.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.sin

@UnstableApi
@RunWith(AndroidJUnit4::class)
class BackgroundPlaybackTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private val device = UiDevice.getInstance(instrumentation)
	private lateinit var controller: MediaController

	@Test fun audioContinuesWithScreenOffAndActivityDestroyed() {
		val fixture = makeAudio()
		var activity: ActivityScenario<MainActivity>? = ActivityScenario.launch(MainActivity::class.java)
		try {
			val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
			val future = MediaController.Builder(context, token).buildAsync()
			controller = future.get(15, TimeUnit.SECONDS)
			onMain {
				controller.setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(fixture))
					.setMediaMetadata(MediaMetadata.Builder().setTitle("Screen-off test").build()).build())
				controller.prepare()
				controller.play()
			}
			await { controller.isPlaying }
			val before = read { controller.currentPosition }
			device.sleep()
			Thread.sleep(3500)
			assertFalse(device.isScreenOn)
			assertTrue(read { controller.isPlaying })
			assertTrue("Position must advance with screen off", read { controller.currentPosition } > before + 2000)
			assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications.isNotEmpty())

			activity?.close(); activity = null
			val afterClose = read { controller.currentPosition }
			Thread.sleep(2500)
			assertTrue("Service survives activity teardown", read { controller.currentPosition } > afterClose + 1000)
			device.wakeUp()
			device.pressMenu()
			activity = ActivityScenario.launch(MainActivity::class.java)
			assertEquals("Screen-off test", read { controller.mediaMetadata.title.toString() })
			onMain { controller.pause() }
			await { !controller.isPlaying }
			val paused = read { controller.currentPosition }
			Thread.sleep(700)
			assertTrue(read { controller.currentPosition } - paused < 200)
			onMain { controller.seekTo(20_000); controller.play() }
			await { controller.isPlaying && controller.currentPosition >= 20_000 }
		} finally {
			device.wakeUp()
			if (::controller.isInitialized) onMain { controller.stop(); controller.clearMediaItems(); controller.release() }
			activity?.close()
			fixture.delete()
		}
	}

	private fun makeAudio(): File {
		val rate = 16000
		val count = rate * 90
		val data = ByteBuffer.allocate(44 + count * 2).order(ByteOrder.LITTLE_ENDIAN)
		data.put("RIFF".toByteArray()).putInt(36 + count * 2).put("WAVEfmt ".toByteArray())
			.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
			.put("data".toByteArray()).putInt(count * 2)
		repeat(count) { data.putShort((sin(it * 2.0 * Math.PI * 440 / rate) * 500).toInt().toShort()) }
		return File(context.cacheDir, "screen-off-test.wav").apply { writeBytes(data.array()) }
	}

	private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
	private fun <T> read(block: () -> T): T {
		var value: T? = null
		onMain { value = block() }
		@Suppress("UNCHECKED_CAST") return value as T
	}
	private fun await(condition: () -> Boolean) {
		val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
		while (!read(condition)) {
			if (System.nanoTime() > deadline) fail("Player did not reach expected state")
			Thread.sleep(100)
		}
	}
}
