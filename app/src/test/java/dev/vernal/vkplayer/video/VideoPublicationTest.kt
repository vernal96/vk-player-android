package dev.vernal.vkplayer.video

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoPublicationTest {
	private val now = Instant.parse("2026-11-19T22:30:00Z")
	private val zone = ZoneId.of("Europe/Moscow")

	@Test fun relativeTimeUsesCompleteUnitsAndRussianEndings() {
		val cases = mapOf(
			0L to "только что", 59L to "только что", 60L to "минуту назад",
			120L to "2 минуты назад", 300L to "5 минут назад",
			660L to "11 минут назад", 1260L to "21 минуту назад",
			1440L to "24 минуты назад", 3599L to "59 минут назад",
			3600L to "1 час назад", 7200L to "2 часа назад",
			39600L to "11 часов назад", 75600L to "21 час назад",
			86399L to "23 часа назад", 86400L to "1 день назад",
			259200L to "3 дня назад", 604799L to "6 дней назад",
		)
		for ((seconds, label) in cases)
			assertEquals(label, formatVideoPublication(now.minusSeconds(seconds), now, zone))
	}

	@Test fun weekBoundaryAndFutureUseCalendarDateInDeviceZone() {
		assertEquals("13 нояб. 2026", formatVideoPublication(now.minusSeconds(604800), now, zone))
		assertEquals("20 нояб. 2026", formatVideoPublication(now.plusSeconds(60), now, zone))
	}
}
