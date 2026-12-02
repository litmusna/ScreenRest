package com.litmus.screenrest

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.litmus.screenrest.data.DiagnosticSummary
import com.litmus.screenrest.data.ReviewStatus
import com.litmus.screenrest.data.ScreenRepository
import com.litmus.screenrest.data.ScreenSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MainUiState(
    val usageAccessGranted: Boolean = false,
    val isLoading: Boolean = true,
    val sessions: List<ScreenSession> = emptyList(),
    val diagnostics: DiagnosticSummary = DiagnosticSummary(),
    val lastSyncMs: Long? = null,
    val lastEventMs: Long? = null,
    val localBackupConfigured: Boolean = false,
    val lastLocalBackupMs: Long? = null,
    val lastScannedEventCount: Int = 0,
    val message: String? = null,
    val error: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ScreenRepository(application)
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    private var refreshJob: Job? = null

    init {
        refresh(syncFirst = true)
    }

    fun refresh(syncFirst: Boolean, announceCompletion: Boolean = false) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    usageAccessGranted = repository.hasUsageAccess(),
                    error = null
                )
            }
            try {
                var scanned = _uiState.value.lastScannedEventCount
                val previousTotal = if (announceCompletion) {
                    repository.diagnostics().total
                } else {
                    0
                }
                if (syncFirst && repository.hasUsageAccess()) {
                    scanned = repository.sync().scannedEvents
                }
                reload(scanned)
                if (announceCompletion) {
                    val added = (_uiState.value.diagnostics.total - previousTotal)
                        .coerceAtLeast(0)
                    showMessage(
                        if (added > 0) {
                            "同步完成：新增 $added 段息屏记录"
                        } else {
                            "同步完成：没有新的息屏记录"
                        }
                    )
                }
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        usageAccessGranted = repository.hasUsageAccess(),
                        error = error.message ?: "同步失败"
                    )
                }
            }
        }
    }

    fun syncNow() {
        refresh(syncFirst = true, announceCompletion = true)
    }

    fun updateStatus(sessionId: Long, status: ReviewStatus) {
        viewModelScope.launch {
            repository.updateStatus(sessionId, status)
            delay(REVIEW_CARD_EXIT_MS)
            reload(_uiState.value.lastScannedEventCount)
        }
    }

    fun ignoreSessions(sessionIds: Collection<Long>) {
        if (sessionIds.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.updateStatuses(sessionIds, ReviewStatus.IGNORED)
            }.onSuccess { updated ->
                reload(_uiState.value.lastScannedEventCount)
                showMessage("已忽略 $updated 段息屏记录")
            }.onFailure { error ->
                showMessage("批量忽略失败：${error.message}")
            }
        }
    }

    fun exportCsv(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.exportCsv(uri) }
                .onSuccess { showMessage("CSV已导出") }
                .onFailure { showMessage("导出失败：${it.message}") }
        }
    }

    fun exportJson(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.exportJson(uri) }
                .onSuccess { showMessage("JSON已导出") }
                .onFailure { showMessage("导出失败：${it.message}") }
        }
    }

    fun configureLocalBackup(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.configureLocalBackup(uri) }
                .onSuccess { count ->
                    reload(_uiState.value.lastScannedEventCount)
                    showMessage("本地备份已启用：已保存 $count 段记录")
                }
                .onFailure { showMessage("创建本地备份失败：${it.message}") }
        }
    }

    fun restoreLocalBackup(uri: Uri) {
        viewModelScope.launch {
            runCatching { repository.restoreLocalBackup(uri) }
                .onSuccess { count ->
                    reload(_uiState.value.lastScannedEventCount)
                    showMessage("本地备份恢复完成：已合并 $count 段记录")
                }
                .onFailure { showMessage("恢复本地备份失败：${it.message}") }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private suspend fun reload(scanned: Int) {
        _uiState.update {
            it.copy(
                usageAccessGranted = repository.hasUsageAccess(),
                isLoading = false,
                sessions = repository.sessions(),
                diagnostics = repository.diagnostics(),
                lastSyncMs = repository.lastSyncMs(),
                lastEventMs = repository.lastEventMs(),
                localBackupConfigured = repository.isLocalBackupConfigured(),
                lastLocalBackupMs = repository.lastLocalBackupMs(),
                lastScannedEventCount = scanned,
                error = null
            )
        }
    }

    private fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    companion object {
        private const val REVIEW_CARD_EXIT_MS = 420L
    }
}
