package dev.vernal.vkplayer.music

import dev.vernal.vkplayer.web.WebStream
import org.junit.Assert.*
import org.junit.Test

class ResolvedMusicStreamTest {
	private val track = VkTrack("42", "-9_2", "Title", "Artist", 120)
	private val stream = WebStream("https://a.vkuseraudio.net/2.mp3", "https://vk.com/audios42", "Title", "Artist", "audio/mpeg", false, 0, "test")
	@Test fun rejectsMismatchedSongAndAccount() {
		assertSame(stream, ResolvedMusicStream("42", "-9_2", stream).forTrack(track))
		assertThrows(IllegalArgumentException::class.java) { ResolvedMusicStream("42", "-9_1", stream).forTrack(track) }
		assertThrows(IllegalArgumentException::class.java) { ResolvedMusicStream("43", "-9_2", stream).forTrack(track) }
	}
}
