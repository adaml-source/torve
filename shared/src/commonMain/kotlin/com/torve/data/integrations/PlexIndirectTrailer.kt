package com.torve.data.integrations

import kotlinx.serialization.json.*

/** The IVA endpoint returns a media description, rather than the trailer bytes. */
internal fun plexIndirectTrailerTarget(body: String): String? {
    val value = body.trim()
    if (value.startsWith("{")) {
        val root = runCatching { Json.parseToJsonElement(value) as? JsonObject }.getOrNull() ?: return null
        val container = root["MediaContainer"] as? JsonObject ?: return null
        fun part(media: JsonObject): String? = (media["Part"] as? JsonArray)?.firstOrNull()
            ?.let { it as? JsonObject }?.get("key")?.let { it as? JsonPrimitive }?.contentOrNull
        fun media(item: JsonObject): String? = (item["Media"] as? JsonArray)?.firstOrNull()
            ?.let { it as? JsonObject }?.let(::part)
        val item = ((container["Metadata"] ?: container["Video"]) as? JsonArray)?.firstOrNull() as? JsonObject
        return item?.let(::media) ?: media(container)
    }
    // Some Plex service endpoints return XML even when JSON was requested. This
    // bounded attribute reader never loads a DTD or expands declared entities.
    if (!value.contains(Regex("<MediaContainer\\b")) ||
        value.contains("<!DOCTYPE", ignoreCase = true) || value.contains("<!ENTITY", ignoreCase = true)) return null
    val part = Regex("<Part\\b[^>]*>").find(value)?.value ?: return null
    val encoded = Regex("\\bkey\\s*=\\s*([\"'])(.*?)\\1").find(part)?.groupValues?.get(2) ?: return null
    if (Regex("&(?!(?:#x[0-9a-fA-F]+|#[0-9]+|amp|quot|apos|lt|gt);)").containsMatchIn(encoded)) return null
    return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|quot|apos|lt|gt);").replace(encoded) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"; "quot" -> "\""; "apos" -> "'"; "lt" -> "<"; "gt" -> ">"
            else -> {
                val number = if (entity.startsWith("#x")) entity.drop(2).toIntOrNull(16) else entity.drop(1).toIntOrNull()
                number?.takeIf { it in 1..127 }?.toChar()?.toString() ?: match.value
            }
        }
    }
}
