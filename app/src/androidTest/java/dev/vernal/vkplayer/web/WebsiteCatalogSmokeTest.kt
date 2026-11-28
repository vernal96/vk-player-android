package dev.vernal.vkplayer.web

import androidx.test.platform.app.InstrumentationRegistry
import dev.vernal.vkplayer.video.VideoKind
import dev.vernal.vkplayer.video.VideoSort
import dev.vernal.vkplayer.video.VkVideoSearchCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class WebsiteCatalogSmokeTest {
	@Test fun vkVideoReturnsClipsOnFirstPageAndContinuesOnlyVideos() = runBlocking {
		assumeTrue(InstrumentationRegistry.getArguments().getString("liveCatalog") == "true")
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val client = VkWebsiteClient(context)
		try {
			val catalog = VkVideoSearchCatalog(client)
			val account = "990000000001"
			val page = catalog.search(account, "коты", VideoSort.NEWEST)
			assertTrue(page.items.any { it.kind == VideoKind.VIDEO && it.publishedAt != null })
			assertTrue(page.items.any { it.kind == VideoKind.CLIP })
			val videos = catalog.next(account, requireNotNull(page.videos))
			assertTrue(videos.items.any { it.kind == VideoKind.VIDEO })
			assertTrue(videos.items.all { it.kind == VideoKind.VIDEO })
		} finally {
			withContext(Dispatchers.Main.immediate) { client.reset() }
		}
	}
}
