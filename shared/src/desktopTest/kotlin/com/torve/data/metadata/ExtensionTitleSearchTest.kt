package com.torve.data.metadata

import com.torve.data.addon.StremioAddonClient
import com.torve.data.contentpolicy.ContentPolicyRepository
import com.torve.domain.model.ContentPolicyState
import com.torve.domain.model.AddonCatalog
import com.torve.domain.model.AddonExtra
import com.torve.domain.model.AddonManifest
import com.torve.domain.model.InstalledAddon
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.search.SearchRenderPhase
import com.torve.presentation.search.SearchViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.*

/** JVM test of the Apple metadata binding with the real Ktor client and catalogue parser. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExtensionTitleSearchTest {
    private val requests = CopyOnWriteArrayList<Url>()
    private val release = CompletableDeferred<Unit>()
    private val entered = CompletableDeferred<Unit>()
    @Volatile private var owner = "first"
    private val installed = listOf("slow", "fast").mapIndexed { index, key ->
        val extras = listOf(AddonExtra("search")) + if (index == 0) listOf(AddonExtra("skip")) else emptyList()
        InstalledAddon("https://$key.invalid/manifest.json",
            AddonManifest(key, key, "1", catalogs = listOf(AddonCatalog("movie", "sample", extra = extras))),
            priority = index)
    }
    private val addons = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AddonRepository::class.java)) { _, method, _ ->
        check(method.name == "getEnabledAddons")
        installed
    } as AddonRepository
    private val http = HttpClient(MockEngine { request ->
        val url = request.url
        requests.add(url)
        val slow = url.host == "slow.invalid"
        val path = url.encodedPath
        when {
            "search=failed" in path || "search=partial" in path && slow ->
                respond("offline", HttpStatusCode.ServiceUnavailable)
            "search=empty" in path -> respond("""{"metas":[]}""")
            else -> {
                if (slow && "search=held" in path || "search=owner" in path) {
                    entered.complete(Unit)
                    release.await()
                }
                val id = if (slow) "first" else "second"
                respond("""{"metas":[{"type":"movie","id":"$id","name":"Fixture $id"}]}""")
            }
        }
    })
    private val repo = ExtensionMetadataRepository(addons,
        StremioAddonClient(http, Json { ignoreUnknownKeys = true }, nativeCatalogueBaseUrl = null),
        { owner }, { "en" })
    private val prefs = object : PreferencesRepository {
        override suspend fun getString(key: String) = null
        override suspend fun setString(key: String, value: String) {}
        override suspend fun remove(key: String) {}
    }
    private val policy = object : ContentPolicyRepository {
        override val state = MutableStateFlow(ContentPolicyState.unrestricted())
        override suspend fun refresh() {}
        override suspend fun submitDob(dateOfBirth: String) {}
        override suspend fun enableSensitive(policyVersion: String) {}
        override suspend fun disableSensitive() {}
    }
    @OptIn(DelicateCoroutinesApi::class)
    private val main = newSingleThreadContext("extension-search-test")

    @BeforeTest fun setup() { Dispatchers.setMain(main) }

    @AfterTest fun finish() {
        release.complete(Unit)
        http.close()
        Dispatchers.resetMain()
        main.close()
    }

    private fun search(query: String, check: suspend (SearchViewModel) -> Unit) = runBlocking {
        withTimeout(4_000) {
            withContext(main) {
                val model = SearchViewModel(repo, prefs, policy)
                model.updateQuery(query)
                check(model)
            }
        }
    }

    @Test fun laterProviderPublishesBeforeFirstCompletes() = search("held") { model ->
        val first = model.state.first { it.displayItems.isNotEmpty() }
        assertTrue(first.isSearching)
        assertEquals(listOf("second"), first.displayItems.map { it.id })
        release.complete(Unit)
        val final = model.state.first { it.hasActiveSearch && !it.isSearching }
        assertEquals(setOf("first", "second"), final.displayItems.map { it.id }.toSet())
        assertEquals(2, requests.size)
    }

    @Test fun allFailedIsAnError() = search("failed") { model ->
        val final = model.state.first { it.hasActiveSearch || it.error != null }
        assertEquals(SearchRenderPhase.ERROR, final.renderPhase)
        assertNotNull(final.error)
    }

    @Test fun successfulEmptyIsNotAnOutage() = search("empty") { model ->
        val final = model.state.first { it.hasActiveSearch || it.error != null }
        assertEquals(SearchRenderPhase.EMPTY, final.renderPhase)
        assertNull(final.error)
    }

    @Test fun singleSuccessPreservesItsItem() = search("partial") { model ->
        val final = model.state.first { it.hasActiveSearch || it.error != null }
        assertEquals(listOf("second"), final.displayItems.map { it.id })
    }

    @Test fun lockedProfileStillHidesUnclassifiedTitles() {
        policy.state.value = ContentPolicyState.lockedBootstrap(enforcementEnabled = true)
        search("unsafe") { model ->
            val final = model.state.first { it.hasActiveSearch || it.error != null }
            assertTrue(final.displayItems.isEmpty())
            assertTrue(final.committedUnresolvedHiddenCount > 0)
        }
    }

    @Test fun supersededQueryCannotRepublishOldItems() = search("held") { model ->
        model.state.first { it.displayItems.isNotEmpty() }
        model.updateQuery("empty")
        release.complete(Unit)
        val final = model.state.first { it.query == "empty" && it.hasActiveSearch }
        assertTrue(final.displayItems.isEmpty())
    }

    @Test fun secondPageUsesOnlySkipCapableCatalogue() = runBlocking {
        val page = repo.searchMultiPaged("page", 2)
        assertEquals(listOf("first"), page.items.map { it.id })
        assertTrue("skip=100" in requests.single().encodedPath)
        assertEquals(3, page.totalPages)
    }

    @Test fun ownerSwitchDropsBothPreviewAndFinalPage() = runBlocking {
        withTimeout(4_000) {
            val search = async { repo.searchCatalogues("owner", 1, null) { fail("old owner preview") } }
            entered.await()
            owner = "second"
            release.complete(Unit)
            assertTrue(search.await().items.isEmpty())
        }
    }

    @Test fun slowFirstProviderKeepsPriorityOnFinalPage() = runBlocking {
        withTimeout(4_000) {
            val page = repo.searchCatalogues("held", 1, null) { preview ->
                assertEquals("second", preview.single().id)
                release.complete(Unit)
            }
            assertEquals(listOf("first", "second"), page.items.map { it.id })
        }
    }

    @Test fun onlyTimeOutsStillFailWithinOneBudget() = runBlocking {
        withTimeout(17_000) {
            assertFailsWith<IllegalStateException> { repo.searchMultiPaged("owner", 1) }
            assertEquals(2, requests.size)
        }
    }
}
