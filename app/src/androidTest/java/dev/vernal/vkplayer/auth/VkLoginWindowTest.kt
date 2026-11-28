package dev.vernal.vkplayer.auth

import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Exercises real WebView window/navigation callbacks without account data. */
@RunWith(AndroidJUnit4::class)
class VkLoginWindowTest {
	@Test fun authenticatedMobilePageHandsIdentityToTheApp() {
		val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
		device.wakeUp()
		device.pressMenu()
		val confirmed = CountDownLatch(1)
		val handoff = AtomicReference<VkWebLoginIdentity>()
		ActivityScenario.launch(MainActivity::class.java).use { scenario ->
			lateinit var browser: VkLoginBrowser
			scenario.onActivity { activity ->
				browser = VkLoginBrowser(activity, {}, {}, { identity ->
					handoff.set(identity)
					confirmed.countDown()
				})
				activity.setContentView(browser)
				(browser.getChildAt(0) as WebView).loadFixture("https://m.vk.ru/feed",
					"<script>window.vk = {id: 12345}</script>")
			}
			try {
				assertTrue("An authenticated page must trigger the native handoff", confirmed.await(10, TimeUnit.SECONDS))
				assertEquals("12345", handoff.get().accountId)
				assertEquals("https://m.vk.ru", handoff.get().origin)
			} finally {
				scenario.onActivity { browser.release() }
			}
		}
	}

	@Test fun popupReturnsToParentAndAppLinksReportAnError() {
		val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
		device.wakeUp(); device.pressMenu()
		val messages = CopyOnWriteArrayList<String>()
		lateinit var browser: VkLoginBrowser
		ActivityScenario.launch(MainActivity::class.java).use { scenario ->
			try {
				scenario.onActivity { activity ->
					browser = VkLoginBrowser(activity, {}, { it?.let(messages::add) }, {})
					activity.setContentView(browser)
					(browser.getChildAt(0) as WebView).loadFixture("https://vk.com/login", """
							<meta name="viewport" content="width=device-width, initial-scale=1">
							<style>body { padding-top: 64px; }</style>
							<button onclick="window.open('about:blank', '_blank')">Open login popup</button>
							<a href="vk://auth">Open app link</a>
						""".trimIndent())
				}
				val popup = device.wait(Until.findObject(By.text("Open login popup")), 10_000)
				assertNotNull("Fixture popup button must be visible", popup)
				val point = popup.visibleCenter
				assertTrue(device.click(point.x, point.y))
				val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
				var opened = false
				while (!opened && android.os.SystemClock.elapsedRealtime() < deadline) {
					scenario.onActivity { opened = browser.childCount == 2 }
					if (!opened) Thread.sleep(100)
				}
				scenario.onActivity {
					assertEquals("Popup must be attached to its native container; $messages", 2, browser.childCount)
					assertTrue(browser.back())
					assertEquals(1, browser.childCount)
				}
				device.wait(Until.findObject(By.text("Open app link")), 10_000).click()
				device.waitForIdle()
				assertEquals("dev.vernal.vkplayer", device.currentPackageName)
				assertTrue("Unsupported deep link must have a visible explanation", messages.any { it.contains("Не удалось продолжить") })
			} finally {
				scenario.onActivity { browser.release() }
			}
		}
	}

	private fun WebView.loadFixture(address: String, html: String) {
		val delegate = webViewClient
		webViewClient = object : WebViewClient() {
			override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
				if (request.isForMainFrame && request.url.toString() == address)
					WebResourceResponse("text/html", "UTF-8", html.byteInputStream()) else null

			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
				delegate.shouldOverrideUrlLoading(view, request)

			override fun onPageFinished(view: WebView, url: String?) {
				delegate.onPageFinished(view, url)
			}
		}
		loadUrl(address)
	}
}
