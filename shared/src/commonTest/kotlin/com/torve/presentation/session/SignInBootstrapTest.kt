package com.torve.presentation.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SignInBootstrapTest {
    private val signIns = MutableStateFlow(0)
    private var started = 0
    private var finished = 0

    private fun check(body: suspend TestScope.(CoroutineScope, SignInBootstrap<Int>, CompletableDeferred<Unit>) -> Unit) = runTest {
        val application = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val network = CompletableDeferred<Unit>()
        val bootstrap = SignInBootstrap(application, signIns) { val id = ++started; network.await(); finished++; id }
        try { body(application, bootstrap, network) } finally { application.cancel() }
    }

    @Test fun restoreRunsWhenTheSignInScreenDisappearsBeforeAskingForIt() = check { _, _, network ->
        signIns.value++
        runCurrent()
        network.complete(Unit)
        runCurrent()
        assertEquals(1, finished)
    }

    @Test fun restoreSurvivesTheScreenThatAskedForIt() = check { _, bootstrap, network ->
        signIns.value++
        val screen = launch { bootstrap.await() }
        runCurrent()
        screen.cancel()
        network.complete(Unit)
        runCurrent()
        assertEquals(1, started)
        assertEquals(1, finished)
    }

    @Test fun screenJoinsTheRestoreOfItsSignInAndALaterRequestRunsAgain() = check { _, bootstrap, network ->
        signIns.value++
        runCurrent()
        val screen = async { bootstrap.await() }
        runCurrent()
        network.complete(Unit)
        assertEquals(1, screen.await())
        assertEquals(2, bootstrap.await())
        assertEquals(2, started)
    }

    @Test fun aScreenAskingFirstDoesNotStartTwoRestores() = check { _, bootstrap, network ->
        runCurrent()
        network.complete(Unit)
        signIns.value++
        assertEquals(1, bootstrap.await())
        runCurrent()
        assertEquals(1, started)
    }

    @Test fun signingOutStopsARestoreThatIsStillStarting() = check { _, bootstrap, network ->
        signIns.value++
        runCurrent()
        bootstrap.cancel()
        network.complete(Unit)
        runCurrent()
        assertEquals(1, started)
        assertEquals(0, finished)
        signIns.value++
        runCurrent()
        assertEquals(1, finished)
    }

    @Test fun anExistingSessionDoesNotStartAFreshRestore() {
        signIns.value = 3
        check { _, _, _ ->
            runCurrent()
            assertEquals(0, started)
        }
    }
}
