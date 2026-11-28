package dev.vernal.vkplayer.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull

import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import dev.vernal.vkplayer.MainActivity
import dev.vernal.vkplayer.auth.VkAccount
import dev.vernal.vkplayer.music.*
import dev.vernal.vkplayer.playerServices
import dev.vernal.vkplayer.ui.theme.ThemeMode
import dev.vernal.vkplayer.ui.video.VideoSearchViewModel
import dev.vernal.vkplayer.video.VkWebVideo
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Run this class in a fresh instrumentation process, with a signed-out test installation. */
@UnstableApi
class Release09UiTest {
	@Test fun musicScrollPlaylistsThemeAndCleanup() {
		val instrumentation = InstrumentationRegistry.getInstrumentation()
		val context = instrumentation.targetContext
		val device = UiDevice.getInstance(instrumentation)
		val account = "990000000001"
		val tracks = (1..120).map { VkTrack(account, "-9_$it", "Тестовый трек %03d".format(it), "Исполнитель", 120) }
		val playlist = VkPlaylist(account, "-88", "7", "Сохранённый плейлист", 120)
		MusicLibraryStore(context).use { store ->
			check(store.activeAccount() in setOf(null, account)) { "UI fixture requires a signed-out installation" }
			store.saveAccount(VkAccount(account, "Тестовый пользовательПодтверждённый аккаунт"))
			store.replace(account, tracks)
			store.replacePlaylists(account, listOf(playlist))
			store.replace(account, tracks.reversed(), playlist.key)
		}
		device.wakeUp(); device.pressMenu()
		val activity = ActivityScenario.launch(MainActivity::class.java)
		fun find(selector: BySelector): UiObject2 = requireNotNull(device.wait(Until.findObject(selector), 15_000)) { "Missing UI: $selector" }
		fun expandMiniPlayer() {
			find(By.descStartsWith("Развернуть плеер:")).click()
			find(By.text("Сейчас играет"))
			assertTrue("The music tab must stay selected in the player", find(By.text("Музыка")).parent?.isSelected == true)
		}
		fun trackSnapshot(): List<Pair<String, Int>> {
			var positions = emptyList<Pair<String, Int>>()
			fun composeRoot(view: View): ViewRootForTest? = when (view) {
				is ViewRootForTest -> view
				is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { composeRoot(view.getChildAt(it)) }
				else -> null
			}
			activity.onActivity {
				val root = requireNotNull(composeRoot(it.window.decorView))
				positions = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).mapNotNull { node ->
					val title = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
					if (title == null || !title.startsWith("Тестовый трек") || node.boundsInWindow.height < 20)
						return@mapNotNull null
					title to node.positionInWindow.y.toInt()
				}.sortedBy { it.second }.distinctBy { it.first }
			}
			return positions
		}
		fun visibleTracks(): List<Pair<String, Int>> {
			var previous = emptyList<Pair<String, Int>>()
			var unchanged = 0
			repeat(15) {
				val latest = trackSnapshot()
				unchanged = if (latest.size >= 2 && latest == previous) unchanged + 1 else 0
				if (unchanged >= 2) return latest
				previous = latest
				Thread.sleep(250)
			}
			error("Track list did not stop scrolling")
		}
		try {
			find(By.text("Треки"))
			assertFalse(device.hasObject(By.text("VK Player")))
			find(By.clazz("android.widget.EditText")).text = "Тестовый"
			activity.onActivity { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
			device.waitForIdle()
			assertTrue(device.hasObject(By.text("Скачать все")))
			assertTrue(find(By.text("Скачать все")).visibleBounds.left > find(By.text("Скачанные")).visibleBounds.right)
			repeat(4) { find(By.scrollable(true)).scroll(Direction.DOWN, .7f) }
			device.waitForIdle()
			val before = visibleTracks()
			val anchor = before[1]
			val tapX = device.displayWidth / 2
			device.click(tapX, anchor.second + 15)
			find(By.descStartsWith("Развернуть плеер:"))
			assertFalse(device.hasObject(By.text("Сейчас играет")))
			assertEquals("Track start must preserve the visible rows", before.first(), visibleTracks().first())
			expandMiniPlayer()
			assertFalse(device.hasObject(By.textStartsWith("Можно свернуть приложение")))
			find(By.desc("Свернуть плеер")).click()
			device.waitForIdle()
			val after = visibleTracks()
			fun assertPosition(message: String, previous: List<Pair<String, Int>>, current: List<Pair<String, Int>>) {
				val previousBounds = previous.toMap()
				val overlap = current.filter { it.first in previousBounds }
				assertTrue("$message. Visible rows changed from $previous to $current", overlap.isNotEmpty())
				for ((title, top) in overlap) assertEquals("$message ($title)", previousBounds[title], top)
			}
			assertPosition("Opening a track must preserve the list offset", before, after)
			assertEquals("Тестовый", find(By.clazz("android.widget.EditText")).text)
			activity.recreate()
			find(By.text("Треки")); device.waitForIdle()
			assertPosition("Rotation/recreation must restore the visible list", after, visibleTracks())
			find(By.text("Плейлисты")).click(); find(By.text(playlist.title)).click()
			find(By.text(tracks.last().title))
			find(By.text("Скачать все"))
			find(By.desc("К плейлистам")).click()
			find(By.text(playlist.title))
			find(By.text("Аккаунт")).click()
			find(By.text("Тестовый пользователь"))
			assertFalse(device.hasObject(By.textContains("Подтвержд")))
			fun systemNight(value: String) {
				instrumentation.uiAutomation.executeShellCommand("cmd uimode night $value").use { descriptor ->
					java.io.FileInputStream(descriptor.fileDescriptor).readBytes()
				}
				device.waitForIdle()
			}
			fun checkTextColor(dark: Boolean) {
				val rect = find(By.text("Тема")).visibleBounds
				val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
				var darkPixels = 0
				var lightPixels = 0
				for (y in rect.top until rect.bottom) for (x in rect.left until rect.right) {
					val pixel = bitmap.getPixel(x, y)
					val lightness = (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)) / 3
					if (lightness < 90) darkPixels++
					if (lightness > 170) lightPixels++
				}
				assertTrue("Theme heading needs both background and visible text", darkPixels > 20 && lightPixels > 20)
				assertEquals("Theme heading background", dark, darkPixels > lightPixels)
			}
			try {
				for (systemDark in listOf(false, true)) {
					systemNight(if (systemDark) "yes" else "no")
					for (mode in listOf(ThemeMode.SYSTEM, ThemeMode.DARK, ThemeMode.LIGHT)) {
						find(By.text(mode.label)).click()
						device.waitForIdle()
						Thread.sleep(300)
						checkTextColor(mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && systemDark))
					}
					activity.recreate()
					find(By.text("Светлая"))
					activity.onActivity { assertEquals(ThemeMode.LIGHT, it.playerServices.settings.theme.value) }
					checkTextColor(false)
				}
			} finally { systemNight("no") }
			find(By.text("Как в системе")).click()
			UiScrollable(UiSelector().scrollable(true)).scrollIntoView(UiSelector().text("Удалить скачанную музыку"))
			find(By.text("Удалить скачанную музыку")).click()
			find(By.textContains("всех аккаунтов"))
			find(By.text("Отмена")).click()
			find(By.text("Удалить скачанную музыку")).click(); find(By.text("Удалить")).click()
			find(By.text("Скачанная музыка удалена."))
			find(By.text("Музыка")).click(); find(By.text("Треки")).click()
			assertPosition("Cleanup must preserve the list", after, visibleTracks())
			device.waitForIdle(); Thread.sleep(500)
			device.takeScreenshot(File(context.cacheDir, "09-music.png"))
			activity.onActivity {
				androidx.lifecycle.ViewModelProvider(it)[VideoSearchViewModel::class.java].state.items.value = listOf(
					VkWebVideo("https://vk.com/video-1_1", "Пример видео с длинным названием для проверки нового списка", null, "12:34", "2 дня назад"),
					VkWebVideo("https://vk.com/video-1_2", "Второе видео", null, "5:10", "неделю назад"),
					VkWebVideo("https://vk.com/clip-1_3", "Первый клип", null, "0:22", "вчера",
						dev.vernal.vkplayer.video.VideoKind.CLIP))
			}
			find(By.text("Видео")).click()
			find(By.descStartsWith("Смотреть видео:"))
			find(By.descStartsWith("Смотреть клип:"))
			assertFalse(device.hasObject(By.desc("Смотреть")))
			device.waitForIdle(); Thread.sleep(500)
			device.takeScreenshot(File(context.cacheDir, "09-video.png"))
			find(By.text("Музыка")).click(); find(By.text("Скачанные")).click()
			find(By.text("Скачанных треков по этому запросу пока нет."))
			expandMiniPlayer()
			find(By.desc("Свернуть плеер")).click()
			find(By.text("Скачанных треков по этому запросу пока нет."))
			assertEquals("Тестовый", find(By.clazz("android.widget.EditText")).text)
		} finally {
			instrumentation.runOnMainSync { context.playerServices.logout(); context.playerServices.settings.setTheme(ThemeMode.SYSTEM) }
			activity.close()
			MusicLibraryStore(context).use { store ->
				for (table in listOf("tracks", "collection_tracks", "playlists", "download_queue")) store.writableDatabase.delete(table, "account=?", arrayOf(account))
				store.writableDatabase.delete("accounts", "id=?", arrayOf(account))
			}
		}
	}
}
