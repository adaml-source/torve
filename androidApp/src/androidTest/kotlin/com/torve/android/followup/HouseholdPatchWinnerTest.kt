package com.torve.android.followup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

private const val bookmark = "household_v1:default:progress:film"

// The test forces distinct timestamps. The server keeps stored records with
// a larger revision, even on a successful PATCH, and returns all settings.
private class Authority(
    private val store: MutableMap<String, JsonElement> = mutableMapOf("language" to JsonPrimitive("en"))
) : MutableMap<String, JsonElement> by store {
    var version = 1
    var lost = 0

    fun revision(raw: JsonElement): Long =
        Json.parseToJsonElement(raw.jsonPrimitive.content).jsonObject.getValue("changedAt").jsonPrimitive.long

    override fun putAll(from: Map<out String, JsonElement>) {
        for ((key, raw) in from) {
            val current = store[key]
            if (key == bookmark && current != null && revision(current) > revision(raw)) {
                lost++
            } else {
                store[key] = raw
            }
        }
        version++
    }

    fun response() = buildJsonObject {
        put("settings", JsonObject(store))
        put("version", version)
        put("updated_at", "2026-12-22T11:00:00Z")
        put("updated_by_device_id", JsonNull)
    }
}

private class Conflict {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "synthetic-patch-" + UUID.randomUUID()
    private val clients = mutableMapOf<String, Replica>()
    val server = Authority()
    var writerGets = 0

    suspend fun open(id: String): Replica {
        val file = "$prefix-$id.db"
        clients[file]?.close()
        val instance = Replica(context, file, server)
        clients[file] = instance
        instance.serverReply = { patch ->
            if (!patch && id == "writer") writerGets++
            server.response()
        }
        instance.restore()
        return instance
    }

    // Wait for a later device clock tick, never rely on network scheduling.
    suspend fun after(revision: Long) {
        withTimeout(2000) { while (System.currentTimeMillis() <= revision) delay(2) }
    }

    suspend fun race(remove: Boolean, editWhileReturning: (suspend Replica.() -> Unit)? = null): Replica {
        val peer = open("peer")
        peer.play(93000L)
        peer.refresh()
        val writer = open("writer")
        writer.refresh()
        check(writer.offer() == 93000L)
        writer.play(105000L, start = 93000L)
        writer.beforePatchCommit = {
            writer.beforePatchCommit = null
            val sent = Json.parseToJsonElement(checkNotNull(writer.lastPatchBody).decodeToString())
                .jsonObject.getValue("settings").jsonObject.getValue(bookmark)
            after(server.revision(sent))
            if (remove) peer.progress.deleteProgress("film")
            else peer.play(45000L, start = 93000L, seek = true)
            peer.refresh()
            check(server.revision(server.getValue(bookmark)) > server.revision(sent))
        }
        if (editWhileReturning != null) writer.beforePatchReply = {
            writer.beforePatchReply = null
            after(server.revision(server.getValue(bookmark)))
            writer.editWhileReturning()
        }
        writer.refresh()
        check(server.lost == 1 && writerGets == 2 && writer.patches.get() == 1)
        return writer
    }

    fun close() {
        for ((file, client) in clients) {
            client.close()
            check(context.deleteDatabase(file))
        }
    }
}

private fun conflict(checks: suspend Conflict.() -> Unit) = runBlocking {
    val fixture = Conflict()
    try {
        withTimeout(30000) { fixture.checks() }
    } finally {
        fixture.close()
    }
}

@RunWith(AndroidJUnit4::class)
class HouseholdPatchWinnerTest {
    @Test fun losingWriterOffersRewindImmediately() = conflict {
        val writer = race(remove = false)
        val clean = open("clean")
        clean.refresh()
        check(clean.offer() == 45000L)
        val offered = writer.offer()
        check(offered == 45000L) { "Writer still offers $offered after successful PATCH. Clean reader offers 45000." }
        check(writer.service.state.value.pendingChanges == 0)
        val restarted = open("writer")
        check(restarted.offer() == 45000L)
        restarted.refresh()
        check(restarted.patches.get() == 0)
    }

    @Test fun losingWriterDropsDeletedBookmarkImmediately() = conflict {
        val writer = race(remove = true)
        val clean = open("clean")
        clean.refresh()
        check(clean.read() == null)
        check(writer.read() == null && writer.offer() == null) { "Writer retained a deleted bookmark after PATCH" }
        val restarted = open("writer")
        check(restarted.read() == null)
        restarted.refresh()
        check(restarted.patches.get() == 0)
    }

    @Test fun newerPlaybackWhileDeletionReplyIsInFlightSurvivesReopen() = conflict {
        val writer = race(remove = true) { play(32000L, start = 105000L, seek = true) }
        check(writer.offer() == 32000L)
        check(writer.service.state.value.pendingChanges == 1)
        val restarted = open("writer")
        check(restarted.offer() == 32000L)
        restarted.refresh()
        check(restarted.patches.get() == 1 && restarted.service.state.value.pendingChanges == 0)
        val clean = open("clean")
        clean.refresh()
        check(clean.offer() == 32000L)
    }

    @Test fun localDeletionWhileRewindReplyIsInFlightSurvivesReopen() = conflict {
        val writer = race(remove = false) { progress.deleteProgress("film") }
        check(writer.read() == null)
        check(writer.service.state.value.pendingChanges == 1)
        val restarted = open("writer")
        check(restarted.read() == null)
        restarted.refresh()
        check(restarted.patches.get() == 1 && restarted.service.state.value.pendingChanges == 0)
        val clean = open("clean")
        clean.refresh()
        check(clean.read() == null)
    }
}

// Compatibility and scope controls. Keep the four regression reproductions
// above selectable separately from these cases.
@RunWith(AndroidJUnit4::class)
class HouseholdPatchCompatibilityTest {
    @Test fun exactEchoAndLegacyRepliesDoNotReplaceLocalPlaybackOrReadAgain() = conflict {
        val writer = open("writer")
        var requests = 0
        for ((index, shape) in listOf("echo", "missing", "malformed", "wrong-profile", "unrelated").withIndex()) {
            val position = 42000L + index * 1000
            writer.play(position)
            writer.serverReply = { patch ->
                requests++
                if (!patch || shape == "echo") server.response()
                else {
                    val sent = Json.parseToJsonElement(server.getValue(bookmark).jsonPrimitive.content).jsonObject
                    val changed = sent + ("changedAt" to JsonPrimitive(server.revision(server.getValue(bookmark)) + 1))
                    val reply = when (shape) {
                        "missing" -> emptyMap()
                        "malformed" -> mapOf(bookmark to JsonPrimitive("{"))
                        "wrong-profile" -> mapOf(bookmark to JsonPrimitive(JsonObject(changed +
                            ("profile" to JsonPrimitive("child")) + ("deleted" to JsonPrimitive(true))).toString()))
                        else -> mapOf(bookmark to server.getValue(bookmark),
                            "household_v1:default:progress:unrelated" to JsonPrimitive(JsonObject(changed +
                                ("id" to JsonPrimitive("unrelated"))).toString()))
                    }
                    buildJsonObject { put("settings", JsonObject(reply)) }
                }
            }
            writer.refresh()
            check(writer.read()?.positionMs == position && writer.read("unrelated") == null)
            check(writer.service.state.value.pendingChanges == 0)
            check(requests == (index + 1) * 2)
        }
    }

    @Test fun incompleteWinnerCannotErasePlaybackOnPatchOrRefresh() = conflict {
        val writer = open("writer")
        writer.play(84000L)
        var empty: JsonElement? = null
        writer.serverReply = { patch ->
            if (patch) {
                val sent = server.getValue(bookmark)
                val envelope = Json.parseToJsonElement(sent.jsonPrimitive.content).jsonObject
                empty = JsonPrimitive(JsonObject(envelope + ("changedAt" to JsonPrimitive(server.revision(sent) + 1)) +
                    ("data" to JsonObject(emptyMap()))).toString())
            }
            empty?.let { row -> buildJsonObject { put("settings", JsonObject(mapOf(bookmark to row))) } }
                ?: server.response()
        }
        writer.refresh()
        check(writer.offer() == 84000L) { "Incomplete PATCH record erased a valid bookmark" }
        writer.refresh()
        check(writer.offer() == 84000L) { "Incomplete GET record erased a valid bookmark" }
        check(writer.patches.get() == 1)
    }

    @Test fun malformedMetadataDoesNotBlockSyncAndZeroDurationIsValid() = conflict {
        val writer = open("writer")
        writer.play(84000L)
        writer.serverReply = { patch ->
            if (patch) {
                val sent = server.getValue(bookmark)
                val envelope = Json.parseToJsonElement(sent.jsonPrimitive.content).jsonObject
                val fields = envelope.getValue("data").jsonObject
                val changed = envelope + ("changedAt" to JsonPrimitive(server.revision(sent) + 1))
                val bad = fields + ("title" to JsonArray(emptyList())) + ("position" to JsonPrimitive(9000))
                server[bookmark] = JsonPrimitive(JsonObject(changed + ("data" to JsonObject(bad))).toString())
            }
            server.response()
        }
        writer.refresh()
        writer.refresh()
        check(writer.offer() == 84000L)
        val badRow = Json.parseToJsonElement(server.getValue(bookmark).jsonPrimitive.content).jsonObject
        val valid = badRow.getValue("data").jsonObject + ("title" to JsonPrimitive("Fixture")) +
            ("position" to JsonPrimitive(32000)) + ("duration" to JsonPrimitive(0))
        server[bookmark] = JsonPrimitive(JsonObject(badRow + ("data" to JsonObject(valid))).toString())
        writer.refresh()
        check(writer.read()?.positionMs == 32000L)
        check(writer.patches.get() == 1)
    }

    @Test fun equalRevisionServerDeletionWinsTie() = conflict {
        val writer = open("writer")
        writer.play(63000L)
        writer.serverReply = { patch ->
            if (patch) {
                val sent = Json.parseToJsonElement(server.getValue(bookmark).jsonPrimitive.content).jsonObject
                server[bookmark] = JsonPrimitive(JsonObject((sent - "data" - "verifiedWatched") +
                    ("deleted" to JsonPrimitive(true))).toString())
            }
            server.response()
        }
        writer.refresh()
        check(writer.patches.get() == 1 && writer.read() == null)
        check(open("writer").read() == null)
    }

    @Test fun profileChangeDuringReplyDoesNotApplyAnAdultRewindToTheChild() = conflict {
        val writer = race(remove = false) {
            profiles()
            choose("child")
            play(27000L)
        }
        check(writer.offer() == 27000L)
        writer.choose("default")
        check(writer.offer() == 45000L)
        writer.choose("child")
        check(writer.offer() == 27000L)
    }

    @Test fun changedOwnerDefersAcknowledgmentUntilOriginalOwnerReturns() = conflict {
        val writer = open("writer")
        writer.play(75000L)
        writer.beforePatchReply = {
            writer.beforePatchReply = null
            writer.restore(2)
        }
        check(!writer.service.refresh(true))
        check(writer.read() == null)
        writer.restore(1)
        check(writer.read()?.positionMs == 75000L)
        writer.refresh()
        check(writer.service.state.value.pendingChanges == 0 && writer.patches.get() == 1)
    }
}
