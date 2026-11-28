package dev.vernal.vkplayer.music

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicPageTest {
	private fun row(account: String = "42", id: String = "-9_3") = JSONObject()
		.put("accountId", account).put("id", id).put("title", "Название").put("artist", "Исполнитель").put("duration", 125)
	private fun page(rows: JSONArray = JSONArray().put(row()), total: Int = rows.length()) = JSONObject()
		.put("accountId", "42").put("tracks", rows).put("total", total).put("next", JSONObject.NULL)

	@Test fun keepsOrderAndMetadata() {
		val data = page(JSONArray().put(row(id = "7_6")).put(row(id = "-9_3")), 3).put("next", "2")
		val parsed = parseMusicPage(data)
		assertEquals(listOf("7_6", "-9_3"), parsed.tracks.map { it.id })
		assertEquals("2", parsed.next)
		assertEquals(125, parsed.tracks.first().durationSeconds)
		assertNull(parsed.tracks.first().artwork)
		assertEquals("vk-audio:42:7_6", parsed.tracks.first().mediaId)
	}
	@Test fun acceptsEmptyLibrary() { assertTrue(parseMusicPage(page(JSONArray())).tracks.isEmpty()) }
	@Test fun rejectsMixedAccounts() {
		assertThrows(IllegalArgumentException::class.java) { parseMusicPage(page(JSONArray().put(row("43")))) }
	}
	@Test fun rejectsInvalidIdentifiersAndDuplicateRows() {
		listOf("bad", "1_2:3", "https://example.test").forEach { id ->
			assertThrows(IllegalArgumentException::class.java) { parseMusicPage(page(JSONArray().put(row(id = id)))) }
		}
		assertThrows(IllegalArgumentException::class.java) { parseMusicPage(page(JSONArray().put(row()).put(row()))) }
	}
	@Test fun rejectsInvalidPageBounds() {
		assertThrows(IllegalArgumentException::class.java) { parseMusicPage(page(total = -1)) }
		listOf("0", "-1", "bad", "3").forEach { cursor ->
			assertThrows(IllegalArgumentException::class.java) { parseMusicPage(page(total = 3).put("next", cursor)) }
		}
	}
}
