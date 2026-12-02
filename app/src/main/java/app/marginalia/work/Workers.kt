package app.marginalia.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.marginalia.App
import app.marginalia.export.Exporter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Collects the desktop inbox and refreshes all feeds every few hours while there's a network. */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try {
            App.instance.repo.checkInbox()
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
        }
        Exporter.sendQueued()
        App.instance.repo.refreshAll()
        return Result.success()
    }

    companion object {
        private const val NAME = "feed-refresh"

        fun schedule(ctx: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(ctx)
            if (!enabled) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** Saves a shared link in the background, so sharing returns to the browser at once. */
class SaveUrlWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        return try {
            App.instance.repo.saveUrl(url)
            Result.success()
        } catch (e: IllegalArgumentException) {
            Result.failure()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val KEY_URL = "url"

        fun enqueue(ctx: Context, url: String) {
            val request = OneTimeWorkRequestBuilder<SaveUrlWorker>()
                .setInputData(workDataOf(KEY_URL to url))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueue(request)
        }
    }
}
