package org.i2pchat.core

import android.util.Base64
import java.io.EOFException
import java.io.InputStream
import java.security.MessageDigest

/** I2P's base64 alphabet swaps + and / for - and ~. */
object I2pB64 {
    fun decode(s: String): ByteArray = Base64.decode(s.replace('-', '+').replace('~', '/'), Base64.DEFAULT)
    fun encode(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP).replace('+', '-').replace('/', '~')
}

object B32 {
    private const val A = "abcdefghijklmnopqrstuvwxyz234567"
    fun encode(data: ByteArray): String {
        val sb = StringBuilder()
        var bits = 0
        var v = 0
        for (b in data) {
            v = (v shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                sb.append(A[(v shr (bits - 5)) and 31])
                bits -= 5
            }
            v = v and ((1 shl bits) - 1)
        }
        if (bits > 0) sb.append(A[(v shl (5 - bits)) and 31])
        return sb.toString()
    }
}

/** The .b32.i2p address of a full destination (base64, I2P alphabet). */
fun b32Address(destB64: String): String {
    val bin = I2pB64.decode(destB64.trim())
    return B32.encode(MessageDigest.getInstance("SHA-256").digest(bin)) + ".b32.i2p"
}

object UrlB64 {
    private const val F = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    fun encode(b: ByteArray): String = Base64.encodeToString(b, F)
    fun decode(s: String): ByteArray = Base64.decode(s, F)
}

fun readFully(ins: InputStream, n: Int): ByteArray {
    val b = ByteArray(n)
    var o = 0
    while (o < n) {
        val r = ins.read(b, o, n - o)
        if (r < 0) throw EOFException()
        o += r
    }
    return b
}

fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1048576.0)
}

fun splitUtf8(text: String, maxBytes: Int): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var size = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val chars = Character.charCount(cp)
        val len = String(Character.toChars(cp)).toByteArray().size
        if (size + len > maxBytes && sb.isNotEmpty()) {
            out.add(sb.toString()); sb.setLength(0); size = 0
        }
        sb.appendCodePoint(cp); size += len; i += chars
    }
    if (sb.isNotEmpty()) out.add(sb.toString())
    return out
}

fun sanitizeFileName(raw: String): String {
    val n = raw.substringAfterLast('/').substringAfterLast('\\')
        .filter { !it.isISOControl() && it != ':' && it != '*' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' }
        .trim().take(80)
    return n.ifEmpty { "file" }
}
