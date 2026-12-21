package com.torve.android.epg

import android.content.Context
import com.torve.data.auth.UserIdProvider
import com.torve.data.profile.FamilyControls
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.presentation.channels.AndroidLiveMaintenance
import com.torve.presentation.channels.ChannelsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.torve.android.background.BackgroundWork
import com.torve.data.auth.AuthClient
import com.torve.domain.diagnostics.DiagnosticsRedactor
import com.torve.domain.repository.ChannelRepository
import org.koin.java.KoinJavaComponent.getKoin
import java.util.concurrent.TimeUnit
import com.torve.presentation.settings.OptionalAppFeature
import com.torve.presentation.settings.isAppFeatureEnabled

class EpgWarmupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val featurePrefs: com.torve.domain.repository.PreferencesRepository = getKoin().get()
            if (!featurePrefs.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return Result.success()
            val authClient: AuthClient = getKoin().get()
            if (authClient.getAuthenticatedUser() == null) {
                return Result.success()
            }
            if (!featurePrefs.isAppFeatureEnabled(OptionalAppFeature.CHANNELS)) return Result.success()
            if (!inputData.getBoolean(KEY_IMMEDIATE_REFRESH, false)) {
                return maintainLiveSources()
            }
            val blockNavigation = inputData.getBoolean(
                BackgroundWork.KEY_BLOCK_NAVIGATION,
                true,
            )

            val channelRepository: ChannelRepository = getKoin().get()
            val playlists = channelRepository.getPlaylists()
                .filter { it.hasEpgSource }
            android.util.Log.i("EpgWarmupWorker", "start playlists=${playlists.size}")
            if (playlists.isEmpty()) return Result.success()

            playlists.forEachIndexed { index, playlist ->
                publishProgress(
                    label = "Refreshing guide data",
                    progress = index.toFloat() / playlists.size.toFloat(),
                    blockNavigation = blockNavigation,
                )
                runCatching {
                    val channelCount = channelRepository.getTotalChannelCount(playlist.id)
                    if (channelCount <= 0L) {
                        android.util.Log.i(
                            "EpgWarmupWorker",
                            "skip playlist=${playlist.id} reason=no_catalog_rows",
                        )
                        return@runCatching
                    }
                    android.util.Log.i("EpgWarmupWorker", "refresh playlist=${playlist.id} name=${playlist.name}")
                    channelRepository.refreshEpg(playlist.id)
                    android.util.Log.i("EpgWarmupWorker", "refreshed playlist=${playlist.id}")
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    android.util.Log.w("EpgWarmupWorker", "refresh failed playlist=${playlist.id}: ${DiagnosticsRedactor.redact(error.message)}")
                }
            }
            publishProgress("Guide data ready", 1f, blockNavigation = blockNavigation)

            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val immediateRefresh = inputData.getBoolean(KEY_IMMEDIATE_REFRESH, false)
            if (immediateRefresh) {
                runCatching {
                    publishProgress(
                        label = "Guide refresh failed",
                        progress = 1f,
                        blockNavigation = false,
                    )
                }
                android.util.Log.w("EpgWarmupWorker", "foreground refresh failed: ${DiagnosticsRedactor.redact(error.message)}")
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }

    /** Automatic work never joins the blocking initial-import progress UI. */
    private suspend fun maintainLiveSources(): Result = withContext(Dispatchers.IO) {
        val koin = getKoin()
        val ids = koin.get<UserIdProvider>()
        val family = koin.get<FamilyControls>()
        family.initialize()
        val owner = ids.currentDataUserIdOrNull() ?: return@withContext Result.success()
        val session = family.sessionKey()
        val repo = koin.get<ChannelRepository>()
        val prefs = koin.get<DeviceLocalSettingsRepository>()
        fun current() = ids.currentDataUserIdOrNull() == owner && family.sessionKey() == session
        var failed = false
        for (playlist in repo.getPlaylists()) {
            val id = playlist.id
            if (!current()) return@withContext Result.success()
            // Lineup and guide have independent freshness and failure handling.
            // A playlist with no XMLTV source can still add and remove stations.
            for (lineup in listOf(true, false)) {
                try {
                    val updated = AndroidLiveMaintenance.whenIdle {
                        // Never start a bulk import while a TV is starting or
                        // navigating. Don't interrupt an in-flight transaction.
                        awaitTvIdle()
                        if (!current()) return@whenIdle false
                        val stage = if (lineup) LiveStage.CHANNELS else LiveStage.GUIDE
                        val worker = this@EpgWarmupWorker.id
                        activeRefreshes.update { it + (worker to stage) }
                        try {
                            if (lineup) repo.refreshLiveChannelsIfDue(id, owner)
                            else repo.refreshEpgIfDue(id, owner)
                        } finally {
                            activeRefreshes.update { it - worker }
                        }
                    }
                    if (!current()) return@withContext Result.success()
                    if (!updated) continue
                    val stamp = System.currentTimeMillis()
                    prefs.setString(snapshotKey(id), stamp.toString())
                    withContext(Dispatchers.Main) {
                        if (current()) {
                            val channels = koin.get<ChannelsViewModel>()
                            if (lineup) channels.backgroundLineupReady(id) else channels.backgroundGuideReady(id)
                            revisions.value = revisions.value + (id to stamp)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                }
            }
        }
        if (failed && runAttemptCount < 2) Result.retry() else Result.success()
    }

    private suspend fun publishProgress(
        label: String,
        progress: Float,
        blockNavigation: Boolean,
    ) {
        setProgress(
            workDataOf(
                BackgroundWork.KEY_LABEL to label,
                BackgroundWork.KEY_PROGRESS to progress.coerceIn(0f, 1f),
                BackgroundWork.KEY_BLOCK_NAVIGATION to blockNavigation,
            ),
        )
    }

    enum class LiveStage { CHANNELS, GUIDE }

    companion object {
        // The periodic and activation workers can overlap. Waiting for
        // idle/playback is not active work and must not light the indicator.
        private val activeRefreshes = MutableStateFlow<Map<java.util.UUID, LiveStage>>(emptyMap())
        val liveRefreshes = activeRefreshes.asStateFlow()
        @Volatile private var tvIdleAfter = 0L

        internal fun tvNavigation() {
            tvIdleAfter = android.os.SystemClock.elapsedRealtime() + 30_000L
        }

        private suspend fun awaitTvIdle() {
            while (true) {
                val remaining = tvIdleAfter - android.os.SystemClock.elapsedRealtime()
                if (remaining <= 0L) return
                kotlinx.coroutines.delay(remaining)
            }
        }

        private const val LEGACY_WORK_NAME = "epg_warmup_worker"
        private const val LEGACY_IMMEDIATE_WORK_NAME = "epg_warmup_worker_immediate"
        private const val WORK_NAME = "epg_warmup_worker_silent_v2"
        private const val IMMEDIATE_WORK_NAME = "epg_warmup_worker_immediate_v2"
        private const val KEY_IMMEDIATE_REFRESH = "immediate_refresh"

        private val revisions = MutableStateFlow<Map<String, Long>>(emptyMap())
        val liveUpdates = revisions.asStateFlow()
        fun snapshotKey(id: String) = "live_snapshot_updated_" + id

        fun checkOnActivation(context: Context) {
            val work = OneTimeWorkRequestBuilder<EpgWarmupWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(5, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.KEEP, work)
        }

        fun schedule(context: Context) {
            val periodicConstraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val periodic = PeriodicWorkRequestBuilder<EpgWarmupWorker>(
                6, TimeUnit.HOURS,
            )
                .setConstraints(periodicConstraints)
                .build()
            val manager = WorkManager.getInstance(context)
            manager.cancelUniqueWork(LEGACY_WORK_NAME)
            manager.cancelUniqueWork(LEGACY_IMMEDIATE_WORK_NAME)
            manager.cancelUniqueWork("${LEGACY_IMMEDIATE_WORK_NAME}_refresh")
            manager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodic,
            )
        }

        fun refreshNow(
            context: Context,
            blockNavigation: Boolean = true,
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<EpgWarmupWorker>()
                .setConstraints(constraints)
                .setInputData(
                    workDataOf(
                        BackgroundWork.KEY_BLOCK_NAVIGATION to blockNavigation,
                        KEY_IMMEDIATE_REFRESH to true,
                    ),
                )
                .addTag(BackgroundWork.TAG_HEAVY_PRELOAD)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "${IMMEDIATE_WORK_NAME}_refresh",
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork("${IMMEDIATE_WORK_NAME}_refresh")
        }
    }
}
