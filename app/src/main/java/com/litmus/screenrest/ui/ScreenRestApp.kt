package com.litmus.screenrest.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.litmus.screenrest.MainUiState
import com.litmus.screenrest.MainViewModel
import com.litmus.screenrest.data.ReviewStatus
import com.litmus.screenrest.data.ScreenSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private enum class AppTab(val label: String, val shortLabel: String) {
    REVIEW("待确认", "待"),
    DAY("当日详情", "日"),
    STATS("每日明细", "图"),
    SETTINGS("设置", "设置")
}

private enum class SleepTrendKind {
    MAIN,
    NAP
}

private enum class ReviewDisplayMode {
    TIME_ORDER,
    DATE_SUMMARY
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenRestApp(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.REVIEW) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        selectedTab.label,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Surface(
                                shape = CircleShape,
                                color = if (selectedTab == tab) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .height(30.dp)
                                        .width(
                                            if (tab.shortLabel.length > 1) 44.dp else 30.dp
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        tab.shortLabel,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            AppTab.REVIEW -> ReviewScreen(
                state = state,
                onSync = viewModel::syncNow,
                onUpdateStatus = viewModel::updateStatus,
                onBatchIgnore = viewModel::ignoreSessions,
                modifier = Modifier.padding(innerPadding)
            )

            AppTab.DAY -> DayScreen(
                state = state,
                modifier = Modifier.padding(innerPadding)
            )

            AppTab.STATS -> StatsScreen(
                state = state,
                modifier = Modifier.padding(innerPadding)
            )

            AppTab.SETTINGS -> SettingsScreen(
                state = state,
                onSync = viewModel::syncNow,
                onExportCsv = viewModel::exportCsv,
                onExportJson = viewModel::exportJson,
                onConfigureBackup = viewModel::configureLocalBackup,
                onRestoreBackup = viewModel::restoreLocalBackup,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}

@Composable
private fun ReviewScreen(
    state: MainUiState,
    onSync: () -> Unit,
    onUpdateStatus: (Long, ReviewStatus) -> Unit,
    onBatchIgnore: (Collection<Long>) -> Unit,
    modifier: Modifier = Modifier
) {
    val pending = state.sessions
        .filter { it.screenOnMs != null && it.reviewStatus == ReviewStatus.PENDING }
        .sortedBy { it.screenOffMs }
    var displayMode by rememberSaveable {
        mutableStateOf(ReviewDisplayMode.TIME_ORDER)
    }
    var selectedReviewEpochDay by rememberSaveable {
        mutableLongStateOf(NO_SELECTED_REVIEW_DAY)
    }
    var filterMediumDuration by rememberSaveable { mutableStateOf(false) }
    var filterLongDuration by rememberSaveable { mutableStateOf(false) }
    var batchControlsVisible by rememberSaveable { mutableStateOf(false) }
    var showBatchDialog by rememberSaveable { mutableStateOf(false) }
    val selectedReviewDate = selectedReviewEpochDay
        .takeUnless { it == NO_SELECTED_REVIEW_DAY }
        ?.let(LocalDate::ofEpochDay)
    val pendingByDate = pending.groupBy { it.startDate() }
        .toSortedMap()
    val currentCollection = selectedReviewDate
        ?.let { date -> pendingByDate[date].orEmpty() }
        ?: pending
    val dateSummaryRoot = displayMode == ReviewDisplayMode.DATE_SUMMARY &&
        selectedReviewDate == null
    val visiblePending = if (dateSummaryRoot) {
        currentCollection
    } else {
        currentCollection.filterByDuration(
            includeMedium = filterMediumDuration,
            includeLong = filterLongDuration
        )
    }
    val currentCount = if (dateSummaryRoot) pending.size else visiblePending.size
    val batchTargetIds = visiblePending.map(ScreenSession::id)

    if (showBatchDialog) {
        BatchIgnoreDialog(
            onConfirm = {
                showBatchDialog = false
                batchControlsVisible = false
                onBatchIgnore(batchTargetIds)
            },
            onCancel = { showBatchDialog = false }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp)
    ) {
        if (!state.usageAccessGranted) {
            item {
                Column {
                    UsageAccessCard()
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        item {
            Column {
                ReviewHeaderCard(
                    title = when {
                        selectedReviewDate != null ->
                            "当日还有 $currentCount 段待确认"
                        pending.isEmpty() -> "没有待确认记录"
                        else -> "还有 $currentCount 段待确认"
                    },
                    detail = when {
                        !state.usageAccessGranted -> "授予使用情况访问权限后，应用才能读取息屏记录。"
                        selectedReviewDate != null -> "按时间顺序确认。"
                        pending.isEmpty() -> "已处理全部记录。同步会从系统历史补齐上次同步后的息屏段。"
                        displayMode == ReviewDisplayMode.DATE_SUMMARY ->
                            "按日期选择后，确认当天尚未处理的息屏记录。"
                        else -> "按时间顺序确认。同步会从系统历史补齐上次同步后的息屏段。"
                    },
                    loading = state.isLoading,
                    displayMode = displayMode,
                    selectedDate = selectedReviewDate,
                    showDurationFilters = !dateSummaryRoot,
                    filterMediumDuration = filterMediumDuration,
                    filterLongDuration = filterLongDuration,
                    batchControlsVisible = batchControlsVisible,
                    onSync = onSync,
                    onSelectTimeOrder = {
                        displayMode = ReviewDisplayMode.TIME_ORDER
                        selectedReviewEpochDay = NO_SELECTED_REVIEW_DAY
                        batchControlsVisible = false
                    },
                    onSelectDateSummary = {
                        displayMode = ReviewDisplayMode.DATE_SUMMARY
                        selectedReviewEpochDay = NO_SELECTED_REVIEW_DAY
                        batchControlsVisible = false
                    },
                    onBack = {
                        selectedReviewEpochDay = NO_SELECTED_REVIEW_DAY
                        batchControlsVisible = false
                    },
                    onToggleMediumFilter = {
                        filterMediumDuration = !filterMediumDuration
                    },
                    onToggleLongFilter = {
                        filterLongDuration = !filterLongDuration
                    },
                    onToggleBatchControls = {
                        batchControlsVisible = !batchControlsVisible
                    },
                    onShowBatchDialog = { showBatchDialog = true }
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        if (
            displayMode == ReviewDisplayMode.DATE_SUMMARY &&
            selectedReviewDate == null
        ) {
            items(
                items = pendingByDate.entries.chunked(2),
                key = { row -> row.first().key.toEpochDay() }
            ) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    row.forEach { (date, sessions) ->
                        DateSummaryCard(
                            date = date,
                            count = sessions.size,
                            onClick = {
                                selectedReviewEpochDay = date.toEpochDay()
                                batchControlsVisible = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        } else {
            items(visiblePending, key = { it.id }) { session ->
                DismissibleReviewSessionCard(
                    session = session,
                    onRest = { onUpdateStatus(session.id, ReviewStatus.REST) },
                    onIgnore = { onUpdateStatus(session.id, ReviewStatus.IGNORED) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReviewHeaderCard(
    title: String,
    detail: String,
    loading: Boolean,
    displayMode: ReviewDisplayMode,
    selectedDate: LocalDate?,
    showDurationFilters: Boolean,
    filterMediumDuration: Boolean,
    filterLongDuration: Boolean,
    batchControlsVisible: Boolean,
    onSync: () -> Unit,
    onSelectTimeOrder: () -> Unit,
    onSelectDateSummary: () -> Unit,
    onBack: () -> Unit,
    onToggleMediumFilter: () -> Unit,
    onToggleLongFilter: () -> Unit,
    onToggleBatchControls: () -> Unit,
    onShowBatchDialog: () -> Unit
) {
    Card(
        modifier = Modifier.combinedClickable(
            onClick = {},
            onDoubleClick = onToggleBatchControls
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (loading) {
                    CircularProgressIndicator(
                        Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                }
            }
            if (selectedDate != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = onSync,
                        enabled = !loading,
                        label = {
                            Text(if (loading) "同步中…" else "同步最新记录")
                        }
                    )
                    Spacer(Modifier.weight(1f))
                    AssistChip(onClick = onBack, label = { Text("返回") })
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssistChip(
                        onClick = onSync,
                        enabled = !loading,
                        label = {
                            Text(if (loading) "同步中…" else "同步最新记录")
                        }
                    )
                    FilterChip(
                        selected = displayMode == ReviewDisplayMode.TIME_ORDER,
                        onClick = onSelectTimeOrder,
                        label = { Text("按时间顺序") }
                    )
                    FilterChip(
                        selected = displayMode == ReviewDisplayMode.DATE_SUMMARY,
                        onClick = onSelectDateSummary,
                        label = { Text("按日期缩略排序") }
                    )
                }
            }
            if (showDurationFilters) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = filterMediumDuration,
                        onClick = onToggleMediumFilter,
                        label = { Text("筛选时长30min-3h段") }
                    )
                    FilterChip(
                        selected = filterLongDuration,
                        onClick = onToggleLongFilter,
                        label = { Text("筛选时长5h+段") }
                    )
                }
            }
            AnimatedVisibility(visible = batchControlsVisible) {
                OutlinedButton(
                    onClick = onShowBatchDialog,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, Color.White),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("批量删除时段")
                }
            }
        }
    }
}

@Composable
private fun BatchIgnoreDialog(
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(onDismissRequest = onCancel) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF071A2A),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "是否要将当前集合的全部息屏时长记为“忽略”",
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("确认")
                    }
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("取消")
                    }
                }
            }
        }
    }
}

@Composable
private fun DateSummaryCard(
    date: LocalDate,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        modifier = modifier.height(108.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                formatDate(date),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "${count}段息屏",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun DismissibleReviewSessionCard(
    session: ScreenSession,
    onRest: () -> Unit,
    onIgnore: () -> Unit
) {
    var visible by remember(session.id) { mutableStateOf(true) }

    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxWidth(),
        exit = slideOutHorizontally(
            animationSpec = tween(
                durationMillis = 280,
                easing = FastOutLinearInEasing
            ),
            targetOffsetX = { width -> width + width / 3 }
        ) + fadeOut(
            animationSpec = tween(durationMillis = 180)
        ) + shrinkVertically(
            animationSpec = tween(
                durationMillis = 380,
                easing = LinearOutSlowInEasing
            ),
            shrinkTowards = Alignment.Top
        )
    ) {
        Column {
            ReviewSessionCard(
                session = session,
                onRest = {
                    if (visible) {
                        visible = false
                        onRest()
                    }
                },
                onIgnore = {
                    if (visible) {
                        visible = false
                        onIgnore()
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ReviewSessionCard(
    session: ScreenSession,
    onRest: () -> Unit,
    onIgnore: () -> Unit
) {
    val date = Instant.ofEpochMilli(session.screenOffMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
    val screenOnMs = requireNotNull(session.screenOnMs)
    val endDate = Instant.ofEpochMilli(screenOnMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
    val nextDaySuffix = if (endDate > date) " （次日）" else ""
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(formatDate(date), style = MaterialTheme.typography.titleSmall)
            Text(
                "${formatTime(session.screenOffMs)}  →  " +
                    "${formatTime(screenOnMs)}$nextDaySuffix",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                "息屏时长 ${formatDuration(session.durationMs ?: 0L)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
            ) {
                OutlinedButton(onClick = onIgnore) { Text("忽略") }
                Button(onClick = onRest) { Text("计入休息") }
            }
        }
    }
}

private fun ScreenSession.startDate(): LocalDate =
    Instant.ofEpochMilli(screenOffMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()

private fun List<ScreenSession>.filterByDuration(
    includeMedium: Boolean,
    includeLong: Boolean
): List<ScreenSession> {
    if (!includeMedium && !includeLong) return this
    return filter { session ->
        val duration = session.durationMs ?: return@filter false
        (includeMedium && duration in MEDIUM_DURATION_MIN_MS..MEDIUM_DURATION_MAX_MS) ||
            (includeLong && duration >= LONG_DURATION_MIN_MS)
    }
}

private const val NO_SELECTED_REVIEW_DAY = Long.MIN_VALUE
private const val MEDIUM_DURATION_MIN_MS = 30L * 60L * 1_000L
private const val MEDIUM_DURATION_MAX_MS = 3L * 60L * 60L * 1_000L
private const val LONG_DURATION_MIN_MS = 5L * 60L * 60L * 1_000L

@Composable
private fun DayScreen(
    state: MainUiState,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    var selectedEpochDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selectedDate = LocalDate.ofEpochDay(selectedEpochDay)
    val now = System.currentTimeMillis()
    val daySessions = state.sessions
        .filter { it.overlaps(selectedDate, now) }
        .sortedBy { it.screenOffMs }
    val dailyStat = buildDailyStats(state.sessions, listOf(selectedDate)).first()
    val deviceUsageStat = buildDailyDeviceUsageStat(
        sessions = state.sessions,
        date = selectedDate,
        nowMs = now
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(onClick = { selectedEpochDay-- }) { Text("前一天") }
                Text(
                    formatDate(selectedDate),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedButton(
                    onClick = { selectedEpochDay++ },
                    enabled = selectedDate < today
                ) { Text("后一天") }
            }
        }
        item {
            Card {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("24小时息屏分布", style = MaterialTheme.typography.titleMedium)
                    DayTimeline(daySessions, selectedDate, now)
                    TimelineLegend()
                }
            }
        }
        item {
            SleepSummaryRow(dailyStat)
        }
        item {
            DeviceUsageSummaryRow(deviceUsageStat)
        }
        item {
            TimeRangeMetricCard(
                title = "除睡眠外最长亮屏时间",
                range = deviceUsageStat.longestScreenOn
            )
        }
        item {
            TimeRangeMetricCard(
                title = "除睡眠外最长息屏时间",
                range = deviceUsageStat.longestNonSleepScreenOff
            )
        }
        if (daySessions.isEmpty()) {
            item {
                EmptyCard("这一天没有已保存的息屏记录")
            }
        }
    }
}

@Composable
private fun DeviceUsageSummaryRow(stat: DailyDeviceUsageStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CompactMetricCard(
            title = "当日亮屏次数",
            value = "${stat.screenOnCount}次",
            modifier = Modifier.weight(1f)
        )
        CompactMetricCard(
            title = "当日平均亮屏时间",
            value = stat.averageScreenOnMs
                ?.let(::formatDurationSeconds)
                ?: "—",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CompactMetricCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun TimeRangeMetricCard(
    title: String,
    range: TimeRangeSummary?,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                range?.let {
                    "${formatTimeSeconds(it.startMs)}-${formatTimeSeconds(it.endMs)}"
                } ?: "暂无记录",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                range?.let { formatDurationSeconds(it.durationMs) } ?: "—",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun SleepSummaryRow(stat: DailyRestStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SleepSummaryCard(
            title = "夜间睡眠",
            startMs = stat.mainSleepOnsetMs,
            endMs = stat.mainSleepEndMs,
            durationMs = stat.mainSleepMs,
            modifier = Modifier.weight(1f)
        )
        SleepSummaryCard(
            title = "小睡",
            startMs = stat.napOnsetMs,
            endMs = stat.napEndMs,
            durationMs = stat.napMs,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SleepSummaryCard(
    title: String,
    startMs: Long?,
    endMs: Long?,
    durationMs: Long,
    modifier: Modifier = Modifier
) {
    val hasRecord = startMs != null && endMs != null && durationMs > 0L
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                if (hasRecord) {
                    "${formatHourMinute(startMs!!)}–${formatHourMinute(endMs!!)}"
                } else {
                    "暂无记录"
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1
            )
            Text(
                if (hasRecord) {
                    formatHoursOneDecimal(durationMs.toDouble())
                } else {
                    "—"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun TimelineLegend() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LegendDot(MaterialTheme.colorScheme.primary, "休息")
        LegendDot(MaterialTheme.colorScheme.tertiary, "息屏")
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(9.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun StatsScreen(state: MainUiState, modifier: Modifier = Modifier) {
    var dayCount by rememberSaveable { mutableIntStateOf(7) }
    var sleepTrendKind by rememberSaveable { mutableStateOf(SleepTrendKind.MAIN) }
    val dates = (dayCount - 1 downTo 0).map { LocalDate.now().minusDays(it.toLong()) }
    val stats = buildDailyStats(state.sessions, dates)
    val confirmedDays = stats.filter { it.totalRestMs > 0L }
    val averageRestMs = confirmedDays
        .takeIf { it.isNotEmpty() }
        ?.map { it.totalRestMs }
        ?.average()
    val chartWidth = maxOf(340, stats.size * 52).dp

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = dayCount == 7,
                    onClick = { dayCount = 7 },
                    label = { Text("最近7天") }
                )
                FilterChip(
                    selected = dayCount == 30,
                    onClick = { dayCount = 30 },
                    label = { Text("最近30天") }
                )
            }
        }
        item {
            SummaryCard(
                title = averageRestMs?.let {
                    "日均休息 ${formatHoursOneDecimal(it)}"
                } ?: "日均休息 —",
                detail = if (confirmedDays.isEmpty()) {
                    "当前范围内还没有已确认的休息日。"
                } else {
                    "仅按最近${dayCount}天中已有确认休息的${confirmedDays.size}天计算。"
                }
            )
        }
        item {
            ChartCard(title = "每日休息时长") {
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    DurationBarChart(stats, Modifier.width(chartWidth))
                }
            }
        }
        item {
            ChartCard(title = "夜间睡眠时长") {
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    NightSleepDurationBarChart(
                        stats,
                        Modifier.width(chartWidth)
                    )
                }
            }
        }
        item {
            ChartCard(title = "入睡时间趋势") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sleepTrendKind == SleepTrendKind.MAIN,
                        onClick = { sleepTrendKind = SleepTrendKind.MAIN },
                        label = { Text("主睡眠") }
                    )
                    FilterChip(
                        selected = sleepTrendKind == SleepTrendKind.NAP,
                        onClick = { sleepTrendKind = SleepTrendKind.NAP },
                        label = { Text("小睡") }
                    )
                }
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    SleepOnsetChart(
                        stats = stats,
                        showNaps = sleepTrendKind == SleepTrendKind.NAP,
                        modifier = Modifier.width(chartWidth)
                    )
                }
            }
        }
        item {
            ChartCard(title = "每日明细") {
                stats.reversed().forEachIndexed { index, stat ->
                    if (index > 0) HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(formatDate(stat.date), fontWeight = FontWeight.Medium)
                            Text(
                                stat.mainSleepOnsetMs
                                    ?.let {
                                        "主睡眠入睡时间 ${formatTimeSeconds(it)}"
                                    }
                                    ?: "主睡眠入睡时间 —",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "主睡眠${formatHoursMinutes(stat.mainSleepMs)} · " +
                                    "小睡${formatHoursMinutes(stat.napMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "睡眠时间总和",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                formatHoursMinutes(stat.totalRestMs),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    state: MainUiState,
    onSync: () -> Unit,
    onExportCsv: (Uri) -> Unit,
    onExportJson: (Uri) -> Unit,
    onConfigureBackup: (Uri) -> Unit,
    onRestoreBackup: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(onExportCsv) }
    val jsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(onExportJson) }
    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(onConfigureBackup) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onRestoreBackup) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.usageAccessGranted) {
            item { UsageAccessCard() }
        }
        item {
            SettingsCard("采集状态") {
                StatusRow(
                    "使用情况访问",
                    if (state.usageAccessGranted) "已授权" else "未授权"
                )
                StatusRow(
                    "最近同步",
                    state.lastSyncMs?.let(::formatFullTime) ?: "尚未同步"
                )
                StatusRow(
                    "最近系统事件",
                    state.lastEventMs?.let(::formatFullTime) ?: "尚未读取"
                )
                StatusRow("本次扫描", "${state.lastScannedEventCount} 个屏幕事件")
                Button(
                    onClick = onSync,
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.isLoading) "正在同步…" else "同步最新记录")
                }
            }
        }
        item {
            SettingsCard("本地备份与恢复") {
                StatusRow(
                    "自动本地备份",
                    if (state.localBackupConfigured) "已启用" else "未启用"
                )
                StatusRow(
                    "最近备份",
                    state.lastLocalBackupMs?.let(::formatFullTime) ?: "尚未备份"
                )
                Text(
                    "选择一个本地文件后，每次同步或分类都会更新它。" +
                        "备份文件不会随应用卸载删除；重装后选择同一文件即可恢复。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            backupLauncher.launch("睡眠记录本地备份.json")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("创建本地备份") }
                    OutlinedButton(
                        onClick = {
                            restoreLauncher.launch(
                                arrayOf(
                                    "application/json",
                                    "text/json",
                                    "text/plain"
                                )
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("恢复本地备份") }
                }
            }
        }
        item {
            SettingsCard("数据导出") {
                Text(
                    "导出内容包含毫秒级时间戳、时长和人工确认状态。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { csvLauncher.launch("息屏记录.csv") },
                        modifier = Modifier.weight(1f)
                    ) { Text("导出CSV") }
                    OutlinedButton(
                        onClick = { jsonLauncher.launch("息屏记录.json") },
                        modifier = Modifier.weight(1f)
                    ) { Text("导出JSON") }
                }
            }
        }
        item {
            SettingsCard("后台与联网") {
                StatusRow("定期同步", "每12小时")
                StatusRow("远程服务", "尚未配置")
                Text(
                    "当前版本不上传任何数据。后续可在不改动本地数据结构的前提下接入网络服务。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("打开系统应用设置") }
            }
        }
        item {
            Text(
                "版本 0.6.0 · 目标设备 Xiaomi 15 Pro / Android 15",
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UsageAccessCard() {
    val context = LocalContext.current
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "需要使用情况访问权限",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text("这是读取系统息屏事件的核心特殊权限。应用不会读取其他应用的具体内容。")
            Button(
                onClick = {
                    val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }
                }
            ) {
                Text("前往授权")
            }
        }
    }
}

@Composable
private fun SummaryCard(
    title: String,
    detail: String,
    loading: Boolean = false,
    buttonText: String? = null,
    onButton: (() -> Unit)? = null
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (loading) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            if (buttonText != null && onButton != null) {
                AssistChip(
                    onClick = onButton,
                    enabled = !loading,
                    label = { Text(buttonText) }
                )
            }
        }
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            modifier = Modifier.padding(start = 16.dp),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyCard(text: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Text(
            text,
            modifier = Modifier.padding(24.dp).fillMaxWidth(),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
