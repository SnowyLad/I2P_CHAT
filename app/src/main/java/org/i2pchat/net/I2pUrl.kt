package org.i2pchat.net

import java.net.URI

fun normalizeI2pUrl(input: String): String? {
    val candidate = input.trim().let { if ("://" in it) it else "http://$it" }
    val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (scheme !in setOf("http", "https") || !host.endsWith(".i2p") || uri.userInfo != null) return null
    return buildString {
        append(scheme).append("://").append(host)
        if (uri.port != -1) append(':').append(uri.port)
        append(uri.rawPath.orEmpty())
        uri.rawQuery?.let { append('?').append(it) }
        uri.rawFragment?.let { append('#').append(it) }
    }
}
