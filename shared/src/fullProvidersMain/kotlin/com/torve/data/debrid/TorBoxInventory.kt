package com.torve.data.debrid

import com.torve.data.acceleration.extractInventoryItems
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

// The inventory adapter uses these four fields. In particular it never reads
// the nested list of files, which can dwarf the inventory itself.
@Serializable
private data class InventoryRow(
    val id: JsonPrimitive? = null,
    val name: JsonPrimitive? = null,
    val hash: JsonPrimitive? = null,
    val size: JsonPrimitive? = null,
) {
    fun asItem(): JsonObject = buildJsonObject {
        id?.let { put("id", it) }
        name?.let { put("name", it) }
        hash?.let { put("hash", it) }
        size?.let { put("size", it) }
    }
}

@Serializable
private data class InventoryResponse(
    val items: List<InventoryRow>? = null,
    val torrents: List<InventoryRow>? = null,
    val data: List<InventoryRow>? = null,
)

private val inventoryJson = Json { ignoreUnknownKeys = true }

internal fun torBoxInventory(raw: String): List<JsonObject> {
    val rows = try {
        if (raw.firstOrNull { !it.isWhitespace() } == '[') {
            inventoryJson.decodeFromString<List<InventoryRow>>(raw)
        } else {
            val response = inventoryJson.decodeFromString<InventoryResponse>(raw)
            response.items ?: response.torrents ?: response.data.orEmpty()
        }
    } catch (_: SerializationException) {
        // Older envelopes may nest the inventory under data.items.
        val keys = setOf("id", "name", "hash", "size")
        return extractInventoryItems(inventoryJson.parseToJsonElement(raw)).map { row ->
            JsonObject(row.filterKeys { it in keys })
        }
    }
    return rows.map { it.asItem() }
}
