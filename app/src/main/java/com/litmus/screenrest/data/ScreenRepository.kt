package com.litmus.screenrest.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ScreenRepository(private val context: Context) {
    private val database = ScreenDatabase(context)
    private val importer = UsageEventImporter(context)
    private val localBackup = LocalBackupManager(context)

    fun hasUsageAccess(): Boolean = importer.hasUsageAccess()

    suspend fun sync(): UsageEventImporter.ImportResult {
        val result = importer.importRecentEvents()
        withContext(Dispatchers.IO) {
            localBackup.writeIfConfigured(database.sessions())
        }
        return result
    }

    suspend fun sessions(): List<ScreenSession> = withContext(Dispatchers.IO) {
        database.sessions()
    }

    suspend fun updateStatus(id: Long, status: ReviewStatus) =
        withContext(Dispatchers.IO) {
            database.updateReviewStatus(id, status)
            localBackup.writeIfConfigured(database.sessions())
        }

    suspend fun updateStatuses(
        ids: Collection<Long>,
        status: ReviewStatus
    ): Int = withContext(Dispatchers.IO) {
        val updated = database.updateReviewStatuses(ids, status)
        if (updated > 0) {
            localBackup.writeIfConfigured(database.sessions())
        }
        updated
    }

    suspend fun diagnostics(): DiagnosticSummary = withContext(Dispatchers.IO) {
        database.diagnosticSummary()
    }

    fun lastSyncMs(): Long? = importer.lastSyncMs()

    fun lastEventMs(): Long? = importer.lastEventMs()

    fun isLocalBackupConfigured(): Boolean = localBackup.isConfigured()

    fun lastLocalBackupMs(): Long? = localBackup.lastBackupMs()

    suspend fun configureLocalBackup(uri: Uri): Int = withContext(Dispatchers.IO) {
        val sessions = database.sessions()
        localBackup.configure(uri, sessions)
        sessions.size
    }

    suspend fun restoreLocalBackup(uri: Uri): Int = withContext(Dispatchers.IO) {
        val restored = database.mergeSessions(localBackup.read(uri))
        localBackup.configure(uri, database.sessions())
        restored
    }

    suspend fun exportCsv(uri: Uri) = withContext(Dispatchers.IO) {
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneId.systemDefault())
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.appendLine("id,screen_off,screen_on,duration_ms,review_status,source")
            database.sessions().forEach { session ->
                val end = session.screenOnMs
                    ?.let { formatter.format(Instant.ofEpochMilli(it)) }
                    .orEmpty()
                val duration = session.durationMs?.toString().orEmpty()
                writer.appendLine(
                    listOf(
                        session.id.toString(),
                        formatter.format(Instant.ofEpochMilli(session.screenOffMs)),
                        end,
                        duration,
                        session.reviewStatus.name.lowercase(),
                        session.source
                    ).joinToString(",") { csvEscape(it) }
                )
            }
        } ?: error("无法创建导出文件")
    }

    suspend fun exportJson(uri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.appendLine("[")
            database.sessions().forEachIndexed { index, session ->
                if (index > 0) writer.appendLine(",")
                writer.append(
                    """  {"id":${session.id},"screenOffMs":${session.screenOffMs},"screenOnMs":${session.screenOnMs ?: "null"},"durationMs":${session.durationMs ?: "null"},"reviewStatus":"${session.reviewStatus.name.lowercase()}","source":"${jsonEscape(session.source)}"}"""
                )
            }
            writer.appendLine()
            writer.appendLine("]")
        } ?: error("无法创建导出文件")
    }

    private fun csvEscape(value: String): String =
        "\"${value.replace("\"", "\"\"")}\""

    private fun jsonEscape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
