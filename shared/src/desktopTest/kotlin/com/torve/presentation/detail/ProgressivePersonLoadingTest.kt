package com.torve.presentation.detail

import com.torve.data.metadata.TmdbPerson
import com.torve.domain.model.*
import com.torve.domain.repository.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import java.lang.reflect.Proxy
import kotlin.test.*

class ProgressivePersonLoadingTest {
    private val unused = Proxy.newProxyInstance(MetadataRepository::class.java.classLoader, arrayOf(MetadataRepository::class.java)) { _, method, _ -> error("Unexpected ${method.name}") } as MetadataRepository
    private val film = MediaItem("1", tmdbId = 1, title = "First film", type = MediaType.MOVIE)
    @Test fun headerAndFirstCreditsAppearWhileTheSecondCatalogueIsStillLoading() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var calls = 0
        val metadata = object : MetadataRepository by unused, ProgressivePersonCredits {
            override suspend fun getPersonDetail(personId: Int): TmdbPerson { calls++; return TmdbPerson(personId, "Actor") }
            override fun personCreditsUpdates(personId: Int) = flow { delay(2_000); emit(listOf(film)); delay(6_000); emit(listOf(film, film.copy(id = "2"))) }
        }
        val vm = PersonViewModel(metadata)
        try {
            vm.loadPerson(42); runCurrent()
            assertFalse(vm.state.value.isLoading); assertEquals("Actor", vm.state.value.personName); assertTrue(vm.state.value.isCreditsLoading)
            vm.loadPerson(42); runCurrent(); assertEquals(1, calls)
            advanceTimeBy(2_001); runCurrent(); assertEquals(listOf(film), vm.state.value.credits); assertTrue(vm.state.value.isCreditsLoading)
            advanceTimeBy(6_000); runCurrent(); assertEquals(2, vm.state.value.credits.size); assertFalse(vm.state.value.isCreditsLoading)
            vm.loadPerson(42); runCurrent(); assertEquals(1, calls)
        } finally { vm.close(); Dispatchers.resetMain() }
    }
    @Test fun slowOrFailedCreditsKeepTheActorAndAnyCompletedCatalogueVisible() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val metadata = object : MetadataRepository by unused, ProgressivePersonCredits {
            override suspend fun getPersonDetail(personId: Int) = TmdbPerson(personId, "Actor")
            override fun personCreditsUpdates(personId: Int) = flow { emit(listOf(film)); awaitCancellation() }
        }
        val vm = PersonViewModel(metadata)
        try {
            vm.loadPerson(42); runCurrent(); advanceTimeBy(12_001); runCurrent()
            assertEquals("Actor", vm.state.value.personName); assertEquals(listOf(film), vm.state.value.credits)
            assertNull(vm.state.value.error); assertNotNull(vm.state.value.creditsError); assertFalse(vm.state.value.isCreditsLoading)
        } finally { vm.close(); Dispatchers.resetMain() }
    }
    @Test fun switchingPeopleCannotPublishThePreviousPersonsLateCredits() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val metadata = object : MetadataRepository by unused {
            override suspend fun getPersonDetail(personId: Int) = TmdbPerson(personId, "Actor $personId")
            override suspend fun getPersonCredits(personId: Int): List<MediaItem> { withContext(NonCancellable) { delay(1000) }; return listOf(film.copy(id = "$personId")) }
        }
        val vm = PersonViewModel(metadata)
        try {
            vm.loadPerson(1); runCurrent(); vm.loadPerson(2); runCurrent(); advanceTimeBy(1_001); runCurrent()
            assertEquals("Actor 2", vm.state.value.personName); assertEquals("2", vm.state.value.credits.single().id)
        } finally { vm.close(); Dispatchers.resetMain() }
    }
}
