package io.github.nanomoffet.bins

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil.ImageLoader
import coil.ImageLoaderFactory
import io.github.nanomoffet.bins.data.AppDatabase
import io.github.nanomoffet.bins.data.Repository
import io.github.nanomoffet.bins.data.Settings
import io.github.nanomoffet.bins.net.Api
import java.util.concurrent.TimeUnit

class BinsApp : Application(), ImageLoaderFactory {
    lateinit var settings: Settings
    lateinit var api: Api
    lateinit var repo: Repository

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        api = Api(settings)
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "bins.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        repo = Repository(this, db, api, settings) { SyncWorker.enqueue(this) }
        SyncWorker.schedulePeriodic(this)
    }

    // Photos load through the same HTTP client, so login credentials apply.
    override fun newImageLoader() = ImageLoader.Builder(this).okHttpClient(api.client).crossfade(true).build()
}

val Context.app get() = applicationContext as BinsApp

/** Runs sync in the background: after each edit, and every ~15 minutes. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (applicationContext.app.repo.sync()) Result.success() else Result.retry()

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
