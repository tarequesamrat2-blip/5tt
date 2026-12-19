package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.BrowserBookmarkDoc
import com.example.data.BrowserHistoryDoc
import com.example.data.UserWorkspaceDoc
import com.example.ui.BrowserTab
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.MonoTextStyles
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SlateCard
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

/**
 * Isolated HTTPS-first Research Browser.
 * Security guarantees:
 * - No unrestricted @JavascriptInterface bridge injected.
 * - Cookies/tokens/session data are never read or sent to the AI backend.
 * - Enforces HTTPS-first navigation & domain allowlist/blocklist controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    tabs: List<BrowserTab>,
    activeTabIndex: Int,
    workspace: UserWorkspaceDoc?,
    bookmarks: List<BrowserBookmarkDoc>,
    history: List<BrowserHistoryDoc>,
    onNewTab: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onUpdateTab: (url: String?, title: String?, isLoading: Boolean?, progress: Int?) -> Unit,
    onAddBookmark: (title: String, url: String) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onRecordHistory: (title: String, url: String, host: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTab = tabs.getOrElse(activeTabIndex) { BrowserTab() }
    var addressInput by remember(activeTab.id, activeTab.url) { mutableStateOf(activeTab.url) }
    var policyError by remember { mutableStateOf<String?>(null) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }

    val webViews = remember { mutableMapOf<String, WebView>() }

    LaunchedEffect(tabs) {
        val activeIds = tabs.map { it.id }.toSet()
        val staleIds = webViews.keys.filter { it !in activeIds }
        staleIds.forEach { id ->
            webViews.remove(id)?.apply {
                stopLoading()
                destroy()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViews.values.forEach { wv ->
                wv.stopLoading()
                wv.destroy()
            }
            webViews.clear()
        }
    }

    fun evaluateUrlSecurity(raw: String): Result<String> {
        val trimmed = raw.trim()
        val normalized = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> {
                if (workspace?.httpsOnlyBrowser != false) {
                    "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
                } else trimmed
            }
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
        }

        val parsed = Uri.parse(normalized)
        val scheme = parsed.scheme?.lowercase().orEmpty()
        if (scheme != "https" && (workspace?.httpsOnlyBrowser != false || scheme != "http")) {
            return Result.failure(IllegalArgumentException("Blocked unsafe scheme '$scheme'. HTTPS-first navigation is enforced."))
        }
        val host = parsed.host?.lowercase().orEmpty()
        if (host.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid destination URL."))
        }
        val blocked = workspace?.blockedDomains.orEmpty().map { it.lowercase().trim() }.filter { it.isNotBlank() }
        if (blocked.any { host == it || host.endsWith(".$it") }) {
            return Result.failure(IllegalArgumentException("Domain '$host' is blocked by your Browser Security Policy."))
        }
        if (workspace?.domainPolicyMode == "ALLOWLIST_ONLY") {
            val allowed = workspace.allowedDomains.map { it.lowercase().trim() }.filter { it.isNotBlank() }
            if (allowed.none { host == it || host.endsWith(".$it") }) {
                return Result.failure(IllegalArgumentException("Domain '$host' is not in your Allowlist."))
            }
        }
        return Result.success(normalized)
    }

    fun navigateTo(raw: String) {
        evaluateUrlSecurity(raw)
            .onSuccess { safeUrl ->
                policyError = null
                addressInput = safeUrl
                onUpdateTab(safeUrl, null, true, 10)
                webViews[activeTab.id]?.loadUrl(safeUrl)
            }
            .onFailure { err ->
                policyError = err.message
            }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
    ) {
        // Multi-Tab Strip
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(GraphiteSurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(tabs) { idx, tab ->
                val selected = idx == activeTabIndex
                Surface(
                    color = if (selected) SlateCard else ObsidianBlack,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .border(1.dp, if (selected) ElectricCyan else HairlineBorder, RoundedCornerShape(8.dp))
                        .clickable { onSelectTab(idx) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 10.dp, end = 2.dp)
                    ) {
                        Text(
                            text = tab.title.take(16),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) ElectricCyan else TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (tabs.size > 1) {
                            IconButton(onClick = { onCloseTab(idx) }) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Close tab",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            Box(modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }
            item {
                IconButton(
                    onClick = onNewTab,
                    modifier = Modifier.testTag("browser_new_tab_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "New tab", tint = ElectricCyan)
                }
            }
        }

        // URL Address Bar & Navigation Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(GraphiteSurface)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { webViews[activeTab.id]?.goBack() },
                modifier = Modifier.testTag("browser_back_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            IconButton(
                onClick = { webViews[activeTab.id]?.goForward() },
                modifier = Modifier.testTag("browser_forward_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
            }
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = "HTTPS status",
                        tint = if (activeTab.url.startsWith("https://")) ProfitEmerald else WarningAmber,
                        modifier = Modifier.size(16.dp)
                    )
                },
                placeholder = { Text("Enter HTTPS URL or search", style = MaterialTheme.typography.bodySmall) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                textStyle = MonoTextStyles.Caption,
                modifier = Modifier
                    .weight(1f)
                    .testTag("browser_url_input")
            )
            IconButton(
                onClick = { navigateTo(addressInput) },
                modifier = Modifier.testTag("browser_go_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Go to URL", tint = ElectricCyan)
            }
            IconButton(
                onClick = { webViews[activeTab.id]?.reload() },
                modifier = Modifier.testTag("browser_refresh_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        }

        // Security & Bookmarks Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SlateCard)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Isolated Session • No AI Cookie Access • ${if (workspace?.domainPolicyMode == "ALLOWLIST_ONLY") "Allowlist Mode" else "HTTPS-First"}",
                style = MonoTextStyles.Caption,
                color = ProfitEmerald,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row {
                IconButton(
                    onClick = { onAddBookmark(activeTab.title, activeTab.url) },
                    modifier = Modifier.testTag("browser_add_bookmark_button")
                ) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = "Save bookmark", tint = ElectricCyan, modifier = Modifier.size(20.dp))
                }
                IconButton(
                    onClick = { showBookmarksSheet = true },
                    modifier = Modifier.testTag("browser_bookmarks_button")
                ) {
                    Icon(Icons.Filled.Bookmarks, contentDescription = "Open bookmarks", modifier = Modifier.size(20.dp))
                }
                IconButton(
                    onClick = { showHistorySheet = true },
                    modifier = Modifier.testTag("browser_history_button")
                ) {
                    Icon(Icons.Filled.History, contentDescription = "Open history", modifier = Modifier.size(20.dp))
                }
            }
        }

        if (activeTab.isLoading) {
            LinearProgressIndicator(
                progress = { (activeTab.progress.coerceIn(5, 100)) / 100f },
                color = ElectricCyan,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }

        if (policyError != null) {
            Surface(
                color = LossCrimson.copy(alpha = 0.2f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = policyError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = LossCrimson,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // Secure Android WebView
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            var webViewInitError by remember(activeTab.id) { mutableStateOf<String?>(null) }
            if (webViewInitError != null) {
                Surface(
                    color = GraphiteSurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Browser Engine Unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            color = LossCrimson
                        )
                        Text(
                            text = "Android System WebView failed to initialize on this device: ${webViewInitError.orEmpty()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                androidx.compose.runtime.key(activeTab.id) {
                    AndroidView(
                        factory = { ctx ->
                            runCatching {
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    settings.setSupportZoom(true)
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    runCatching {
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                    }

                                    webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString() ?: return true
                                    val check = evaluateUrlSecurity(target)
                                    return if (check.isFailure) {
                                        policyError = check.exceptionOrNull()?.message
                                        true
                                    } else {
                                        val safe = check.getOrThrow()
                                        if (safe != target) {
                                            view?.loadUrl(safe)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    url?.let {
                                        addressInput = it
                                        onUpdateTab(it, null, true, 20)
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val title = view?.title?.ifBlank { url ?: "Page" } ?: "Page"
                                    val safeUrl = url ?: activeTab.url
                                    onUpdateTab(safeUrl, title, false, 100)
                                    val host = Uri.parse(safeUrl).host.orEmpty()
                                    if (safeUrl.startsWith("https://") && host.isNotBlank()) {
                                        onRecordHistory(title, safeUrl, host)
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    onUpdateTab(null, null, newProgress < 100, newProgress)
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) {
                                        onUpdateTab(null, title, null, null)
                                    }
                                }
                            }

                                    webViews[activeTab.id] = this
                                    loadUrl(activeTab.url)
                                }
                            }.getOrElse { err ->
                                webViewInitError = err.message ?: err::class.java.simpleName
                                android.view.View(ctx)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    if (showBookmarksSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBookmarksSheet = false },
            containerColor = GraphiteSurface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Saved Research Bookmarks", style = MaterialTheme.typography.titleMedium)
                if (bookmarks.isEmpty()) {
                    Text("No bookmarks yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(bookmarks, key = { it.id }) { bm ->
                            Surface(
                                color = SlateCard,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showBookmarksSheet = false
                                        navigateTo(bm.url)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(bm.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(bm.url, style = MonoTextStyles.Caption, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete bookmark", tint = LossCrimson)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = GraphiteSurface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Browsing History (Metadata Only)", style = MaterialTheme.typography.titleMedium)
                if (history.isEmpty()) {
                    Text("No browsing history yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.height(280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(history, key = { it.id }) { entry ->
                            Surface(
                                color = SlateCard,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showHistorySheet = false
                                        navigateTo(entry.url)
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${entry.host} • ${entry.url}", style = MonoTextStyles.Caption, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
