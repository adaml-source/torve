package com.torve.domain.repository

import com.torve.domain.model.WatchProgress
import com.torve.domain.integrations.RemoteWatchState
import com.torve.domain.model.MediaItem
import com.torve.domain.player.PlaybackViewingCoverage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow

interface WatchProgressRepository {
    /** Emits after durable local progress changes so visible catalog rails can refresh. */
    val progressChanges: Flow<Unit>
        get() = emptyFlow()

    /** Unfinished titles to offer again. Adult titles are left out; [getProgress] still finds them. */
    suspend fun getInProgress(limit: Long = 20): List<WatchProgress>
    suspend fun withoutAdultTitles(items: List<WatchProgress>): List<WatchProgress> = items
    suspend fun getProgress(mediaId: String): WatchProgress?
    /** The current profile's bookmark, including a null value after removal. */
    fun observeProgress(mediaId: String): Flow<WatchProgress?> = flow { emit(getProgress(mediaId)) }
    suspend fun saveProgress(progress: WatchProgress)
    suspend fun saveBookmark(progress: WatchProgress) { saveProgress(progress) }
    /** A remote report may only update the exact row observed before the request. */
    suspend fun applyRemoteBookmark(expected: WatchProgress, report: RemoteWatchState): Boolean = false
    suspend fun markWatchedManually(progress: WatchProgress) { saveProgress(progress) }
    /** Decoder evidence is kept separate from bookmarks and imported/manual watched events. */
    suspend fun playbackCoverage(progress: WatchProgress): PlaybackViewingCoverage? = null
    suspend fun savePlaybackProgress(progress: WatchProgress, coverage: PlaybackViewingCoverage) {
        error("This repository does not support verified playback progress")
    }
    /** Marks remote/local history complete from a validated final-content boundary while preserving resume position. */
    suspend fun markWatchedAtMeaningfulContentEnd(progress: WatchProgress) {
        saveProgress(progress)
    }
    suspend fun getAllProgress(): List<WatchProgress>
    suspend fun getContinueWatchingHiddenKeys(): Set<String> = emptySet()
    /** Persist newly resolved aliases only when the title is already hidden. */
    suspend fun retainContinueWatchingHiddenAliases(item: MediaItem): Set<String> = getContinueWatchingHiddenKeys()
    /** Hiding is reversible and must preserve watched history and resume evidence. */
    suspend fun setContinueWatchingHidden(item: MediaItem, hidden: Boolean) = Unit
    suspend fun deleteProgress(mediaId: String)
    suspend fun clearAllProgress()
    suspend fun syncFromTrakt()
}
