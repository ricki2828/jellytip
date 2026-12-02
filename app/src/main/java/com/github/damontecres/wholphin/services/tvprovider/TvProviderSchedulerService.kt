package com.github.damontecres.wholphin.services.tvprovider

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.util.ExceptionHandler
import dagger.hilt.android.qualifiers.ActivityContext
import dagger.hilt.android.scopes.ActivityScoped
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Schedules the [TvProviderWorker] to update the OS resume watching row
 */
@ActivityScoped
class TvProviderSchedulerService
    @Inject
    constructor(
        @param:ActivityContext private val context: Context,
        private val serverRepository: ServerRepository,
        private val workManager: WorkManager,
    ) {
        private val activity = (context as AppCompatActivity)

        private val supportsTvProvider =
            // TODO <=25 has limited support
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

        init {
            // Jellytip: the launcher rows are for a signed-in adult only. A kids profile clears them at once (not at the next
            // hourly run); signing out clears them too, but only after a user was seen (the null at a cold start is not a sign-out)
            var hadUser = false
            var lastUserId: String? = null
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids.rulesFlow.collectLatestIn(activity.lifecycleScope) { rules ->
                if (rules == com.github.damontecres.wholphin.jellytip.kids.KidsRules.Kids) {
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.clearAll(context)
                }
            }
            serverRepository.current.collectLatestIn(activity.lifecycleScope) { user ->
                val id = user?.user?.id?.toString()
                if (user != null) hadUser = true
                // Signed out, or a different profile (adult to adult too): the previous person's rows (Tonight included) go first
                if ((user == null && hadUser) || (id != null && lastUserId != null && id != lastUserId)) {
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.clearAll(context)
                }
                if (id != null) lastUserId = id
                workManager.cancelUniqueWork(TvProviderWorker.WORK_NAME)
                if (supportsTvProvider) {
                    if (user != null) {
                        // Schedule a new worker whenever the user changes
                        activity.lifecycleScope.launchIO(ExceptionHandler()) {
                            Timber.i("Scheduling TvProviderWorker for ${user.user}")
                            workManager
                                .enqueueUniquePeriodicWork(
                                    uniqueWorkName = TvProviderWorker.WORK_NAME,
                                    existingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE,
                                    request =
                                        PeriodicWorkRequestBuilder<TvProviderWorker>(
                                            repeatInterval = 1.hours.toJavaDuration(),
                                        ).setBackoffCriteria(
                                            BackoffPolicy.LINEAR,
                                            15.minutes.toJavaDuration(),
                                        ).setInputData(
                                            workDataOf(
                                                TvProviderWorker.PARAM_USER_ID to user.user.id.toString(),
                                                TvProviderWorker.PARAM_SERVER_ID to user.server.id.toString(),
                                            ),
                                        ).setInitialDelay(60.seconds.toJavaDuration())
                                            .build(),
                                ).await()
                        }
                    }
                }
            }
        }

        /**
         * Run the [TvProviderWorker] as a one-off instead of scheduled
         */
        fun launchOneTimeRefresh() {
            if (supportsTvProvider) {
                activity.lifecycleScope.launchIO(ExceptionHandler()) {
                    serverRepository.current.value?.let { user ->
                        Timber.i("Scheduling on-time TvProviderWorker for ${user.user}")
                        workManager.enqueue(
                            OneTimeWorkRequestBuilder<TvProviderWorker>()
                                .setInputData(
                                    workDataOf(
                                        TvProviderWorker.PARAM_USER_ID to user.user.id.toString(),
                                        TvProviderWorker.PARAM_SERVER_ID to user.server.id.toString(),
                                    ),
                                ).build(),
                        )
                    }
                }
            }
        }
    }
