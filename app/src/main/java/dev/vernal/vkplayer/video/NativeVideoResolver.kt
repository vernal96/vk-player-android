package dev.vernal.vkplayer.video

import android.content.Context
import dev.vernal.vkplayer.ui.video.vkEmbedUrl
import dev.vernal.vkplayer.web.StreamScan
import dev.vernal.vkplayer.web.VkWebSession
import dev.vernal.vkplayer.web.WebStream
import dev.vernal.vkplayer.web.WebStreamParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

class NativeVideoResolver(private val context: Context) {
	private val session = VkWebSession(context)
	private val script by lazy { context.assets.open("vk_media_extract.js").bufferedReader().use { it.readText() } }

	suspend fun resolve(page: String): WebStream {
		require(isTrustedVkWebsiteUrl(page))
		val urls = listOfNotNull(vkEmbedUrl(page), page).distinct()
		try {
			for (url in urls) {
				val result = try {
					session.use(url) { view ->
						repeat(120) {
							val raw = VkWebSession.evaluate(view, script)
							val scan = WebStreamParser.parse(raw, view.url.orEmpty(), view.settings.userAgentString)
							if (scan is StreamScan.Ready) return@use scan.stream.copy(pageUrl = page, positionMs = 0)
							delay(150)
						}
						null
					}
				} catch (_: IOException) { null }
				if (result != null) return result
			}
			throw IOException("VK не предоставил поток этого видео. Возможно, нужен вход в аккаунт или материал недоступен.")
		} finally {
			withContext(NonCancellable + Dispatchers.Main.immediate) { session.reset() }
		}
	}
	fun reset() = session.reset()
}
