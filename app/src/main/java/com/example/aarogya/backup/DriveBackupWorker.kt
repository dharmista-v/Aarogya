package com.example.aarogya.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.aarogya.AarogyaApp
import java.util.concurrent.TimeUnit

/** Daily automatic backup, on an unmetered network with the battery not low. */
class DriveBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val backup = (applicationContext as AarogyaApp).driveBackup
        if (!backup.state.value.connected) return Result.success()
        if (backup.backup()) return Result.success()
        // Consent lapsed: retrying won't help until the user signs in again from Settings.
        return if (backup.state.value.needsSignIn || runAttemptCount >= 3) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK = "drive-backup"

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork(WORK); return }
            val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
