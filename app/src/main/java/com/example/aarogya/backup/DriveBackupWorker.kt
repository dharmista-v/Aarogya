package com.example.aarogya.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.aarogya.AarogyaApp
import java.util.concurrent.TimeUnit

/** Daily automatic backup while the battery isn't low. Drive uploads the file on its own schedule. */
class DriveBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val backup = (applicationContext as AarogyaApp).driveBackup
        if (backup.state.value.target == null) return Result.success()
        if (backup.backup()) return Result.success()
        // Lost access to the file: retrying won't help until it's chosen again in Settings.
        return if (backup.state.value.target == null || runAttemptCount >= 3) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK = "drive-backup"

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork(WORK); return }
            val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiresBatteryNotLow(true).build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
