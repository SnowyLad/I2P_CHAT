package org.i2pchat.ui

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import org.i2pchat.Engine
import org.json.JSONArray
import org.json.JSONObject

private const val ASSET_HOST = "appassets.androidplatform.net"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebInterfaceScreen(vm: MainVM) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("I2P Chat · Web") },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors()
            )
        }
    ) { padding ->
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(padding),
            factory = { context ->
                val loader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                    .build()
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.allowFileAccessFromFileURLs = false
                    settings.allowUniversalAccessFromFileURLs = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    addJavascriptInterface(ChatWebBridge(vm.e), "I2PChat")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                            loader.shouldInterceptRequest(request.url)

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            return request.url.host != ASSET_HOST || request.url.scheme != "https"
                        }
                    }
                    loadUrl("https://$ASSET_HOST/assets/index.html")
                }
            },
            update = { }
        )
    }
}

/**
 * Bridge is exposed only to the bundled appassets origin. It intentionally offers
 * narrow chat operations, never arbitrary socket/file access or generic Java reflection.
 */
class ChatWebBridge(private val engine: Engine) {
    @JavascriptInterface
    fun getSnapshot(): String = runCatching {
        val out = JSONObject()
        out.put("state", engine.net.value.name)
        out.put("detail", engine.netDetail.value)
        out.put("address", engine.myAddr.value)
        out.put("nick", engine.cfg().nick)
        out.put("fingerprint", engine.fingerprint)
        val contacts = JSONArray()
        val last = engine.db.lastMessages()
        val unread = engine.db.unread()
        val public = JSONObject().apply {
            put("id", "0"); put("name", "القناة العامة"); put("status", 1)
            put("preview", last[0L]?.text ?: "قناة IRC عامة")
            put("unread", unread[0L] ?: 0); put("public", true)
        }
        contacts.put(public)
        engine.db.contacts().forEach { contact ->
            contacts.put(JSONObject().apply {
                put("id", contact.id.toString())
                put("name", contact.name)
                put("status", contact.status)
                put("preview", last[contact.id]?.let { if (it.kind == 0) it.text else if (it.kind == 1) "📎 ${it.fname}" else "🎙 رسالة صوتية" } ?: "")
                put("unread", unread[contact.id] ?: 0)
                put("public", false)
            })
        }
        out.put("contacts", contacts)
        out.toString()
    }.getOrElse { JSONObject().put("error", it.message ?: "bridge error").toString() }

    @JavascriptInterface
    fun getMessages(conversation: String): String = runCatching {
        val id = conversation.toLongOrNull() ?: 0L
        val arr = JSONArray()
        engine.db.messages(id).forEach { msg ->
            arr.put(JSONObject().apply {
                put("id", msg.id.toString())
                put("text", msg.text)
                put("sender", msg.sender)
                put("out", msg.out)
                put("kind", msg.kind)
                put("fileName", msg.fname)
                put("timestamp", msg.ts)
                put("state", msg.state)
            })
        }
        arr.toString()
    }.getOrElse { "[]" }

    @JavascriptInterface
    fun sendText(conversation: String, text: String): String {
        val id = conversation.toLongOrNull() ?: return "invalid conversation"
        if (text.isBlank() || text.length > 4000) return "message must be 1–4000 characters"
        return runCatching {
            engine.sendText(id, text)
            "ok"
        }.getOrElse { it.message ?: "send failed" }
    }

    @JavascriptInterface
    fun getInvite(): String = engine.invite().orEmpty()

    @JavascriptInterface
    fun addContact(invite: String, name: String): String = runCatching {
        val error = engine.addContactFromInvite(invite, name)
        if (error == null) JSONObject().put("ok", true).toString()
        else JSONObject().put("ok", false).put("error", "الدعوة غير صالحة أو لا يمكن إضافتها").toString()
    }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "تعذر إضافة جهة الاتصال").toString() }

    @JavascriptInterface
    fun acceptContact(id: String) { id.toLongOrNull()?.let(engine::acceptContact) }

    @JavascriptInterface
    fun blockContact(id: String) { id.toLongOrNull()?.let(engine::blockContact) }

    @JavascriptInterface
    fun deleteContact(id: String) { id.toLongOrNull()?.let(engine::deleteContact) }
}
