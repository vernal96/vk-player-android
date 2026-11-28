package dev.vernal.vkplayer.video

import dev.vernal.vkplayer.ui.video.vkEmbedUrl
import org.junit.Assert.*
import org.junit.Test

class VkEmbedUrlTest {
	@Test fun normalizesVideoHostsAndLegacyLinks() {
		listOf("https://vkvideo.ru/video-12_34", "https://m.vkvideo.ru/video-12_34",
			"https://vk.ru/video-12_34?tracking=test", "https://vk.com/video?z=video-12_34%2Flist").forEach {
			assertEquals("https://vk.com/video_ext.php?oid=-12&id=34", vkEmbedUrl(it))
		}
	}
	@Test fun rejectsNonVideoAndUntrustedLinks() {
		listOf("https://vk.com/", "https://vk.com/video?z=bad", "https://vk.com.evil.test/video1_2", "http://vk.com/video1_2").forEach {
			assertNull(vkEmbedUrl(it))
		}
	}
}
