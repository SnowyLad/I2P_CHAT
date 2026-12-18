@file:OptIn(ExperimentalMaterial3Api::class)

package org.i2pchat.ui

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.i2pchat.R
import org.i2pchat.core.Bookmark
import org.i2pchat.net.normalizeI2pUrl
import org.i2pchat.net.LocalProxyVerifier
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

private const val ASSET_HOST = "appassets.androidplatform.net"

private fun allowedRemoteUri(uri: Uri): Boolean =
    uri.scheme?.lowercase() in setOf("http", "https") &&
        uri.host?.lowercase()?.endsWith(".i2p") == true &&
        uri.userInfo == null

@Composable
fun I2pBrowserScreen(vm: MainVM) {
    val context = LocalContext.current
    val proxyPort = vm.uiPreferences.proxyPort
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    var proxyReady by remember(proxyPort) { mutableStateOf(false) }
    var proxyError by remember(proxyPort) { mutableStateOf<String?>(null) }
    var address by remember { mutableStateOf("http://notbob.i2p/") }
    var search by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val browser = remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(proxyPort) {
        proxyReady = false
        proxyError = null
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            proxyError = context.getString(R.string.proxy_feature_unavailable)
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) { LocalProxyVerifier.verifyI2pHttpProxy(proxyPort) }
        if (result.isFailure) {
            proxyError = context.getString(R.string.proxy_unavailable)
            return@LaunchedEffect
        }
        suspendCancellableCoroutine { continuation ->
            ProxyController.getInstance().setProxyOverride(
                ProxyConfig.Builder()
                    .removeImplicitRules()
                    .addProxyRule("http://127.0.0.1:$proxyPort")
                    .build(),
                ContextCompat.getMainExecutor(context),
                Runnable {
                    if (continuation.isActive) continuation.resume(Unit)
                    else ProxyController.getInstance().clearProxyOverride(ContextCompat.getMainExecutor(context), Runnable {})
                },
            )
        }
        proxyReady = true
    }

    DisposableEffect(Unit) {
        onDispose {
            browser.value?.stopLoading()
            browser.value?.destroy()
            browser.value = null
            ProxyController.getInstance().clearProxyOverride(ContextCompat.getMainExecutor(context), Runnable {})
        }
    }

    val filteredBookmarks = remember(bookmarks, search) {
        val term = search.trim()
        if (term.isEmpty()) bookmarks else bookmarks.filter {
            it.title.contains(term, ignoreCase = true) || it.url.contains(term, ignoreCase = true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.i2p_browser)) },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val safeUrl = normalizeI2pUrl(address)
                        if (safeUrl == null) message = context.getString(R.string.invalid_i2p_address)
                        else {
                            val title = Uri.parse(safeUrl).host.orEmpty()
                            message = if (vm.addBookmark(title, safeUrl)) context.getString(R.string.bookmark_saved)
                            else context.getString(R.string.bookmark_exists)
                        }
                    }) {
                        Icon(Icons.Filled.BookmarkAdd, contentDescription = stringResource(R.string.save_bookmark))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it; message = null },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.address)) },
                trailingIcon = {
                    IconButton(onClick = {
                        val safeUrl = normalizeI2pUrl(address)
                        if (safeUrl == null) message = context.getString(R.string.invalid_i2p_address)
                        else if (!proxyReady) message = proxyError ?: context.getString(R.string.proxy_checking)
                        else browser.value?.loadUrl(safeUrl)
                    }) {
                        Icon(Icons.Filled.OpenInBrowser, contentDescription = stringResource(R.string.open))
                    }
                },
            )
            when {
                proxyReady -> Text("HTTP proxy verified through 127.0.0.1:$proxyPort", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                proxyError != null -> Text(proxyError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                else -> Text(stringResource(R.string.proxy_checking), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.address_index_deferred), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.search_bookmarks)) },
            )
            if (bookmarks.isEmpty()) {
                Text(stringResource(R.string.no_bookmarks), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.bookmarks), style = MaterialTheme.typography.titleSmall)
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(filteredBookmarks, key = Bookmark::id) { bookmark ->
                        BookmarkRow(
                            bookmark = bookmark,
                            onOpen = {
                                address = bookmark.url
                                if (proxyReady) browser.value?.loadUrl(bookmark.url)
                                else message = proxyError ?: context.getString(R.string.proxy_checking)
                            },
                            onDelete = { vm.removeBookmark(bookmark.id) },
                        )
                    }
                }
            }
            if (proxyReady) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        val assetLoader = WebViewAssetLoader.Builder()
                            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
                            .build()
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.allowFileAccessFromFileURLs = false
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val local = assetLoader.shouldInterceptRequest(request.url)
                                    if (local != null) return local
                                    if (allowedRemoteUri(request.url)) return null
                                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    !allowedRemoteUri(request.url)
                            }
                            browser.value = this
                        }
                    },
                    update = { browser.value = it },
                )
            }
        }
    }
}

@Composable
private fun BookmarkRow(bookmark: Bookmark, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(bookmark.title, style = MaterialTheme.typography.titleSmall)
            Text(bookmark.url, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = onOpen) {
            Icon(Icons.Filled.OpenInBrowser, contentDescription = stringResource(R.string.open))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.delete))
        }
    }
}
