package dev.vernal.vkplayer.auth

import android.webkit.CookieManager
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.playerServices
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Run last on the disposable test install: expires and then clears its web session. */
@UnstableApi
class AccountLifecycleTest {
	@Test fun expiredSessionKeepsLibraryAndExplicitLogoutReturnsToLogin() {
		assumeTrue(InstrumentationRegistry.getArguments().getString("logoutTest") == "true")
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val device = UiDevice.getInstance(instrumentation)
		fun <T> read(block: () -> T): T { var result: T? = null; instrumentation.runOnMainSync { result = block() }; @Suppress("UNCHECKED_CAST") return result as T }
		fun await(block: () -> Boolean) {
			val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
			while (!read(block)) { if (System.nanoTime() > end) fail("Account state timed out"); Thread.sleep(150) }
		}
		device.wakeUp(); device.pressMenu()
		ActivityScenario.launch(MainActivity::class.java).use {
			val services = read { context.playerServices }
			await { services.session.value.status == SessionStatus.AUTHENTICATED }
			val account = read { services.session.value.account!! }
			val count = services.store.tracks(account.id).size
			assertTrue(count > 0)
			device.wait(Until.findObject(By.text("Аккаунт")), 10_000).click()
			assertTrue(device.hasObject(By.text(account.name)))
			assertFalse(device.hasObject(By.textContains("VK ID")))
			val cleared = CountDownLatch(1)
			read { CookieManager.getInstance().removeAllCookies { cleared.countDown() } }
			assertTrue(cleared.await(10, TimeUnit.SECONDS))
			read { CookieManager.getInstance().flush(); services.refreshAccount() }
			await { services.session.value.status == SessionStatus.EXPIRED }
			assertEquals(count, read { services.library.value.tracks.size })
			assertTrue(device.wait(Until.hasObject(By.text("Войти в VK")), 5000))
			device.findObject(By.text("Музыка")).click()
			assertTrue(device.wait(Until.hasObject(By.text("Моя музыка")), 5000))
			assertFalse(device.hasObject(By.text("Вход VK")))
			assertFalse(device.hasObject(By.desc("Файлы на телефоне")))
			device.findObject(By.text("Аккаунт")).click()
			device.wait(Until.findObject(By.text("Выйти")), 5000).click()
			assertTrue(device.wait(Until.hasObject(By.text("Повторить вход")), 15_000))
			assertFalse(device.hasObject(By.text("Музыка")))
			assertNull(services.store.activeAccount())
			assertEquals(count, services.store.tracks(account.id).size)
		}
	}
}
