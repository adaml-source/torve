package com.torve.android.ui.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.auth.AuthClient
import com.torve.presentation.pairing.TvPairingSignInViewModel
import org.koin.compose.koinInject

@Composable
internal fun AccountEntry(auth: AuthClient, onEmail: (Boolean) -> Unit, onSkip: () -> Unit,
                          onConnected: suspend () -> Unit, pairing: TvPairingSignInViewModel = koinInject()) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val session by pairing.state.collectAsState()
    val providers by produceState(initialValue = emptyList<String>(), auth) { value = auth.signInProviders() }
    var provider by remember { mutableStateOf<String?>(null) }
    var issue by remember { mutableStateOf(false) }
    val recent = remember { context.getSharedPreferences("entry", 0).getString("method", null) }
    LaunchedEffect(provider) { if (provider != null) pairing.start() }
    DisposableEffect(pairing) { onDispose { pairing.cancel() } }
    LaunchedEffect(session, provider) {
        val method = provider ?: return@LaunchedEffect
        when (session) {
            is TvPairingSignInViewModel.State.Active -> {
                val url = pairing.browserAddress(method)
                if (url == null || runCatching { uri.openUri(url) }.isFailure) {
                    issue = true; provider = null; pairing.cancel()
                }
            }
            is TvPairingSignInViewModel.State.SignedIn -> {
                context.getSharedPreferences("entry", 0).edit().putString("method", method).apply()
                onConnected()
            }
            is TvPairingSignInViewModel.State.Error, TvPairingSignInViewModel.State.Expired -> {
                issue = true; provider = null; pairing.cancel()
            }
            else -> Unit
        }
    }
    AccountEntryContent(providers, recent, provider != null,
        (session as? TvPairingSignInViewModel.State.Active)?.code, issue,
        onProvider = { issue = false; provider = it },
        onCancel = { provider = null; pairing.cancel() }, onEmail, onSkip)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountEntryContent(providers: List<String>, recent: String?, waiting: Boolean, code: String?,
                                 issue: Boolean, onProvider: (String) -> Unit, onCancel: () -> Unit,
                                 onEmail: (Boolean) -> Unit, onSkip: () -> Unit) {
    val uri = LocalUriHandler.current
    val gold = Color(0xffffca54)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xff04060b))) {
        val wide = maxWidth > maxHeight
        Image(painterResource(R.drawable.torve_horizon), null, contentScale = ContentScale.Crop,
            alignment = Alignment.CenterStart, modifier = Modifier.fillMaxWidth().fillMaxHeight(if (wide) 1f else .59f))
        Column(Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
            .widthIn(max = 470.dp).fillMaxWidth().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Image(painterResource(R.drawable.torve_wordmark), "Torve", modifier = Modifier.width(176.dp).height(66.dp))
            if (waiting) {
                Text(stringResource(R.string.phone_verify), color = Color.White)
                if (code != null) Text(code, style = MaterialTheme.typography.headlineMedium, color = gold)
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel), color = gold) }
            } else {
                if (issue) Text(stringResource(R.string.phone_failure), color = Color.White)
                providers.forEach { method ->
                    val apple = method == "apple"
                    Button(onClick = { onProvider(method) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                        Image(painterResource(if (apple) R.drawable.signin_apple else R.drawable.signin_google),
                            null, Modifier.size(if (apple) 32.dp else 20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(if (apple) R.string.phone_apple else R.string.phone_google),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            if (recent == method) Text(stringResource(R.string.phone_recent),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Button(onClick = { onEmail(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color.Black)) {
                    Text(stringResource(R.string.phone_email))
                }
                FilledTonalButton(onClick = { onEmail(true) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(stringResource(R.string.login_create_account))
                }
                TextButton(onClick = onSkip) { Text(stringResource(R.string.login_skip), color = Color.White) }
                FlowRow(horizontalArrangement = Arrangement.Center) {
                    for ((name, page) in listOf(R.string.settings_privacy_policy to "privacy", R.string.phone_terms to "terms")) {
                        TextButton(onClick = { runCatching { uri.openUri("https://www.torve.app/$page.html") } }) {
                            Text(stringResource(name), color = Color.LightGray)
                        }
                    }
                }
            }
        }
    }
}
