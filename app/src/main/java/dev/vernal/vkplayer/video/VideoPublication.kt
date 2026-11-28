package dev.vernal.vkplayer.video

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru-RU"))

internal fun formatVideoPublication(publishedAt: Instant, now: Instant, zone: ZoneId): String {
	val age = Duration.between(publishedAt, now)
	if (age.isNegative || age.toDays() >= 7) return dateFormat.format(publishedAt.atZone(zone))
	return when {
		age.toDays() >= 1 -> relativeTime(age.toDays(), "день", "дня", "дней")
		age.toHours() >= 1 -> relativeTime(age.toHours(), "час", "часа", "часов")
		age.toMinutes() > 1 -> relativeTime(age.toMinutes(), "минуту", "минуты", "минут")
		age.toMinutes() == 1L -> "минуту назад"
		else -> "только что"
	}
}

private fun relativeTime(count: Long, one: String, few: String, many: String): String {
	val unit = when {
		count % 100 in 11..14 -> many
		count % 10 == 1L -> one
		count % 10 in 2..4 -> few
		else -> many
	}
	return "$count $unit назад"
}
