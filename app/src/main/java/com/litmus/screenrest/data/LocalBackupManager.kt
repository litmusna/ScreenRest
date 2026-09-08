package com.litmus.screenrest.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

class LocalBackupManager(private val context: Context) {
    private val preferences = context.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun isConfigured(): Boolean = backupUri() != null

    fun lastBackupMs(): Long? =
        preferences.getLong(KEY_LAST_BACKUP_MS, 0L).takeIf { it > 0L }

    fun configure(uri: Uri, sessions: List<ScreenSession>) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        write(uri, sessions)
        preferences.edit().putString(KEY_BACKUP_URI, uri.toString()).apply()
    }

    fun writeIfConfigured(sessions: List<ScreenSession>): Boolean {
        val uri = backupUri() ?: return false
        return runCatching {
            write(uri, sessions)
            true
        }.getOrDefault(false)
    }

    fun read(uri: Uri): List<ScreenSession> {
        val text = context.contentResolver.openInputStream(uri)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("无法读取本地备份文件")
        val trimmed = text.trimStart()
        val sessionsArray = if (trimmed.startsWith("[")) {
            JSONArray(text)
        } else {
            val root = JSONObject(text)
            val schemaVersion = root.optInt("schemaVersion", 1)
            require(schemaVersion <= BACKUP_SCHEMA_VERSION) {
                "备份格式版本过新：$schemaVersion"
            }
            root.getJSONArray("sessions")
        }

        return buildList {
            for (index in 0 until sessionsArray.length()) {
                val item = sessionsArray.getJSONObject(index)
                val screenOffMs = item.getLong("screenOffMs")
                val screenOnMs = if (item.isNull("screenOnMs")) {
                    null
                } else {
                    item.getLong("screenOnMs")
                }
                require(screenOffMs > 0L) { "备份中存在无效息屏时间" }
                require(screenOnMs == null || screenOnMs >= screenOffMs) {
                    "备份中存在结束时间早于开始时间的记录"
                }
                val status = ReviewStatus.valueOf(
                    item.optString("reviewStatus", "pending").uppercase()
                )
                add(
                    ScreenSession(
                        id = 0L,
                        screenOffMs = screenOffMs,
                        screenOnMs = screenOnMs,
                        reviewStatus = status,
                        source = item.optString("source", "local_backup")
                    )
                )
            }
        }
    }

    private fun write(uri: Uri, sessions: List<ScreenSession>) {
        val root = JSONObject().apply {
            put("schemaVersion", BACKUP_SCHEMA_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("packageName", context.packageName)
            put(
                "sessions",
                JSONArray().apply {
                    sessions.forEach { session ->
                        put(
                            JSONObject().apply {
                                put("screenOffMs", session.screenOffMs)
                                put(
                                    "screenOnMs",
                                    session.screenOnMs ?: JSONObject.NULL
                                )
                                put(
                                    "reviewStatus",
                                    session.reviewStatus.name.lowercase()
                                )
                                put("source", session.source)
                            }
                        )
                    }
                }
            )
        }

        context.contentResolver.openOutputStream(uri, "wt")
            ?.bufferedWriter(Charsets.UTF_8)
            ?.use { writer -> writer.write(root.toString(2)) }
            ?: error("无法写入本地备份文件")
        preferences.edit()
            .putLong(KEY_LAST_BACKUP_MS, System.currentTimeMillis())
            .apply()
    }

    private fun backupUri(): Uri? = preferences
        .getString(KEY_BACKUP_URI, null)
        ?.let(Uri::parse)

    companion object {
        private const val BACKUP_SCHEMA_VERSION = 1
        private const val PREFERENCES_NAME = "screen_rest_local_backup"
        private const val KEY_BACKUP_URI = "backup_uri"
        private const val KEY_LAST_BACKUP_MS = "last_backup_ms"
    }
}
