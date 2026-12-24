package com.torve.android

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.torve.android.remote.TorveRemoteDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.torve.android.deeplink.TorveAppLink
import com.torve.android.deeplink.TorveAppLinkParser
import com.torve.android.tv.TvRoot
import com.torve.android.tv.components.tvLiquidGlass
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.android.ui.system.configureTorveEdgeToEdge
import com.torve.android.ui.theme.AmberLight
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.auth.AuthEvent
import com.torve.data.auth.AuthClient
import com.torve.presentation.session.AccountSessionCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent.getKoin

/**
 * TV entry point. The native window background provides an immediate static
 * logo while dependencies settle; Compose is installed once with the real
 * TV root so startup does not pay for a redundant placeholder composition.
 */
class TvMainActivity : AppCompatActivity() {
    companion object {
        private const val DIRECTIONAL_REPEAT_THROTTLE_MS = 90L
        private const val DIRECTIONAL_REPEAT_THROTTLE_AFTER_COUNT = 2
        private const val APP_CONTROL_LONG_BACK_MS = 650L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val usageReporter = com.torve.android.usage.AppUsageReporter()
    private var usageStartJob: kotlinx.coroutines.Job? = null
    override fun onStart() {
        super.onStart()
        com.torve.android.epg.EpgWarmupWorker.tvNavigation()
        usageStartJob = activityScope.launch {
            (application as TorveApp).tvUiReady.await()
            com.torve.android.epg.EpgWarmupWorker.checkOnActivation(applicationContext)
            usageReporter.start()
        }
    }
    override fun onStop() { usageStartJob?.cancel(); usageReporter.stop(); super.onStop() }
    override fun onLocalesChanged(locales: androidx.core.os.LocaleListCompat) {
        super.onLocalesChanged(locales)
        if (composeStarted) {
            // AppCompat updates resources in place on older Fire OS versions.
            // Forward the new configuration to Compose without leaving this page.
            window.decorView.dispatchConfigurationChanged(android.content.res.Configuration(resources.configuration))
        }
    }
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var composeStarted = false
    // Per window, not per process. A new task after Exit needs a new first frame.
    private var startupRevealed by mutableStateOf(false)
    internal var restoringTask = false
        private set
    internal fun revealStartup() {
        if (!startupRevealed) startupRevealed = true
    }
    internal var startupPreparation: com.torve.android.tv.TvStartupPreparation<
        com.torve.presentation.settings.SettingsViewModel, com.torve.android.tv.TvRootDependencies>? = null
        private set
    private var authEventCollectionStarted = false
    private var hasResumedBefore = false
    private var pendingAppLink by mutableStateOf<TorveAppLink?>(null)
    private var lastDirectionalRepeatKeyCode = 0
    private var lastDirectionalRepeatAtMs = 0L
    private var appControlBackHeld = false
    private var appControlLongBackTriggered = false
    private var backHandledOnPress = false
    // The dispatcher may run seconds after the physical press on a busy Fire TV.
    internal var remoteBackDownTime: Long? = null
        private set
    private enum class AppControlDialog { EXIT, CONTROLS }
    private var appControlDialog by mutableStateOf<AppControlDialog?>(null)
    private var inputFocusRecoveryNonce by mutableIntStateOf(0)
    private var stoppedBackgroundPlayback = false
    private val appControlLongBack = Runnable {
        if (appControlBackHeld) {
            appControlLongBackTriggered = true
            appControlDialog = AppControlDialog.CONTROLS
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((BuildConfig.DEBUG || BuildConfig.STARTUP_METRICS) && event.action == KeyEvent.ACTION_DOWN) {
            com.torve.android.debug.AnrDebugLogger.log("INPUT key=${event.keyCode} queuedMs=${android.os.SystemClock.uptimeMillis() - event.eventTime}")
        }
        if (handleFullScreenPlaybackMenu(event)) return true
        if (handleBackgroundPlaybackMenu(event)) return true
        if (handleBackgroundPlaybackStop(event)) return true
        if (handleAppControlBack(event)) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            revealStartup()
            com.torve.data.replays.BrowseInput.moved()
            com.torve.android.epg.EpgWarmupWorker.tvNavigation()
        }
        if (shouldThrottleDirectionalRepeat(event)) return true
        return try {
            super.dispatchKeyEvent(event)
        } catch (e: IllegalStateException) {
            // Compose focus can throw while a TV lazy list is recycling the currently
            // pinned row during rapid D-pad repeats. Consume the key so it cannot
            // continue through fallback dispatch and crash the process.
            android.util.Log.w("TvMainActivity", "Focus dispatch error swallowed", e)
            if (event.action == KeyEvent.ACTION_DOWN) inputFocusRecoveryNonce += 1
            true
        }
    }

    private fun handleFullScreenPlaybackMenu(event: KeyEvent): Boolean {
        if (
            event.keyCode != KeyEvent.KEYCODE_MENU ||
            !ActivePlaybackState.hasFullScreenPlaybackMenuOwner()
        ) {
            return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            ActivePlaybackState.requestFullScreenPlaybackMenu()
        }
        // Activity-level ownership makes Menu reliable even when the Android video
        // surface, rather than a Compose node, currently owns input focus.
        return true
    }

    private fun handleBackgroundPlaybackMenu(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_MENU || !hasBackgroundPlayback()) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            ActivePlaybackState.requestPlaybackBarFocus()
        }
        // Own both DOWN and UP so Menu cannot also leak into the focused screen.
        return true
    }

    private fun handleBackgroundPlaybackStop(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_MEDIA_STOP) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            stoppedBackgroundPlayback = hasBackgroundPlayback()
            if (stoppedBackgroundPlayback) ActivePlaybackState.requestBackgroundStop()
        }
        // Repeats and the matching UP belong to the same press.
        return stoppedBackgroundPlayback.also { if (event.action == KeyEvent.ACTION_UP) stoppedBackgroundPlayback = false }
    }

    @SuppressLint("GestureBackNavigation")
    private fun handleAppControlBack(event: KeyEvent): Boolean {
        // This TV-only shortcut needs the physical key's DOWN/repeat/UP
        // sequence to distinguish long Back. Short Back is still delegated
        // to onBackPressedDispatcher below.
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    appControlBackHeld = true
                    appControlLongBackTriggered = false
                    backHandledOnPress = appControlDialog == null && hasWindowFocus() &&
                        com.torve.android.tv.ImmediateBack.press()
                    handler.removeCallbacks(appControlLongBack)
                    handler.postDelayed(appControlLongBack, APP_CONTROL_LONG_BACK_MS)
                } else if (event.isLongPress && !appControlLongBackTriggered) {
                    handler.removeCallbacks(appControlLongBack)
                    appControlLongBack.run()
                }
                true
            }

            KeyEvent.ACTION_UP -> {
                val dialogWasTriggered = appControlLongBackTriggered
                val held = appControlBackHeld
                val handledOnPress = backHandledOnPress
                backHandledOnPress = false
                cancelAppControlLongBack()
                // A busy screen can deliver the release late, after the timer has already run.
                // The key's own times say how long it was really held.
                val shortPress = event.eventTime - event.downTime < APP_CONTROL_LONG_BACK_MS
                if (dialogWasTriggered && shortPress) appControlDialog = null
                if (held && !event.isCanceled && (!dialogWasTriggered || shortPress)) {
                    if (appControlDialog != null) {
                        appControlDialog = null
                    } else if (!handledOnPress) {
                        // Preserve ordinary short-Back behavior while waiting long
                        // enough to distinguish the explicit app-control shortcut.
                        remoteBackDownTime = event.downTime
                        try {
                            onBackPressedDispatcher.onBackPressed()
                        } finally {
                            remoteBackDownTime = null
                        }
                    }
                }
                true
            }

            else -> {
                cancelAppControlLongBack()
                true
            }
        }
    }

    private fun hasBackgroundPlayback(): Boolean =
        ActivePlaybackState.session != null && !ActivePlaybackState.isFullScreenPlayerVisible

    private fun cancelAppControlLongBack() {
        handler.removeCallbacks(appControlLongBack)
        appControlBackHeld = false
        appControlLongBackTriggered = false
    }

    private fun exitTorve() {
        ActivePlaybackState.stopAndClear()
        appControlDialog = null
        finishAndRemoveTask()
    }

    private fun restartTorve() {
        ActivePlaybackState.stopAndClear()
        appControlDialog = null
        startActivity(Intent.makeRestartActivityTask(componentName))
    }

    private fun shouldThrottleDirectionalRepeat(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount == 0) return false
        val keyCode = event.keyCode
        if (keyCode !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
        // Keep seek and player-specific horizontal repeat handling intact.
        if (ActivePlaybackState.isFullScreenPlayerVisible &&
            (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) return false
        // The event timestamps of queued repeats remain far apart even when
        // delivered in a single frame. Don't fast-forward through stale input.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - event.eventTime > 250L) return true
        if (event.repeatCount <= DIRECTIONAL_REPEAT_THROTTLE_AFTER_COUNT) return false
        val elapsedMs = now - lastDirectionalRepeatAtMs
        val shouldThrottle = keyCode == lastDirectionalRepeatKeyCode &&
            elapsedMs >= 0 &&
            elapsedMs < DIRECTIONAL_REPEAT_THROTTLE_MS
        if (!shouldThrottle) {
            lastDirectionalRepeatKeyCode = keyCode
            lastDirectionalRepeatAtMs = now
        }
        return shouldThrottle
    }

    override fun onResume() {
        super.onResume()
        com.torve.android.debug.AnrDebugLogger.log("STARTUP Activity.onResume retained=$hasResumedBefore")
        if (hasResumedBefore && composeStarted) {
            activityScope.launch {
                val authClient: AuthClient = getKoin().get()
                val accountSessionCoordinator: AccountSessionCoordinator = getKoin().get()
                accountSessionCoordinator.onAppForeground()
                val user = authClient.getCurrentUser()
                if (user != null && !user.isVerified) {
                    authClient.checkVerificationStatus()
                }
            }
        }
        hasResumedBefore = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("torveVerboseLogging", false)) {
            com.torve.platform.TorveRuntimeDebug.verboseLoggingEnabled = true
        }
        if (BuildConfig.DEBUG && intent.getBooleanExtra("torveTraceStartup", false)) {
            com.torve.android.debug.AnrDebugLogger.sampleStartup(filesDir)
        }
        pendingAppLink = parseSearchOrAppLink(intent)
        restoringTask = savedInstanceState != null && pendingAppLink == null
        // A missing cache or offline provider must never trap the viewer at the logo.
        activityScope.launch {
            kotlinx.coroutines.delay(4_000)
            revealStartup()
        }
        configureTorveEdgeToEdge()
        requestNotificationPermission()
        pollForKoinReady()
    }

    private fun requestNotificationPermission() {
        if (
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }

    private fun pollForKoinReady() {
        handler.post {
            if (composeStarted) return@post
            val app = application as TorveApp
            if (app.koinReady.count == 0L) {
                composeStarted = true
                showComposeContent()
            } else {
                handler.postDelayed(::pollForKoinReady, 100)
            }
        }
    }

    private fun startAuthEventCollection() {
        if (authEventCollectionStarted) return
        authEventCollectionStarted = true
        activityScope.launch {
            val authClient = kotlinx.coroutines.withContext(Dispatchers.IO) { getKoin().get<AuthClient>() }
            authClient.authEvents.collectLatest { event ->
                when (event) {
                    is AuthEvent.SessionExpired -> {
                        getKoin().get<AccountSessionCoordinator>()
                            .clearLocalAccountData(reason = "session_expired")
                        Toast.makeText(this@TvMainActivity, event.message, Toast.LENGTH_LONG).show()
                    }
                    // No TV-side onboarding equivalent today; the
                    // event is observed on mobile to mark
                    // mobileOnboardingRequired. Ignore on TV.
                    is AuthEvent.Registered -> Unit
                }
            }
        }
    }

    private fun showComposeContent() {
        com.torve.android.debug.AnrDebugLogger.log("STARTUP setContent BEGIN")
        startAuthEventCollection()
        val preparation = com.torve.android.tv.TvStartupPreparation(
            scope = activityScope,
            restoreAccount = {
                val cachedAccount = getKoin().get<AuthClient>().restoreCachedSessionUser()
                android.util.Log.i("TvAuthRestore", "cached_account_restored=${cachedAccount != null}")
                com.torve.android.debug.AnrDebugLogger.log("STARTUP local account ready")
            },
            loadAppearance = { getKoin().get<com.torve.presentation.settings.SettingsViewModel>() },
            loadHome = {
                com.torve.android.tv.loadTvRootDependencies().also {
                    activityScope.launch(Dispatchers.IO) {
                        runCatching { com.torve.android.tv.screens.loadTvHomeServices() }
                    }
                }
            },
        )
        startupPreparation = preparation
        setContent {
            val settings by androidx.compose.runtime.produceState<com.torve.presentation.settings.SettingsViewModel?>(null) {
                value = preparation.appearance.await()
            }
            val readySettings = settings
            if (readySettings == null) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth())
                return@setContent
            }
            val appearance by readySettings.state.collectAsState()
            var appliedLanguage by remember { mutableStateOf<com.torve.presentation.settings.AppLanguage?>(null) }
            LaunchedEffect(appearance.playbackSettingsLoaded, appearance.appLanguage) {
                // Wait for saved preferences before applying a locale. The default
                // state must not replace the user's persisted language at startup.
                if (appearance.playbackSettingsLoaded) {
                    val previous = appliedLanguage
                    appliedLanguage = appearance.appLanguage
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                        androidx.core.os.LocaleListCompat.forLanguageTags(appearance.appLanguage.code),
                    )
                    if (previous != null && previous != appearance.appLanguage) {
                        val preferences = getKoin().get<com.torve.domain.repository.PreferencesRepository>()
                        kotlinx.coroutines.withTimeoutOrNull(3_000) {
                            while (preferences.getString(com.torve.presentation.settings.SettingsViewModel.KEY_APP_LANGUAGE) != appearance.appLanguage.name) {
                                kotlinx.coroutines.delay(25)
                            }
                        }
                        getKoin().get<com.torve.presentation.settings.SettingsRefreshNotifier>()
                            .notifyRefresh(System.currentTimeMillis())
                    }
                }
            }
            // The application already started Koin. Provide its scope once so
            // every koinInject on a poster or row avoids the exception fallback.
            org.koin.compose.KoinContext(getKoin()) {
                TorveTheme(themeMode = appearance.themeMode) {
                    // Measure and place cached rows while the native window logo
                    // remains visible. No extra screen or first-draw listener.
                    Box(Modifier.fillMaxSize().drawWithContent { if (startupRevealed) drawContent() }) {
                        com.torve.android.ui.community.PersonalAppearanceProvider {
                            com.torve.android.ui.profile.FamilyAppGate(onLocked = ::revealStartup) {
                                TvRoot(
                                    appLink = pendingAppLink,
                                    onAppLinkConsumed = { pendingAppLink = null },
                                    inputFocusRecoveryNonce = inputFocusRecoveryNonce,
                                    onRequestExit = { appControlDialog = AppControlDialog.EXIT },
                                )
                            }
                        }
                    }
                    appControlDialog?.let { dialog ->
                        TvAppControlDialog(
                            onDismiss = { appControlDialog = null },
                            onExit = ::exitTorve,
                            onRestart = if (dialog == AppControlDialog.CONTROLS) ::restartTorve else null,
                        )
                    }
                }
            }
        }
        com.torve.android.debug.AnrDebugLogger.log("STARTUP setContent END")
    }

    private fun parseSearchOrAppLink(value: Intent?): TorveAppLink? {
        if (value?.action == Intent.ACTION_SEARCH) {
            val query = value.getStringExtra(android.app.SearchManager.QUERY)?.trim()?.take(160).orEmpty()
            return TorveAppLinkParser.parse(android.net.Uri.parse("https://torve.app/?search=${android.net.Uri.encode(query)}"))
        }
        return TorveAppLinkParser.parse(value?.data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingAppLink = parseSearchOrAppLink(intent)
    }

    override fun onDestroy() {
        cancelAppControlLongBack()
        activityScope.cancel()
        super.onDestroy()
    }
}

@Composable
private fun TvAppControlDialog(
    onDismiss: () -> Unit,
    onExit: () -> Unit,
    onRestart: (() -> Unit)?,
) {
    val cancelFocusRequester = remember { FocusRequester() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            cancelFocusRequester.requestFocus()
        }
        Column(
            modifier = Modifier
                .width(if (onRestart == null) 440.dp else 648.dp)
                .tvLiquidGlass(
                    cornerRadius = 24.dp,
                    baseTint = Obsidian.copy(alpha = .80f),
                    quiet = true,
                    reduceMotion = true,
                )
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = null,
                tint = AmberLight,
                modifier = Modifier
                    .size(48.dp)
                    .background(AmberLight.copy(alpha = .12f), CircleShape)
                    .padding(10.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(if (onRestart == null) R.string.tv_exit_confirmation else R.string.tv_app_control_title),
                style = MaterialTheme.typography.headlineLarge,
                color = Snow,
                textAlign = TextAlign.Center,
            )
            if (onRestart != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.tv_app_control_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Snow.copy(alpha = .8f),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvAppControlButton(
                    text = stringResource(R.string.tv_app_control_exit),
                    onClick = onExit,
                    modifier = Modifier.weight(1f),
                )
                if (onRestart != null) {
                    TvAppControlButton(
                        text = stringResource(R.string.tv_app_control_restart),
                        onClick = onRestart,
                        modifier = Modifier.weight(1f),
                    )
                }
                TvAppControlButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).focusRequester(cancelFocusRequester),
                )
            }
        }
    }
}

@Composable
private fun TvAppControlButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 50.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(15.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = Snow.copy(alpha = if (focused) .62f else .20f),
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (focused) AmberLight else Snow.copy(alpha = .09f),
            contentColor = if (focused) Obsidian else Snow,
        ),
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    }
}
