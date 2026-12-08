package com.torve.domain.repository

import com.torve.domain.model.MediaItem
import kotlinx.coroutines.flow.Flow

/** Partial filmographies are useful while another supported catalogue is still loading. */
interface ProgressivePersonCredits {
    fun personCreditsUpdates(personId: Int): Flow<List<MediaItem>>
}
