package com.litmus.screenrest.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class UsageEventImporter(private val context: Context) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val database = ScreenDatabase(context)

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    suspend fun importRecentEvents(): ImportResult = withContext(Dispatchers.IO) {
        if (!hasUsageAccess()) {
            return@withContext ImportResult(permissionGranted = false)
        }

        val now = System.currentTimeMillis()
        val lastEvent = preferences.getLong(KEY_LAST_EVENT_MS, 0L)
        val begin = if (lastEvent == 0L) {
            now - TimeUnit.DAYS.toMillis(INITIAL_LOOKBACK_DAYS)
        } else {
            (lastEvent - OVERLAP_MS).coerceAtLeast(now - TimeUnit.DAYS.toMillis(4))
        }

        val usageStatsManager = context.getSystemService(UsageStatsManager::class.java)
        val events = usageStatsManager.queryEvents(begin, now)
        val event = UsageEvents.Event()
        var imported = 0
        var newestEvent = lastEvent

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    database.processScreenOff(event.timeStamp)
                    imported++
                    newestEvent = maxOf(newestEvent, event.timeStamp)
                }

                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    database.processScreenOn(event.timeStamp)
                    imported++
                    newestEvent = maxOf(newestEvent, event.timeStamp)
                }
            }
        }

        preferences.edit()
            .putLong(KEY_LAST_SYNC_MS, now)
            .putLong(KEY_LAST_EVENT_MS, newestEvent)
            .apply()

        ImportResult(
            permissionGranted = true,
            scannedEvents = imported,
            lastSyncMs = now,
            lastEventMs = newestEvent.takeIf { it > 0L }
        )
    }

    fun lastSyncMs(): Long? =
        preferences.getLong(KEY_LAST_SYNC_MS, 0L).takeIf { it > 0L }

    fun lastEventMs(): Long? =
        preferences.getLong(KEY_LAST_EVENT_MS, 0L).takeIf { it > 0L }

    data class ImportResult(
        val permissionGranted: Boolean,
        val scannedEvents: Int = 0,
        val lastSyncMs: Long? = null,
        val lastEventMs: Long? = null
    )

    companion object {
        private const val PREFERENCES_NAME = "screen_rest_sync"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
        private const val KEY_LAST_EVENT_MS = "last_event_ms"
        private const val INITIAL_LOOKBACK_DAYS = 3L
        private val OVERLAP_MS = TimeUnit.MINUTES.toMillis(5)
    }
}
