package com.torve.android.sync

import com.torve.android.sync.model.SyncWatchStateLatestResponse
import com.torve.android.sync.model.SyncWatchStateReportRequest
import com.torve.data.network.HttpClientFactory
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WatchStateWireTest {
    private val json = HttpClientFactory.json
    private val report = json.encodeToJsonElement(SyncWatchStateReportRequest("fixture", "torve", 35000)).jsonObject
    private fun read(extra: Map<String, JsonElement>) =
        json.decodeFromString<SyncWatchStateLatestResponse>(
            JsonObject(report + ("reported_at" to JsonPrimitive("2026-01-01T10:00:00Z")) + extra).toString(),
        )

    @Test fun attributed() {
        assertEquals(setOf("content_id", "provider", "position_ms"), report.keys)
        assertEquals("device", read(mapOf("device_id" to JsonPrimitive("device"))).deviceId)
    }

    @Test fun missingAttribution() {
        assertNull(read(emptyMap()).deviceId)
    }

    @Test fun deletedDevice() {
        assertNull(read(mapOf("device_id" to JsonNull)).deviceId)
    }

    @Test(expected = SerializationException::class)
    fun missingContentStillFails() {
        json.decodeFromString<SyncWatchStateLatestResponse>(
            """{"provider":"torve","position_ms":100,"reported_at":"2026-01-01T10:00:00Z","device_id":"device"}""",
        )
    }
}
