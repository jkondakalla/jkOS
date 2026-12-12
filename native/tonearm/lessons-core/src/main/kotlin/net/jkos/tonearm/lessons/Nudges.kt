package net.jkos.tonearm.lessons

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When to tap the wrist next with "time for a lesson". The suite has no scheduler, so the watch
 * decides for itself, from the settings the person set in SylibOS (PATCH /api/settings):
 * a few times a day, inside their windows, never closer together than the gap they chose, and
 * only when there is something to do.
 *
 * Pure: the clock and the counts come in, a time (or null) comes out.
 */
data class NudgeSettings(
    val enabled: Boolean = true,
    val perDay: Int = 4,
    val minGapMinutes: Int = 90,
    /** "HH:mm" pairs, local to [timeZone]; a window may not cross midnight. */
    val windows: List<Pair<String, String>> = listOf("09:00" to "21:00"),
    val timeZone: String = "UTC",
)

object Nudges {
    /**
     * The next time to nudge after [now], or null for "not today, and nothing to do".
     * [sentToday] is how many were sent since local midnight; [lastSentAt] the last one;
     * [work] the cards waiting (due plus what new facets the day still allows).
     * The time is spread over what is left of today's windows, so four a day land
     * morning, midday, afternoon and evening rather than four in the first hour.
     */
    fun next(now: Long, settings: NudgeSettings, sentToday: Int, lastSentAt: Long?, work: Int): Long? {
        if (!settings.enabled || settings.perDay <= 0 || work <= 0) return null
        val zone = runCatching { ZoneId.of(settings.timeZone) }.getOrDefault(ZoneId.of("UTC"))
        val earliest = maxOf(now + 60_000, (lastSentAt ?: Long.MIN_VALUE / 2) + settings.minGapMinutes * 60_000L)
        // today, if any nudges are left; otherwise the first window tomorrow
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (sentToday < settings.perDay) {
            val left = settings.perDay - sentToday
            val spans = windowsOn(today, settings, zone).mapNotNull { (a, b) ->
                val start = maxOf(a, earliest)
                if (start < b) start to b else null
            }
            val total = spans.sumOf { it.second - it.first }
            if (total > 0) {
                // the first of the `left` evenly spaced points in what remains
                var offset = total / (left + 1)
                for ((a, b) in spans) {
                    if (offset <= b - a) return a + offset
                    offset -= b - a
                }
            }
        }
        val tomorrow = windowsOn(today.plusDays(1), settings, zone).firstOrNull() ?: return null
        return maxOf(tomorrow.first, earliest)
    }

    private fun windowsOn(day: LocalDate, s: NudgeSettings, zone: ZoneId): List<Pair<Long, Long>> =
        s.windows.mapNotNull { (from, to) ->
            val a = runCatching { LocalTime.parse(from) }.getOrNull() ?: return@mapNotNull null
            val b = runCatching { LocalTime.parse(to) }.getOrNull() ?: return@mapNotNull null
            if (!b.isAfter(a)) return@mapNotNull null
            ZonedDateTime.of(day, a, zone).toInstant().toEpochMilli() to ZonedDateTime.of(day, b, zone).toInstant().toEpochMilli()
        }.sortedBy { it.first }
}
