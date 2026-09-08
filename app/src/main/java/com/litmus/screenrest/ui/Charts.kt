package com.litmus.screenrest.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

@Composable
fun DurationBarChart(stats: List<DailyRestStat>, modifier: Modifier = Modifier) {
    SleepDurationBarChart(
        stats = stats,
        valueOf = { it.totalRestMs },
        modifier = modifier
    )
}

@Composable
fun NightSleepDurationBarChart(
    stats: List<DailyRestStat>,
    modifier: Modifier = Modifier
) {
    SleepDurationBarChart(
        stats = stats,
        valueOf = { it.mainSleepMs },
        modifier = modifier
    )
}

@Composable
private fun SleepDurationBarChart(
    stats: List<DailyRestStat>,
    valueOf: (DailyRestStat) -> Long,
    modifier: Modifier = Modifier
) {
    val maxValue = maxOf(stats.maxOfOrNull(valueOf) ?: 0L, 8 * 3_600_000L)
    val barColor = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Bottom
    ) {
        stats.forEach { stat ->
            val value = valueOf(stat)
            val fraction = (value.toFloat() / maxValue).coerceIn(0f, 1f)
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (value == 0L) "—"
                    else "${(value / 3_600_000f * 10).roundToInt() / 10f}h",
                    style = MaterialTheme.typography.labelSmall
                )
                Box(
                    modifier = Modifier
                        .height(138.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .fillMaxHeight(fraction.coerceAtLeast(0.015f))
                            .background(barColor, RoundedCornerShape(8.dp))
                    )
                }
                Text(
                    text = formatChartDate(stat.date),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
fun SleepOnsetChart(
    stats: List<DailyRestStat>,
    showNaps: Boolean,
    modifier: Modifier = Modifier
) {
    val points = stats.mapIndexedNotNull { index, stat ->
        val onset = if (showNaps) stat.napOnsetMs else stat.mainSleepOnsetMs
        onset?.let { timestamp ->
            val time = Instant.ofEpochMilli(timestamp)
                .atZone(ZoneId.systemDefault())
                .toLocalTime()
            var hour = time.hour + time.minute / 60f + time.second / 3600f
            if (!showNaps && hour < 12f) hour += 24f
            Triple(index, hour, timestamp)
        }
    }
    val lineColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val labelColor = MaterialTheme.colorScheme.onSurface
    val labelTextSize = with(LocalDensity.current) { 10.sp.toPx() }
    val labelPaint = remember(labelColor, labelTextSize) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor.toArgb()
            textSize = labelTextSize
            textAlign = Paint.Align.CENTER
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                val minHour = if (showNaps) 11.5f else 21.75f
                val maxHour = if (showNaps) 22.25f else 36.25f
                val plotTop = 24.dp.toPx()
                val plotBottom = size.height - 6.dp.toPx()
                val xFor: (Int) -> Float = { index ->
                    if (stats.size <= 1) size.width / 2f
                    else size.width * index / (stats.size - 1).toFloat()
                }
                val yFor: (Float) -> Float = { hour ->
                    plotTop + (plotBottom - plotTop) *
                        ((hour - minHour) / (maxHour - minHour)).coerceIn(0f, 1f)
                }
                val gridHours = if (showNaps) {
                    listOf(12f, 15f, 18f, 21f)
                } else {
                    listOf(22f, 24f, 30f, 36f)
                }
                gridHours.forEach { hour ->
                    val y = yFor(hour)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }
                points.zipWithNext().forEach { (a, b) ->
                    drawLine(
                        color = lineColor,
                        start = Offset(xFor(a.first), yFor(a.second)),
                        end = Offset(xFor(b.first), yFor(b.second)),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                points.forEach { (index, hour, timestamp) ->
                    val x = xFor(index)
                    val y = yFor(hour)
                    drawCircle(
                        color = lineColor,
                        radius = 5.dp.toPx(),
                        center = Offset(x, y)
                    )
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            formatHourMinute(timestamp),
                            x,
                            y - 8.dp.toPx(),
                            labelPaint
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            stats.forEach {
                Text(formatChartDate(it.date), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (points.isEmpty()) {
            Text(
                if (showNaps) {
                    "确认小睡记录后显示入睡时间趋势"
                } else {
                    "确认主睡眠记录后显示入睡时间趋势"
                },
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun DayTimeline(
    sessions: List<com.litmus.screenrest.data.ScreenSession>,
    date: java.time.LocalDate,
    nowMs: Long,
    modifier: Modifier = Modifier
) {
    val dayStart = dayStartMs(date)
    val dayEnd = dayEndMs(date)
    val dayLength = (dayEnd - dayStart).toFloat()
    val restColor = MaterialTheme.colorScheme.primary
    val screenOffColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            drawRoundRect(
                color = trackColor,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
            )
            sessions.forEach { session ->
                val start = session.screenOffMs.coerceAtLeast(dayStart)
                val end = (session.screenOnMs ?: nowMs).coerceAtMost(dayEnd)
                if (end > start) {
                    val left = size.width * (start - dayStart) / dayLength
                    val right = size.width * (end - dayStart) / dayLength
                    val color = when (session.reviewStatus) {
                        com.litmus.screenrest.data.ReviewStatus.REST -> restColor
                        com.litmus.screenrest.data.ReviewStatus.IGNORED,
                        com.litmus.screenrest.data.ReviewStatus.PENDING -> screenOffColor
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, 0f),
                        size = androidx.compose.ui.geometry.Size(
                            (right - left).coerceAtLeast(2.dp.toPx()),
                            size.height
                        ),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx())
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "24").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
