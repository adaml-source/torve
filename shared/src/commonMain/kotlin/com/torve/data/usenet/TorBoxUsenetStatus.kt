package com.torve.data.usenet

import com.torve.domain.diagnostics.DiagnosticsRedactor
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

/** The download percentage and the availability of its processed files are separate. */
data class TorBoxUsenetStatus(
    val state: String,
    val progress: Int,
    val files: List<File>,
    val ready: Boolean,
) {
    data class File(val id: String, val name: String, val size: Long)

    val failure: String?
        get() = state.takeIf {
            val lower = it.lowercase()
            lower.contains("fail") || lower.contains("error") ||
                lower in setOf("expired", "missing", "(reported) missing", "incomplete")
        }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val readyStates = setOf("completed", "cached", "downloaded", "uploaded")

        fun parse(body: String, requestedId: String): TorBoxUsenetStatus? {
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: error("TorBox returned an unreadable download status. Please try again.")
            val errorCode = root.text("error")
            check(root.flag("success") != false && errorCode == null) {
                val detail = root.text("detail") ?: "Could not read the TorBox download status"
                DiagnosticsRedactor.redact(detail).take(240) +
                    (errorCode?.let { " (code: ${DiagnosticsRedactor.redact(it).take(80)})" } ?: "")
            }
            val obj = when (val data = root["data"]) {
                is JsonArray -> data.filterIsInstance<JsonObject>()
                    .firstOrNull { it.text("id") == requestedId }
                is JsonObject -> data.takeIf { it.text("id") == null || it.text("id") == requestedId }
                else -> null
            } ?: return null // Newly submitted jobs may not be listed yet.

            val state = obj.text("download_state") ?: obj.text("state") ?: "unknown"
            val rawProgress = (obj.text("progress") ?: obj.text("download_progress"))
                ?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
            val percent = (if (rawProgress in 0.0..1.0) rawProgress * 100 else rawProgress)
                .coerceIn(0.0, 100.0).roundToInt()
            val files = (obj["files"] as? JsonArray).orEmpty().mapNotNull { element ->
                val file = element as? JsonObject ?: return@mapNotNull null
                File(
                    id = file.text("id") ?: return@mapNotNull null,
                    name = file.text("name")?.takeIf { it.isNotBlank() }
                        ?: file.text("short_name") ?: return@mapNotNull null,
                    size = file.text("size")?.toLongOrNull() ?: 0L,
                )
            }
            val available = obj.flag("download_present")
            val finished = obj.flag("download_finished")
            val ready = files.isNotEmpty() && available != false && finished != false &&
                state.lowercase() != "processing" &&
                (available == true || obj.flag("cached") == true || state.lowercase() in readyStates)
            return TorBoxUsenetStatus(state, percent, files, ready)
        }

        private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.flag(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
    }
}
