package dev.vernal.vkplayer.playback

import android.content.ComponentName
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.web.StreamScan
import dev.vernal.vkplayer.web.WebStreamParser
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Explicit opt-in: exercises the real VK website, network and CDN, without an account. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class VkPublicPlaybackTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private lateinit var controller: MediaController
	private lateinit var web: WebView

	@Test fun publicVkVideoTransfersFromWebViewAndPlaysWithScreenOff() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveVk") == "true")
		val device = UiDevice.getInstance(instrumentation)
		device.wakeUp()
		device.pressMenu()
		val activity = ActivityScenario.launch(MainActivity::class.java)
		try {
			val observer = context.assets.open("vk_media_observe.js").bufferedReader().use { it.readText() }
			val extract = context.assets.open("vk_media_extract.js").bufferedReader().use { it.readText() }
			val pageUrl = "https://vk.com/video_ext.php?oid=205387401&id=165548505"
			activity.onActivity { host ->
				web = WebView(host).apply {
					settings.javaScriptEnabled = true
					settings.domStorageEnabled = true
					settings.allowFileAccess = false
					settings.allowContentAccess = false
					webViewClient = WebViewClient()
					if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
						WebViewCompat.addDocumentStartJavaScript(this, observer, setOf("https://vk.com"))
					}
				}
				host.setContentView(web)
				web.loadUrl(pageUrl)
			}
			var stream: StreamScan.Ready? = null
			val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
			while (stream == null && System.nanoTime() < deadline) {
				Thread.sleep(1000)
				val result = CountDownLatch(1)
				instrumentation.runOnMainSync {
					web.evaluateJavascript(extract) { raw ->
						stream = WebStreamParser.parse(raw, web.url.orEmpty(), web.settings.userAgentString) as? StreamScan.Ready
						result.countDown()
					}
				}
				assertTrue(result.await(5, TimeUnit.SECONDS))
			}
			assertNotNull("The current VK website must expose a playable stream", stream)
			controller = MediaController.Builder(context, SessionToken(context,
				ComponentName(context, PlaybackService::class.java))).buildAsync().get(15, TimeUnit.SECONDS)
			activity.onActivity { host ->
				controller.setMediaItem(WebStreamRegistry.register(stream!!.stream))
				controller.prepare()
				controller.play()
				host.setContentView(PlayerView(host).apply { player = controller })
				web.destroy()
			}
			val playingDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
			while (!read { controller.isPlaying } && System.nanoTime() < playingDeadline) {
				val error = read { controller.playerError?.errorCode }
				assertNull("Native playback failed with code $error", error)
				Thread.sleep(100)
			}
			assertTrue("Native VK HLS playback must start", read { controller.isPlaying })
			Thread.sleep(700)
			device.takeScreenshot(File(context.getExternalFilesDir(null), "vk-native-video.png"))
			assertTrue("VK stream must have selected audio", read {
				controller.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
			})
			instrumentation.runOnMainSync {
				controller.trackSelectionParameters = controller.trackSelectionParameters.buildUpon()
					.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
			}
			val before = read { controller.currentPosition }
			device.sleep()
			Thread.sleep(2500)
			assertFalse(device.isScreenOn)
			assertTrue(read { controller.isPlaying })
			assertTrue("VK stream must advance with screen off", read { controller.currentPosition } > before + 1500)
		} finally {
			device.wakeUp()
			if (::controller.isInitialized) instrumentation.runOnMainSync {
				controller.stop(); controller.clearMediaItems(); controller.release()
			}
			activity.close()
		}
	}

	private fun <T> read(block: () -> T): T {
		var value: T? = null
		instrumentation.runOnMainSync { value = block() }
		@Suppress("UNCHECKED_CAST") return value as T
	}
}
