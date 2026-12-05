package it.mediapp.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.Window
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONException

private const val MAX_WEB_CANDIDATES = 10
private const val MAX_CANDIDATE_LENGTH = 8_192
private const val MAX_SCAN_RESPONSE_LENGTH = 100_000
private const val SCAN_TIMEOUT_MILLIS = 5_000L
private const val PAGE_TIMEOUT_MILLIS = 25_000L

internal const val WEB_SESSION_VIDEO_SAMPLER = VIDEO_DOM_SAMPLER_SCRIPT

internal fun allowsWebSessionNavigation(initialPage: HttpUrl, destination: String): Boolean {
    if (!MediaUrlPolicy.allows(initialPage)) return false
    val target = MediaUrlPolicy.parse(destination.substringBefore('#')) ?: return false
    return MediaUrlPolicy.sameOrigin(target, initialPage)
}

internal fun webSessionCanAnalyzeWithoutBrowser(rendererGone: Boolean, message: Int?): Boolean =
    rendererGone || message == R.string.web_session_page_timeout || message == R.string.web_session_scan_timeout

internal fun decodeWebSessionCandidates(raw: String?): List<HttpUrl> {
    if (raw == null || raw.length > MAX_SCAN_RESPONSE_LENGTH) return emptyList()
    val candidates = try {
        JSONArray(raw)
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until minOf(candidates.length(), MAX_WEB_CANDIDATES))
        .mapNotNull { index ->
            val url = candidates.opt(index) as? String ?: return@mapNotNull null
            if (url.length > MAX_CANDIDATE_LENGTH) null else MediaUrlPolicy.parse(url)
        }
        .distinct()
}

@Composable
internal fun WebSessionScreen(
    pageUrl: HttpUrl,
    window: Window,
    onDismiss: () -> Unit,
    onCandidates: (List<HttpUrl>, String?, HttpUrl) -> Unit,
    modifier: Modifier = Modifier,
    fallbackMessage: Int? = null,
    scanOnOpen: Boolean = false,
    savedPage: Bundle? = null,
    onSavePage: (Bundle) -> Unit = {},
    onAnalyzeWithoutBrowser: ((HttpUrl) -> Unit)? = null,
    fixtureResponse: ((WebResourceRequest) -> WebResourceResponse?)? = null,
) {
    var session by remember(pageUrl) { mutableStateOf(WebSessionState(pageUrl)) }
    val state = session
    key(state) {
        val latestCandidates by rememberUpdatedState(onCandidates)
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val fullscreen = remember(window, pageUrl) { WebFullscreenHost(window) }
        val closePage = {
            state.savePage()?.let(onSavePage)
            onDismiss()
        }
        BackHandler {
            if (fullscreen.active) fullscreen.hide()
            else if (!state.goBack()) closePage()
        }
        LaunchedEffect(state.loading, state.navigation) {
            if (state.loading) {
                delay(PAGE_TIMEOUT_MILLIS)
                state.view?.stopLoading()
                state.loadFailed(R.string.web_session_page_timeout)
            }
        }

        DisposableEffect(lifecycle, state) {
            val observer = LifecycleEventObserver { _, event ->
                if (!state.rendererGone) {
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> state.view?.onResume()
                        Lifecycle.Event.ON_PAUSE -> {
                            fullscreen.hide()
                            state.view?.onPause()
                        }
                        else -> Unit
                    }
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                fullscreen.hide()
            }
        }

        val activeScan = state.activeScan
        LaunchedEffect(activeScan) {
            if (activeScan != null) {
                delay(SCAN_TIMEOUT_MILLIS)
                state.scanTimedOut(activeScan)
            }
        }

        val scanPage = {
            state.scan { urls, title, sourcePage ->
                state.savePage()?.let(onSavePage)
                latestCandidates(urls, title, sourcePage)
            }
        }
        var automaticallyScanned by remember { mutableStateOf(false) }
        LaunchedEffect(scanOnOpen, state.ready) {
            if (scanOnOpen && state.ready && !automaticallyScanned) {
                automaticallyScanned = true
                scanPage()
            }
        }

        Column(modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pageUrl.host,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    state.title?.takeUnless { it.equals(pageUrl.host, ignoreCase = true) }?.let { title ->
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                TextButton(onClick = closePage) { Text(stringResource(R.string.web_session_close)) }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Button(
                    onClick = scanPage,
                    enabled = state.ready && activeScan == null,
                ) {
                    Text(stringResource(R.string.web_session_scan))
                }
            }
            if (state.canGoBack || state.canRetry || state.rendererGone) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    if (state.canGoBack) {
                        TextButton(onClick = { state.goBack() }) {
                            Text(stringResource(R.string.web_session_back))
                        }
                    }
                    if (state.canRetry || state.rendererGone) {
                        TextButton(onClick = {
                            if (state.rendererGone) session = WebSessionState(pageUrl, state.currentPage)
                            else state.reload()
                        }) {
                            Text(stringResource(R.string.web_session_reload))
                        }
                    }
                }
            }
            val canAnalyzeWithoutBrowser = webSessionCanAnalyzeWithoutBrowser(state.rendererGone, state.message)
            if (canAnalyzeWithoutBrowser && onAnalyzeWithoutBrowser != null) {
                val page = MediaUrlPolicy.parse(state.currentPage.substringBefore('#'))
                    ?.takeIf { MediaUrlPolicy.sameOrigin(pageUrl, it) }
                if (page != null) {
                    TextButton(
                        onClick = { onAnalyzeWithoutBrowser(page) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text(stringResource(R.string.web_session_analyze_without_browser))
                    }
                }
            }
            if (state.loading || activeScan != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            (state.message ?: fallbackMessage)?.let { message ->
                Text(
                    text = stringResource(message),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!state.rendererGone) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        createSessionView(context, pageUrl, state, fullscreen, fixtureResponse).also { view ->
                            state.view = view
                            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
                            if (MediaUrlPolicy.allows(pageUrl)) {
                                val restored = state.restartPage == null && savedPage?.let(view::restoreState) != null
                                if (!restored) view.loadUrl(state.currentPage)
                                state.updateHistory(view)
                            } else {
                                state.loadFailed(R.string.web_session_navigation_blocked)
                            }
                        }
                    },
                    onRelease = state::release,
                )
            }
        }
    }
}

private class WebSessionState(
    private val initialPage: HttpUrl,
    val restartPage: String? = null,
) {
    var view: WebView? = null
    var navigation by mutableStateOf(0)
        private set
    var currentPage = restartPage ?: initialPage.toString()
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canRetry by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var rendererGone by mutableStateOf(false)
        private set
    var activeScan by mutableStateOf<Any?>(null)
        private set

    fun pageStarted() {
        navigation++
        canRetry = false
        activeScan = null
        ready = false
        loading = true
        message = null
        title = null
    }

    fun updateHistory(view: WebView) {
        val history = view.copyBackForwardList()
        val previous = history.currentIndex - 1
        canGoBack = previous >= 0 && allowsWebSessionNavigation(initialPage, history.getItemAtIndex(previous).url)
        val page = view.url
        if (page != null && allowsWebSessionNavigation(initialPage, page)) currentPage = page
    }

    fun goBack(): Boolean {
        val current = view ?: return false
        if (rendererGone) return false
        updateHistory(current)
        if (!canGoBack) return false
        activeScan = null
        current.goBack()
        return true
    }

    fun reload() {
        val current = view ?: return
        if (rendererGone) return
        val page = current.url
        if (page != null && allowsWebSessionNavigation(initialPage, page)) current.reload()
        else current.loadUrl(initialPage.toString())
    }

    fun savePage(): Bundle? {
        val current = view ?: return null
        if (rendererGone) return null
        return Bundle().takeIf { current.saveState(it) != null }
    }

    fun pageFinished(pageTitle: String?) {
        if (loading) {
            loading = false
            ready = true
            updateTitle(pageTitle)
        }
    }

    fun updateTitle(pageTitle: String?) {
        if (ready) title = sanitizeWebPageTitle(pageTitle)
    }

    fun navigationBlocked() {
        message = R.string.web_session_navigation_blocked
    }

    fun loadFailed(reason: Int = R.string.web_session_load_failed) {
        activeScan = null
        loading = false
        ready = false
        canRetry = !rendererGone
        message = reason
        title = null
    }

    fun rendererExited() {
        rendererGone = true
        canGoBack = false
        loadFailed(R.string.web_session_renderer_exited)
    }

    fun scan(onCandidates: (List<HttpUrl>, String?, HttpUrl) -> Unit) {
        val activeView = view ?: return
        val page = activeView.url ?: return
        val sourcePage = MediaUrlPolicy.parse(page.substringBefore('#')) ?: return
        if (!ready || activeScan != null || !MediaUrlPolicy.sameOrigin(initialPage, sourcePage)) return
        val scan = Any()
        activeScan = scan
        message = null
        // The script is constant. The page's result is untrusted and conveys URLs only.
        activeView.evaluateJavascript(WEB_SESSION_VIDEO_SAMPLER) { raw ->
            if (view !== activeView || activeScan !== scan || activeView.url != page) return@evaluateJavascript
            activeScan = null
            val candidates = decodeWebSessionCandidates(raw)
            if (candidates.isEmpty()) {
                message = R.string.web_session_no_candidates
            } else {
                updateTitle(activeView.title)
                onCandidates(candidates, title, sourcePage)
            }
        }
    }

    fun scanTimedOut(scan: Any) {
        if (activeScan === scan) {
            activeScan = null
            message = R.string.web_session_scan_timeout
        }
    }

    fun release(view: WebView) {
        activeScan = null
        this.view = null
        if (!rendererGone) view.stopLoading()
        view.destroy()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
internal fun configureWebSessionSettings(view: WebView) {
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        allowFileAccessFromFileURLs = false
        allowUniversalAccessFromFileURLs = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        safeBrowsingEnabled = true
        mediaPlaybackRequiresUserGesture = true
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(true)
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
}

internal class WebSessionChromeClient(
    private val fullscreen: WebFullscreenHost? = null,
    private val onTitleReceived: (WebView, String?) -> Unit = { _, _ -> },
) : WebChromeClient() {
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) =
        false

    override fun onPermissionRequest(request: PermissionRequest) = request.deny()

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        fullscreen?.show(view, callback) ?: callback.onCustomViewHidden()
    }

    override fun onHideCustomView() {
        fullscreen?.hide()
    }

    override fun onReceivedTitle(view: WebView, title: String?) = onTitleReceived(view, title)
}

private fun createSessionView(
    context: Context,
    pageUrl: HttpUrl,
    state: WebSessionState,
    fullscreen: WebFullscreenHost,
    fixtureResponse: ((WebResourceRequest) -> WebResourceResponse?)?,
): WebView = WebView(context).apply {
    configureWebSessionSettings(this)
    webChromeClient = WebSessionChromeClient(fullscreen) { view, title ->
        val currentPage = view.url
        if (currentPage != null && allowsWebSessionNavigation(pageUrl, currentPage)) {
            state.updateTitle(title)
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val destination = request.url.toString()
            if (!request.isForMainFrame) return !allowsWebResource(destination)
            val allowed = allowsWebSessionNavigation(pageUrl, destination)
            if (!allowed) state.navigationBlocked()
            return !allowed
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val destination = request.url.toString()
            val allowed = if (request.isForMainFrame) {
                allowsWebSessionNavigation(pageUrl, destination)
            } else {
                allowsWebResource(destination)
            }
            return if (allowed) fixtureResponse?.invoke(request) else WebResourceResponse(
                "text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()),
            )
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            state.pageStarted()
            if (!allowsWebSessionNavigation(pageUrl, url)) {
                state.loadFailed(R.string.web_session_navigation_blocked)
                view.stopLoading()
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (allowsWebSessionNavigation(pageUrl, url)) state.updateHistory(view)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == view.url && allowsWebSessionNavigation(pageUrl, url)) {
                state.updateHistory(view)
                state.pageFinished(view.title)
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) state.loadFailed()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            val reason = when (response.statusCode) {
                401, 403, 451 -> R.string.web_session_access_denied
                else -> R.string.web_session_load_failed
            }
            state.loadFailed(reason)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (error.url == view.url || error.url == view.originalUrl) state.loadFailed()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            fullscreen.hide()
            state.rendererExited()
            return true
        }
    }
}

internal fun allowsWebResource(destination: String): Boolean =
    destination == "about:srcdoc" ||
        destination.startsWith("data:", ignoreCase = true) || destination.startsWith("blob:", ignoreCase = true) ||
        MediaUrlPolicy.parse(destination.substringBefore('#')) != null
