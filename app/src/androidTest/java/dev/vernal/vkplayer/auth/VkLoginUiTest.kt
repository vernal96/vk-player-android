package dev.vernal.vkplayer.auth

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Fresh-install test; never imports a session or submits a phone number/password. */
@RunWith(AndroidJUnit4::class)
class VkLoginUiTest {
	@Test fun freshInstallStartsWithLoginAndReachesPhoneForm() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveLogin") == "true")
		val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
		device.wakeUp(); device.pressMenu()
		ActivityScenario.launch(MainActivity::class.java).use { scenario ->
			assertTrue(device.wait(Until.hasObject(By.text("Повторить вход")), 60_000))
			assertFalse(device.hasObject(By.text("Музыка")))
			assertFalse(device.hasObject(By.text("Закрыть")))
			fun findWebView(view: View): WebView? = when (view) {
				is WebView -> view
				is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findWebView(view.getChildAt(it)) }
				else -> null
			}
			fun hasForm(): Boolean {
				val result = AtomicBoolean(false)
				val done = CountDownLatch(1)
				scenario.onActivity { activity ->
					val browser = findWebView(activity.window.decorView)
					if (browser == null) done.countDown()
					else browser.evaluateJavascript(
						"""!!document.querySelector('input[type="tel"], input[type="email"], input[autocomplete="username"]')"""
					) { value -> result.set(value == "true"); done.countDown() }
				}
				done.await(2, TimeUnit.SECONDS)
				return result.get()
			}
			val otherMethod = By.text(Pattern.compile(
				"Войти другим способом|Другие способы входа|Other sign.in options", Pattern.CASE_INSENSITIVE))
			val deadline = android.os.SystemClock.elapsedRealtime() + 45_000
			var found = false
			while (!found && android.os.SystemClock.elapsedRealtime() < deadline) {
				found = hasForm() || (device.hasObject(By.clazz("android.widget.EditText")) &&
					device.hasObject(By.text(Pattern.compile("Телефон|Почта|Phone|Email", Pattern.CASE_INSENSITIVE))))
				if (!found) {
					device.findObject(otherMethod)?.click()
					Thread.sleep(400)
				}
			}
			assertTrue("VK must present a phone or email form, directly or through sign-in options", found)
			assertEquals("dev.vernal.vkplayer", device.currentPackageName)
			if (InstrumentationRegistry.getArguments().getString("loginScreenshot") == "true") {
				assertTrue(device.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
					"login-phone-form.png")))
			}
			device.pressBack()
			assertFalse(device.hasObject(By.text("Моя музыка")))
		}
	}
}
