package app.mnemora.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import app.mnemora.ui.LoomTheme
import java.time.ZoneId
import java.util.UUID

/**
 * Built-in browser that records every exact URL — including in-page SPA navigations
 * (such as YouTube Shorts and Instagram Reels) via doUpdateVisitedHistory + history hooks.
 *
 * Note: Google blocks OAuth sign-in inside embedded WebViews; use "External" when signing in.
 */
class MnemoraBrowserActivity : ComponentActivity() {

    private lateinit var store: AppSwitchStore
    private var webViewRef: WebView? = null
    private var activePageItem: ScreenItemRecord? = null
    private var lastRecordedUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        store = AppSwitchStore.get(this)

        val initialUrl = intent?.getStringExtra(EXTRA_URL)
            ?.takeIf { BrowserAndLinkRules.isSafeWebUrl(it) }
            ?: "https://duckduckgo.com"

        setContent {
            val themeMode by store.themeMode.collectAsState()
            LoomTheme(mode = themeMode) {
                var addressInput by remember { mutableStateOf(initialUrl) }
                var pageTitle by remember { mutableStateOf("") }

                BackHandler {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) wv.goBack() else finish()
                }

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .imePadding(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                label = { Text("Exact URL (recorded)") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        val normalized = normalizeUrl(addressInput)
                                        webViewRef?.loadUrl(normalized)
                                    }
                                ),
                            )
                            Button(
                                onClick = {
                                    val normalized = normalizeUrl(addressInput)
                                    webViewRef?.loadUrl(normalized)
                                }
                            ) {
                                Text("Go")
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(onClick = { webViewRef?.goBack() }) { Text("Back") }
                            OutlinedButton(onClick = { webViewRef?.reload() }) { Text("Reload") }
                            OutlinedButton(
                                onClick = {
                                    val current = webViewRef?.url ?: addressInput
                                    openInExternalBrowser(current)
                                }
                            ) { Text("External") }
                            OutlinedButton(onClick = { finish() }) { Text("Close") }
                        }

                        if (pageTitle.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = pageTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                                )
                            }
                        }

                        AndroidView(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = true
                                    addJavascriptInterface(
                                        object {
                                            @JavascriptInterface
                                            fun onUrlChanged(url: String?, title: String?) {
                                                runOnUiThread {
                                                    if (!url.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(url)) {
                                                        addressInput = url
                                                        if (!title.isNullOrBlank()) pageTitle = title
                                                        recordVisitedUrl(url, title)
                                                    }
                                                }
                                            }
                                        },
                                        "MnemoraUrlBridge",
                                    )
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val uri = request?.url ?: return false
                                            val scheme = uri.scheme?.lowercase()
                                            return scheme != "http" && scheme != "https"
                                        }

                                        override fun doUpdateVisitedHistory(
                                            view: WebView?,
                                            url: String?,
                                            isReload: Boolean,
                                        ) {
                                            super.doUpdateVisitedHistory(view, url, isReload)
                                            if (!url.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(url)) {
                                                addressInput = url
                                                val t = view?.title
                                                if (!t.isNullOrBlank()) pageTitle = t
                                                recordVisitedUrl(url, t)
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            if (!url.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(url)) {
                                                addressInput = url
                                                val t = view?.title
                                                if (!t.isNullOrBlank()) pageTitle = t
                                                recordVisitedUrl(url, t)
                                            }
                                            // Hook SPA pushState / replaceState / popstate to catch Shorts/Reels route changes.
                                            view?.evaluateJavascript(SPA_URL_HOOK_JS, null)
                                        }
                                    }
                                    webViewRef = this
                                    loadUrl(initialUrl)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        closeActivePage(System.currentTimeMillis())
        webViewRef?.destroy()
        webViewRef = null
        super.onDestroy()
    }

    private fun recordVisitedUrl(rawUrl: String, title: String?) {
        if (store.isPaused()) return
        val url = BrowserAndLinkRules.cleanCanonicalUrl(rawUrl) ?: rawUrl
        if (url == lastRecordedUrl) return
        val nowMs = System.currentTimeMillis()
        closeActivePage(nowMs)
        lastRecordedUrl = url

        val newItem = ScreenItemRecord(
            id = "web-${nowMs}-${UUID.randomUUID().toString().take(8)}",
            eventKind = "screen_item",
            contentType = BrowserAndLinkRules.classifyVisitedUrlContentType(url),
            packageName = packageName,
            appLabel = "Mnemora Browser",
            title = title?.takeIf { it.isNotBlank() } ?: url,
            caption = null,
            accountOrChannel = null,
            folder = null,
            fileName = null,
            urlOrDeepLink = url,
            linkOrigin = "browser",
            searchWords = null,
            startTimeMs = nowMs,
            endTimeMs = null,
            timezoneId = ZoneId.systemDefault().id,
            sourceOrigin = "browser",
            uniqueImageId = null,
            encryptedSnapshotPath = null,
            mediaDurationMs = null,
            mediaPositionMs = null,
            skimmed = false,
            uncertain = false,
        )
        activePageItem = newItem
        store.upsertScreenItem(newItem)
        // If this exact URL belongs to YouTube, Instagram, Facebook, LinkedIn, Pinterest, Reddit, etc.,
        // also attach it to the most recent unlinked item from that app so tapping it opens the exact content.
        BrowserAndLinkRules.extractShareableSocialUrl(url)?.let { (exactUrl, appLabel) ->
            store.attachExactLinkToRecentItem(exactUrl, appLabel, nowMs, windowMs = 2 * 60 * 60_000L)
        }
    }

    private fun closeActivePage(endTimeMs: Long) {
        val prev = activePageItem ?: return
        store.upsertScreenItem(
            prev.copy(
                endTimeMs = endTimeMs.coerceAtLeast(prev.startTimeMs),
                skimmed = ScreenItemRules.isSkimmed(prev.startTimeMs, endTimeMs),
            )
        )
        activePageItem = null
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
        }
    }

    private fun openInExternalBrowser(url: String) {
        if (!BrowserAndLinkRules.isSafeWebUrl(url)) return
        val externalPkg = LinkInterceptorActivity.resolvePreferredExternalBrowser(this, store.getPreferredBrowserPackage())
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (externalPkg != null) setPackage(externalPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    companion object {
        const val EXTRA_URL = "extra_url"

        private const val SPA_URL_HOOK_JS = """
            (function() {
              if (window.__mnemoraUrlHooked) return;
              window.__mnemoraUrlHooked = true;
              function notify() {
                try { MnemoraUrlBridge.onUrlChanged(location.href, document.title || ''); } catch (e) {}
              }
              var push = history.pushState;
              history.pushState = function() {
                var r = push.apply(this, arguments);
                setTimeout(notify, 60);
                return r;
              };
              var replace = history.replaceState;
              history.replaceState = function() {
                var r = replace.apply(this, arguments);
                setTimeout(notify, 60);
                return r;
              };
              window.addEventListener('popstate', notify);
            })();
        """

        fun open(context: Context, url: String) {
            val intent = Intent(context, MnemoraBrowserActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
