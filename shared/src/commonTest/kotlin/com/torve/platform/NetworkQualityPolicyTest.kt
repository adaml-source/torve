package com.torve.platform

import com.torve.domain.model.StreamQuality
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkQualityPolicyTest {
    @Test
    fun everyTransportRespectsTheMoreRestrictiveLimit() {
        for (network in NetworkType.entries) {
            for (quality in StreamQuality.entries) {
                val expected = when (network) {
                    NetworkType.WIFI, NetworkType.ETHERNET -> quality
                    NetworkType.CELLULAR -> if (quality == StreamQuality.SD_480P) quality else StreamQuality.HD_720P
                    NetworkType.UNKNOWN -> if ((quality.heightPx ?: Int.MAX_VALUE) <= 1080) quality else StreamQuality.FHD_1080P
                    NetworkType.NONE -> StreamQuality.SD_480P
                }
                assertEquals(expected, network.recommendedMaxQuality(quality), "$network with $quality")
            }
        }
    }
}
