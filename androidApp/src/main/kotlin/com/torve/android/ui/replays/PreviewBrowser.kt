package com.torve.android.ui.replays

import android.content.Context
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.torve.data.replays.BrowseInput
import com.torve.data.replays.ReplayPlaybackActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One browser shared by every poster trailer. Creating and destroying a WebView holds the
 * main thread, and so the remote, for up to a few hundred milliseconds on a Fire TV.
 * Main thread only.
 */
internal object PreviewBrowser {
    private const val IDLE_MS = 60_000L
    private val scope = MainScope()
    private var spare: WebView? = null
    private var expiry: Job? = null
    private var warmed = false

    fun take(context: Context): WebView {
        expiry?.cancel()
        val ready = spare
        spare = null
        if (ready != null && ready.context === context) return ready.apply { onResume() }
        ready?.destroy()
        warmed = true
        return WebView(context)
    }

    fun giveBack(web: WebView) {
        (web.parent as? ViewGroup)?.removeView(web)
        if (spare != null) { web.destroy(); return }
        // The default client lets Android close the whole app when the renderer is reclaimed.
        web.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (spare === view) spare = null
                view.destroy()
                return true
            }
        }
        web.webChromeClient = null
        web.loadUrl("about:blank")
        web.onPause()
        spare = web
        expiry?.cancel()
        expiry = scope.launch {
            // A film needs the memory more than the next preview does.
            var waited = 0L
            while (waited < IDLE_MS && !ReplayPlaybackActivity.isActive) { delay(2_000L); waited += 2_000L }
            if (spare === web) { spare = null; web.destroy() }
        }
    }

    /** The first WebView starts the whole browser engine. Do that once, while the remote is still. */
    suspend fun warmUp(context: Context) {
        if (warmed) return
        delay(5_000L)
        // Loading the engine's code is most of the disk work and may run off the main thread.
        withContext(Dispatchers.IO) { runCatching { WebSettings.getDefaultUserAgent(context.applicationContext) } }
        BrowseInput.awaitPause(quietMs = 3_000L, limitMs = 600_000L)
        if (warmed || ReplayPlaybackActivity.isActive) return
        warmed = true
        runCatching { WebView(context) }.getOrNull()?.let(::giveBack)
    }
}
