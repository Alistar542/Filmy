package app.filmy.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Shows a web page inside the app, with a spinner while it loads and a retry screen if it can't.
 * Back steps through the page's history first, then leaves as usual.
 *
 * Only http and https addresses are opened; links to other apps (intent:, market: and so on) are ignored.
 * The page gets no bridge into the app and no access to local files.
 *
 *     WebPage("https://www.themoviedb.org/movie/550", Modifier.fillMaxSize())
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPage(url: String, modifier: Modifier = Modifier) {
    // Bumped to build a new web view after its process has died.
    var generation by remember { mutableIntStateOf(0) }

    key(url, generation) {
        var webView by remember { mutableStateOf<WebView?>(null) }
        var loading by remember { mutableStateOf(true) }
        var failure by remember { mutableStateOf<String?>(null) }
        var dead by remember { mutableStateOf(false) }
        var canGoBack by remember { mutableStateOf(false) }

        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { webView?.onPause() }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { webView?.onResume() }
        BackHandler(enabled = canGoBack && failure == null) { webView?.goBack() }
        // So a TV remote scrolls and clicks the page without having to move onto it first.
        LaunchedEffect(webView, failure) { if (failure == null) webView?.requestFocus() }

        Box(modifier.background(C.Bg)) {
            // A web view whose process has died must leave the screen.
            if (!dead) AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            allowFileAccess = false
                            allowContentAccess = false
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                !isWebAddress(request.url.scheme)

                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                loading = true
                                failure = null
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                loading = false
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                canGoBack = view.canGoBack()
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                // A missing picture or ad is not a failed page.
                                if (!request.isForMainFrame) return
                                loading = false
                                failure = error.description?.toString() ?: "The page didn't load."
                                view.clearFocus()
                            }

                            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                webView = null
                                loading = false
                                dead = true
                                failure = "The page stopped working."
                                return true
                            }
                        }
                        if (isWebAddress(android.net.Uri.parse(url).scheme)) {
                            loadUrl(url)
                        } else {
                            loading = false
                            failure = "Only web addresses can be opened here."
                        }
                        webView = this
                    }
                },
                // Destroyed only once it is out of the window.
                onRelease = { it.stopLoading(); (it.parent as? ViewGroup)?.removeView(it); it.destroy(); if (webView === it) webView = null },
            )

            if (loading) LoadingState()
            failure?.let { message ->
                ErrorState(
                    message,
                    onRetry = { if (dead) generation++ else { failure = null; webView?.reload() } },
                    modifier = Modifier.background(C.Bg),
                )
            }
        }
    }
}

private fun isWebAddress(scheme: String?) =
    scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)
