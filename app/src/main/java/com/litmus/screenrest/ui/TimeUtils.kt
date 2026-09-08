package com.litmus.screenrest.ui

import com.litmus.screenrest.data.ScreenSession
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
private val hourMinuteFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val timeSecondsFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dateFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)
private val fullFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
private val chartDateFormatter = DateTimeFormatter.ofPattern("MM.dd")

fun formatTime(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs)
        .atZone(ZoneId.systemDefault())
        .format(timeFormatter)

fun formatFullTime(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs)
        .atZone(ZoneId.systemDefault())
        .format(fullFormatter)

fun formatHourMinute(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs)
        .atZone(ZoneId.systemDefault())
        .format(hourMinuteFormatter)

fun formatTimeSeconds(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs)
        .atZone(ZoneId.systemDefault())
        .format(timeSecondsFormatter)

fun formatDate(date: LocalDate): String = date.format(dateFormatter)

fun formatChartDate(date: LocalDate): String = date.format(chartDateFormatter)

fun formatDuration(durationMs: Long): String {
    val safe = durationMs.coerceAtLeast(0L)
    val hours = safe / 3_600_000
    val minutes = (safe % 3_600_000) / 60_000
    val seconds = (safe % 60_000) / 1_000
    val millis = safe % 1_000
    return String.format(
        Locale.CHINA,
        "%02d:%02d:%02d.%03d",
        hours,
        minutes,
        seconds,
        millis
    )
}

fun formatHoursOneDecimal(durationMs: Double): String =
    String.format(Locale.CHINA, "%.1fh", durationMs / 3_600_000.0)

fun formatDurationSeconds(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) + 500L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.CHINA, "%02d:%02d:%02d", hours, minutes, seconds)
}

fun formatHoursMinutes(durationMs: Long): String {
    val totalMinutes = durationMs.coerceAtLeast(0L) / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return String.format(Locale.CHINA, "%02d时%02d分", hours, minutes)
}

fun dayStartMs(date: LocalDate): Long =
    date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun dayEndMs(date: LocalDate): Long = dayStartMs(date.plusDays(1))

fun ScreenSession.overlaps(date: LocalDate, nowMs: Long): Boolean {
    val start = dayStartMs(date)
    val end = dayEndMs(date)
    return screenOffMs < end && (screenOnMs ?: nowMs) > start
}

data class DailyRestStat(
    val date: LocalDate,
    val totalRestMs: Long,
    val mainSleepMs: Long,
    val napMs: Long,
    val mainSleepOnsetMs: Long?,
    val mainSleepEndMs: Long?,
    val napOnsetMs: Long?,
    val napEndMs: Long?
)

data class TimeRangeSummary(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

data class DailyDeviceUsageStat(
    val screenOnCount: Int,
    val averageScreenOnMs: Long?,
    val longestScreenOn: TimeRangeSummary?,
    val longestNonSleepScreenOff: TimeRangeSummary?
)

fun buildDailyStats(
    sessions: List<ScreenSession>,
    dates: List<LocalDate>
): List<DailyRestStat> = dates.map { date ->
    val zone = ZoneId.systemDefault()
    val windowStart = date.minusDays(1)
        .atTime(LocalTime.of(22, 0))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
    val napStart = date
        .atTime(LocalTime.of(11, 50))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
    val windowEnd = date
        .atTime(LocalTime.of(22, 0))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
    val rest = sessions.filter {
        it.reviewStatus == com.litmus.screenrest.data.ReviewStatus.REST &&
            it.screenOnMs != null &&
            it.screenOffMs >= windowStart &&
            it.screenOffMs < windowEnd
    }
    val mainSleep = rest.filter { it.screenOffMs < napStart }
    val naps = rest.filter { it.screenOffMs >= napStart }

    DailyRestStat(
        date = date,
        totalRestMs = rest.sumOf { it.durationMs ?: 0L },
        mainSleepMs = mainSleep.sumOf { it.durationMs ?: 0L },
        napMs = naps.sumOf { it.durationMs ?: 0L },
        mainSleepOnsetMs = mainSleep.minOfOrNull { it.screenOffMs },
        mainSleepEndMs = mainSleep.mapNotNull { it.screenOnMs }.maxOrNull(),
        napOnsetMs = naps.minOfOrNull { it.screenOffMs },
        napEndMs = naps.mapNotNull { it.screenOnMs }.maxOrNull()
    )
}

fun buildDailyDeviceUsageStat(
    sessions: List<ScreenSession>,
    date: LocalDate,
    nowMs: Long
): DailyDeviceUsageStat {
    val dayStart = dayStartMs(date)
    val dayEnd = dayEndMs(date)
    val effectiveEnd = minOf(dayEnd, nowMs).coerceAtLeast(dayStart)
    val sortedSessions = sessions.sortedBy { it.screenOffMs }
    val screenOffStarts = sortedSessions.map { it.screenOffMs }
    val screenOnStarts = sortedSessions
        .mapNotNull { it.screenOnMs }
        .filter { it >= dayStart && it < effectiveEnd }

    val screenOnRanges = screenOnStarts.mapNotNull { start ->
        val nextScreenOff = screenOffStarts.firstOrNull { it > start } ?: effectiveEnd
        val end = minOf(nextScreenOff, effectiveEnd)
        if (end >= start) TimeRangeSummary(start, end) else null
    }
    val averageScreenOnMs = screenOnRanges
        .takeIf { it.isNotEmpty() }
        ?.let { ranges -> ranges.sumOf { it.durationMs } / ranges.size }

    val nonSleepScreenOffRanges = sortedSessions
        .asSequence()
        .filter { it.reviewStatus != com.litmus.screenrest.data.ReviewStatus.REST }
        .mapNotNull { session ->
            val start = maxOf(session.screenOffMs, dayStart)
            val end = minOf(session.screenOnMs ?: effectiveEnd, effectiveEnd)
            if (end > start) TimeRangeSummary(start, end) else null
        }
        .toList()

    return DailyDeviceUsageStat(
        screenOnCount = screenOnStarts.size,
        averageScreenOnMs = averageScreenOnMs,
        longestScreenOn = screenOnRanges.maxByOrNull { it.durationMs },
        longestNonSleepScreenOff =
            nonSleepScreenOffRanges.maxByOrNull { it.durationMs }
    )
}
