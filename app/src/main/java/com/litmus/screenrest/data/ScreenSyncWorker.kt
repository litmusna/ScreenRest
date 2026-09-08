package com.litmus.screenrest.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class ScreenSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = try {
        ScreenRepository(applicationContext).sync()
        Result.success()
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "screen-event-sync"
    }
}
