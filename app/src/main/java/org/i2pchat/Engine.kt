package org.i2pchat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.i2pchat.core.*
import org.i2pchat.net.SamSession
import org.i2pchat.net.Wire
import java.io.*
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

data class Cfg(
    val nick: String, val samHost: String, val samPort: Int,
    val ircServer: String, val ircChannel: String, val retentionH: Int, val maxFileMb: Int,
)

data class UiPreferences(
    val brandName: String,
    val theme: String,
    val accent: String,
    val proxyPort: Int,
)

/**
 * The whole app logic, independent of the UI: SAM session, incoming/outgoing peer connections,
 * IRC public channel, retry queue, 24-hour purge. Lives as long as the foreground service.
 */
class Engine private constructor(val ctx: Context) {
    companion object {
        private const val TAG = "I2PChat"
        @Volatile private var inst: Engine? = null
        fun get(ctx: Context): Engine = inst ?: synchronized(this) { inst ?: Engine(ctx.applicationContext).also { inst = it } }
    }

    enum class Net { OFF, CONNECTING, READY }

    val vault = Vault(ctx)
    val db = Db(ctx, vault)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val net = MutableStateFlow(Net.OFF)
    val netDetail = MutableStateFlow("")
    val ircConnected = MutableStateFlow(false)
    val myAddr = MutableStateFlow("")
    val progress = MutableStateFlow<Map<Long, Float>>(emptyMap())

    @Volatile var foreground = false
    @Volatile var activeConv = -1L

    @Volatile private var sam: SamSession? = null
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val ircOut = Channel<String>(Channel.UNLIMITED)
    private var connJob: Job? = null
    private var started = false

    private val mediaDir = File(ctx.filesDir, "media").apply { mkdirs() }
    private val incomingDir = File(ctx.filesDir, "incoming").apply { mkdirs() }
    private val identity: Identity = loadIdentity()
    val myPubB64: String get() = Base64.encodeToString(identity.pub, Base64.NO_WRAP)
    val fingerprint: String get() = Crypto.fingerprint(identity.pub)

    init {
        File(ctx.filesDir, "dest.bin").takeIf { it.exists() }?.let {
            runCatching {
                val pub = vault.openString(it.readBytes()).lines().first()
                myAddr.value = b32Address(pub)
            }
        }
    }

    // ---- settings -------------------------------------------------------------------------------
    fun cfg(): Cfg = Cfg(
        nick = db.kv("nick") ?: "",
        samHost = db.kv("sam_host") ?: "127.0.0.1",
        samPort = db.kv("sam_port")?.toIntOrNull() ?: 7656,
        ircServer = db.kv("irc_server") ?: "irc.postman.i2p", // placeholder default: change it in Settings
        ircChannel = db.kv("irc_channel") ?: "#i2p",
        retentionH = (db.kv("retention_h")?.toIntOrNull() ?: 24).coerceIn(1, 720),
        maxFileMb = (db.kv("max_file_mb")?.toIntOrNull() ?: 15).coerceIn(1, 100),
    )

    /** Returns an error message, or null when saved. */
    fun saveCfg(c: Cfg): String? {
        if (c.nick.isBlank() || c.nick.length > 32) return "Name: 1-32 characters"
        if (c.samHost.isBlank() || c.samPort !in 1..65535) return "Invalid SAM address"
        if (!c.ircServer.endsWith(".i2p") || c.ircServer.any { it.isWhitespace() }) return "IRC server must end with .i2p"
        if (!(c.ircChannel.startsWith("#") || c.ircChannel.startsWith("&")) || c.ircChannel.length < 2 || c.ircChannel.any { it.isWhitespace() || it == ',' })
            return "Channel must start with # and have no spaces"
        db.setKv("nick", c.nick.trim()); db.setKv("sam_host", c.samHost.trim()); db.setKv("sam_port", c.samPort.toString())
        db.setKv("irc_server", c.ircServer.trim()); db.setKv("irc_channel", c.ircChannel.trim())
        db.setKv("retention_h", c.retentionH.toString()); db.setKv("max_file_mb", c.maxFileMb.toString())
        if (started) restartNetwork()
        return null
    }

    fun uiPreferences(): UiPreferences = UiPreferences(
        brandName = db.kv("brand_name")?.takeIf(String::isNotBlank) ?: "I2P Chat",
        theme = db.kv("ui_theme")?.takeIf { it in setOf("system", "dark", "light") } ?: "dark",
        accent = db.kv("ui_accent")?.takeIf { it in setOf("violet", "blue", "teal", "amber", "rose") } ?: "violet",
        proxyPort = db.kv("http_proxy_port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 4444,
    )

    /** Saves display-only preferences. The HTTP proxy host is intentionally fixed to loopback. */
    fun saveUiPreferences(p: UiPreferences): String? {
        if (p.brandName.isBlank() || p.brandName.length > 32) return "Brand name: 1-32 characters"
        if (p.theme !in setOf("system", "dark", "light")) return "Invalid theme"
        if (p.accent !in setOf("violet", "blue", "teal", "amber", "rose")) return "Invalid accent"
        if (p.proxyPort !in 1..65535) return "Proxy port must be between 1 and 65535"
        db.setKv("brand_name", p.brandName.trim())
        db.setKv("ui_theme", p.theme)
        db.setKv("ui_accent", p.accent)
        db.setKv("http_proxy_port", p.proxyPort.toString())
        return null
    }

    // ---- lifecycle ------------------------------------------------------------------------------
    @Synchronized fun start() {
        if (started) return
        started = true
        connJob = scope.launch { connectionLoop() }
        scope.launch { outboxLoop() }
        scope.launch { purgeLoop() }
    }

    @Synchronized fun stop() {
        started = false
        scope.coroutineContext.cancelChildren()
        sam?.close()
        net.value = Net.OFF; ircConnected.value = false
    }

    @Synchronized fun restartNetwork() {
        connJob?.cancel()
        connJob = scope.launch { connectionLoop() }
    }

    // ---- identity & destination persistence -----------------------------------------------------
    private fun loadIdentity(): Identity {
        val f = File(ctx.filesDir, "identity.bin")
        if (f.exists()) runCatching {
            val b = vault.open(f.readBytes())
            return Identity(b.copyOfRange(0, 32), b.copyOfRange(32, 64))
        }
        val id = Crypto.newIdentity()
        f.writeBytes(vault.seal(id.priv + id.pub))
        return id
    }

    private fun loadOrCreateDest(c: Cfg): Pair<String, String> {
        val f = File(ctx.filesDir, "dest.bin")
        if (f.exists()) runCatching {
            val l = vault.openString(f.readBytes()).lines()
            return l[0] to l[1]
        }
        val (pub, priv) = SamSession.generate(c.samHost, c.samPort)
        f.writeBytes(vault.sealString("$pub\n$priv"))
        return pub to priv
    }

    // ---- connection -----------------------------------------------------------------------------
    private suspend fun connectionLoop() {
        var backoff = 3_000L
        while (currentCoroutineContext().isActive) {
            val c = cfg()
            net.value = Net.CONNECTING; netDetail.value = ""
            try {
                val (pub, priv) = withContext(Dispatchers.IO) { loadOrCreateDest(c) }
                myAddr.value = b32Address(pub)
                val s = withContext(Dispatchers.IO) { SamSession.open(c.samHost, c.samPort, priv) }
                sam = s
                net.value = Net.READY; backoff = 3_000; kick.trySend(Unit)
                val handle = currentCoroutineContext()[Job]!!.invokeOnCompletion { s.close() }
                try {
                    coroutineScope {
                        val jobs = listOf(
                            launch(Dispatchers.IO) { acceptLoop(s) },
                            launch(Dispatchers.IO) { acceptLoop(s) },
                            launch(Dispatchers.IO) { ircLoop(s, c) },
                        )
                        try { withContext(Dispatchers.IO) { s.controlLoop() } }
                        finally { s.close(); jobs.forEach { it.cancel() } }
                    }
                } finally { handle.dispose() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { netDetail.value = e.message ?: e.javaClass.simpleName; Log.w(TAG, "connection: ${e.message}") }
            sam = null; net.value = Net.OFF; ircConnected.value = false
            delay(backoff); backoff = minOf(backoff * 2, 60_000)
        }
    }

    // ---- incoming peers -------------------------------------------------------------------------
    private suspend fun acceptLoop(s: SamSession) {
        while (currentCoroutineContext().isActive && !s.closed) {
            try {
                val (sock, peer) = s.accept()
                scope.launch { handleIncoming(s, sock, peer) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (s.closed) return; delay(2_000) }
        }
    }

    private fun handleIncoming(s: SamSession, sock: Socket, peerDest: String) {
        var tmp: File? = null
        try {
            sock.soTimeout = 120_000
            val ins = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()
            val hdr = readFully(ins, 68)
            if (!hdr.copyOfRange(0, 4).contentEquals(Wire.MAGIC)) return
            val theirStatic = hdr.copyOfRange(4, 36)
            val theirEph = hdr.copyOfRange(36, 68)
            val ourEph = Crypto.newIdentity()
            out.write(ourEph.pub); out.flush()
            val k = Crypto.derive(false, identity, theirStatic, ourEph, theirEph)
            val ch = Crypto.Channel(k.send, k.recv)
            val pubB64 = Base64.encodeToString(theirStatic, Base64.NO_WRAP)
            val c = cfg()
            val maxBytes = c.maxFileMb * 1024L * 1024L

            var contact: Contact? = db.contactByPub(pubB64)
            fun resolve(name: String): Contact? {
                contact?.let { return it }
                if (db.pendingCount() >= 30) return null
                val clean = name.filter { !it.isISOControl() }.trim().take(32).ifEmpty { "#" + pubB64.take(6) }
                return db.addContact(clean, b32Address(peerDest), pubB64, Status.PENDING).also { contact = it }
            }

            var fs: Wire.FileStart? = null
            var fout: OutputStream? = null
            var got = 0L
            while (true) {
                val (type, p) = Wire.readFrame(ins, ch)
                when (type) {
                    Wire.T_TEXT -> {
                        val t = Wire.parseText(p)
                        val ct = resolve(t.name) ?: return
                        if (ct.status == Status.BLOCKED) return
                        val id = db.insertMessage(ct.id, t.id, false, Kind.TEXT, t.text, ct.name, state = MsgState.DELIVERED, seen = isViewing(ct.id))
                        Wire.writeFrame(out, ch, Wire.T_ACK, Wire.ackPayload(t.id))
                        if (id > 0) Notifier.message(ctx, this, ct.name, t.text, ct.id)
                        return
                    }
                    Wire.T_FSTART -> {
                        val f = Wire.parseFileStart(p)
                        val ct = resolve(f.name) ?: return
                        if (ct.status == Status.BLOCKED || f.size <= 0 || f.size > maxBytes) return
                        fs = f
                        tmp = File(incomingDir, "tmp_${Random.nextLong().toULong()}")
                        fout = BufferedOutputStream(FileOutputStream(tmp))
                    }
                    Wire.T_FCHUNK -> {
                        val f = fs ?: return
                        got += p.size
                        if (got > f.size) return
                        fout!!.write(p)
                    }
                    Wire.T_FEND -> {
                        val f = fs ?: return
                        fout!!.close(); fout = null
                        if (got != f.size) return
                        val ct = contact ?: return
                        val fname = sanitizeFileName(f.fname)
                        val ext = fname.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8)
                        val dest = File(mediaDir, "${System.nanoTime()}_${Random.nextInt(1000)}" + if (ext.isNotEmpty()) ".$ext" else "")
                        if (!tmp!!.renameTo(dest)) return
                        tmp = null
                        val kind = if (f.kind == Kind.VOICE) Kind.VOICE else Kind.FILE
                        val id = db.insertMessage(ct.id, f.id, false, kind, "", ct.name, path = dest.absolutePath, fname = fname, size = f.size, dur = f.dur, state = MsgState.DELIVERED, seen = isViewing(ct.id))
                        if (id <= 0) dest.delete()
                        Wire.writeFrame(out, ch, Wire.T_ACK, Wire.ackPayload(f.id))
                        if (id > 0) Notifier.message(ctx, this, ct.name, if (kind == Kind.VOICE) ctx.getString(R.string.voice_message) else fname, ct.id)
                        return
                    }
                    else -> return
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.d(TAG, "incoming: ${e.message}") }
        finally { tmp?.delete(); s.release(sock) }
    }

    private fun isViewing(conv: Long) = foreground && activeConv == conv

    // ---- outgoing: queue, sender ----------------------------------------------------------------
    private fun enqueue(conv: Long, kind: Int, text: String, path: String?, fname: String, size: Long, dur: Long) {
        db.contact(conv)?.let { if (it.status == Status.PENDING) db.setContactStatus(it.id, Status.OK) }
        db.insertMessage(conv, Random.nextLong() and Long.MAX_VALUE, true, kind, text, "", path, fname, size, dur, state = MsgState.PENDING, seen = true)
        kick.trySend(Unit)
    }

    fun sendText(conv: Long, text: String) {
        val t = text.trim().take(4000)
        if (t.isEmpty()) return
        if (conv == 0L) sendPublic(t) else enqueue(conv, Kind.TEXT, t, null, "", 0, 0)
    }

    fun retry(msgId: Long) { db.resetRetry(msgId); kick.trySend(Unit) }

    /** Copies a picked file into private storage and queues it. Returns an error string resource id, or null. */
    fun sendUri(conv: Long, uri: Uri): Int? {
        val max = cfg().maxFileMb * 1024L * 1024L
        var name = "file"
        var size = -1L
        ctx.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) {
                val ni = it.getColumnIndex(OpenableColumns.DISPLAY_NAME); val si = it.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = it.getString(ni) ?: name
                if (si >= 0 && !it.isNull(si)) size = it.getLong(si)
            }
        }
        if (size > max) return R.string.file_too_big
        name = sanitizeFileName(name)
        val ext = name.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8)
        val dest = File(mediaDir, "${System.nanoTime()}_${Random.nextInt(1000)}" + if (ext.isNotEmpty()) ".$ext" else "")
        var total = 0L
        try {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                dest.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        total += n
                        if (total > max) throw IOException("too big")
                        o.write(buf, 0, n)
                    }
                }
            } ?: return R.string.file_too_big
        } catch (e: IOException) { dest.delete(); return R.string.file_too_big }
        if (total == 0L) { dest.delete(); return null }
        enqueue(conv, Kind.FILE, "", dest.absolutePath, name, total, 0)
        return null
    }

    fun sendVoice(conv: Long, file: File, durMs: Long) {
        val dest = File(mediaDir, "${System.nanoTime()}_v.m4a")
        if (!file.renameTo(dest)) { file.copyTo(dest, true); file.delete() }
        enqueue(conv, Kind.VOICE, "", dest.absolutePath, "voice.m4a", dest.length(), durMs)
    }

    private suspend fun outboxLoop() {
        val sem = Semaphore(3)
        val inflight = ConcurrentHashMap.newKeySet<Long>()
        while (currentCoroutineContext().isActive) {
            withTimeoutOrNull(10_000) { kick.receive() }
            val s = sam
            if (s == null || s.closed || net.value != Net.READY) continue
            val pending = db.pendingOut(System.currentTimeMillis()).groupBy { it.conv }
            for ((conv, list) in pending) {
                if (!inflight.add(conv)) continue
                scope.launch {
                    try {
                        sem.withPermit {
                            val c = db.contact(conv) ?: return@withPermit
                            if (c.status == Status.BLOCKED) return@withPermit
                            for (m in list) {
                                if (sendOne(s, c, m)) db.setState(m.id, MsgState.DELIVERED) else { db.retryLater(m.id); break }
                                progress.value = progress.value - m.id
                            }
                        }
                    } finally { inflight.remove(conv) }
                }
            }
        }
    }

    private fun sendOne(s: SamSession, c: Contact, m: Msg): Boolean {
        var sock: Socket? = null
        try {
            sock = s.connect(c.addr)
            sock.soTimeout = 180_000
            val ins = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()
            val eph = Crypto.newIdentity()
            out.write(Wire.MAGIC + identity.pub + eph.pub); out.flush()
            val theirEph = readFully(ins, 32)
            val k = Crypto.derive(true, identity, Base64.decode(c.pub, Base64.NO_WRAP), eph, theirEph)
            val ch = Crypto.Channel(k.send, k.recv)
            val me = cfg().nick
            if (m.kind == Kind.TEXT) {
                Wire.writeFrame(out, ch, Wire.T_TEXT, Wire.textPayload(m.remoteId, m.ts, me, m.text))
            } else {
                val f = File(m.path ?: return false)
                if (!f.exists()) { db.setState(m.id, MsgState.FAILED); return false }
                Wire.writeFrame(out, ch, Wire.T_FSTART, Wire.fileStartPayload(m.remoteId, m.ts, me, m.kind, f.length(), m.dur, m.fname))
                f.inputStream().use { fin ->
                    val buf = ByteArray(Wire.CHUNK)
                    var sent = 0L; var n = 0
                    while (true) {
                        val r = fin.read(buf); if (r < 0) break
                        Wire.writeFrame(out, ch, Wire.T_FCHUNK, buf.copyOf(r))
                        sent += r
                        if (++n % 4 == 0) progress.value = progress.value + (m.id to sent.toFloat() / f.length())
                    }
                }
                Wire.writeFrame(out, ch, Wire.T_FEND)
            }
            val (t, p) = Wire.readFrame(ins, ch)
            return t == Wire.T_ACK && Wire.parseAck(p) == m.remoteId
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.d(TAG, "send failed: ${e.message}"); return false }
        finally { sock?.let { s.release(it) } }
    }

    // ---- contacts -------------------------------------------------------------------------------
    fun invite(): String? {
        val a = myAddr.value.ifEmpty { return null }
        val n = cfg().nick.ifBlank { "user" }
        return "i2pchat://add?n=${Uri.encode(n)}&a=${a.removeSuffix(".b32.i2p")}&k=${UrlB64.encode(identity.pub)}"
    }

    /** Returns an error string resource id, or null on success. */
    fun addContactFromInvite(text: String, nameOverride: String): Int? {
        return try {
            val uri = Uri.parse(text.trim())
            if (uri.scheme != "i2pchat" || uri.host != "add") return R.string.invalid_invite
            val a = uri.getQueryParameter("a")?.lowercase() ?: return R.string.invalid_invite
            val k = uri.getQueryParameter("k") ?: return R.string.invalid_invite
            if (!Regex("[a-z2-7]{52}").matches(a)) return R.string.invalid_invite
            val pub = UrlB64.decode(k)
            if (pub.size != 32 || pub.contentEquals(identity.pub)) return R.string.invalid_invite
            val name = nameOverride.trim().ifEmpty { uri.getQueryParameter("n") ?: "user" }.filter { !it.isISOControl() }.take(32)
            val c = db.addContact(name, "$a.b32.i2p", Base64.encodeToString(pub, Base64.NO_WRAP), Status.OK)
            if (c.status != Status.OK) db.setContactStatus(c.id, Status.OK)
            null
        } catch (e: Exception) { R.string.invalid_invite }
    }

    fun acceptContact(id: Long) = db.setContactStatus(id, Status.OK)
    fun blockContact(id: Long) = db.setContactStatus(id, Status.BLOCKED)
    fun deleteContact(id: Long) { db.deleteContact(id).forEach { File(it).delete() } }

    // ---- public IRC channel ---------------------------------------------------------------------
    private fun ircNick(c: Cfg): String {
        val base = c.nick.filter { it.isAsciiLetterOrDigit() || it == '_' }.take(16)
        val n = if (base.isEmpty() || base[0].isDigit()) "u" + base.ifEmpty { myAddr.value.take(6).ifEmpty { "i2p" } } else base
        return n.take(20)
    }
    private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private fun sendPublic(text: String) {
        val ok = ircConnected.value
        if (ok) for (part in splitUtf8(text, 350)) ircOut.trySend("PRIVMSG ${cfg().ircChannel} :${part.replace('\r', ' ').replace('\n', ' ')}")
        db.insertMessage(0, Random.nextLong() and Long.MAX_VALUE, true, Kind.TEXT, text, "", state = if (ok) MsgState.DELIVERED else MsgState.FAILED, seen = true)
    }

    private suspend fun ircLoop(s: SamSession, c: Cfg) {
        while (currentCoroutineContext().isActive && !s.closed) {
            var sock: Socket? = null
            try {
                sock = s.connect(c.ircServer)
                sock.soTimeout = 0
                val ins = BufferedInputStream(sock.getInputStream())
                val out = sock.getOutputStream()
                var nick = ircNick(c)
                fun raw(l: String) { out.write((l + "\r\n").toByteArray()); out.flush() }
                raw("NICK $nick"); raw("USER $nick 0 * :$nick")
                coroutineScope {
                    val writer = launch(Dispatchers.IO) { for (l in ircOut) raw(l) }
                    try {
                        while (true) {
                            val line = SamSession.readLine(ins)
                            val parts = line.split(' ', limit = 4)
                            if (line.startsWith("PING")) { raw("PONG " + line.removePrefix("PING ").trim()); continue }
                            if (line.startsWith("ERROR")) throw IOException(line)
                            val cmd = if (line.startsWith(":")) parts.getOrNull(1) else parts.getOrNull(0)
                            when (cmd) {
                                "001" -> { raw("JOIN ${c.ircChannel}"); ircConnected.value = true }
                                "433" -> { nick += "_"; raw("NICK $nick") }
                                "PRIVMSG" -> {
                                    val from = line.substringAfter(':').substringBefore('!')
                                    val target = parts.getOrNull(2) ?: continue
                                    val text = line.substringAfter(" :", "")
                                    if (target.equals(c.ircChannel, true) && text.isNotEmpty() && !text.startsWith("\u0001") && !from.equals(nick, true)) {
                                        val id = db.insertMessage(0, Random.nextLong() and Long.MAX_VALUE, false, Kind.TEXT, text, from, state = MsgState.DELIVERED, seen = isViewing(0))
                                        if (id > 0) Notifier.message(ctx, this@Engine, ctx.getString(R.string.public_channel), "$from: $text", 0)
                                    }
                                }
                            }
                        }
                    } finally { writer.cancel() }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.d(TAG, "irc: ${e.message}") }
            finally { ircConnected.value = false; sock?.let { s.release(it) } }
            delay(10_000)
        }
    }

    // ---- 24-hour purge --------------------------------------------------------------------------
    private suspend fun purgeLoop() {
        while (currentCoroutineContext().isActive) {
            runCatching { purgeNow() }
            delay(10 * 60_000L)
        }
    }

    fun purgeNow() {
        val c = cfg()
        val cutoff = System.currentTimeMillis() - c.retentionH * 3_600_000L
        db.purge(cutoff).forEach { File(it).delete() }
        val keep = db.allPaths()
        mediaDir.listFiles()?.forEach { if (it.absolutePath !in keep && it.lastModified() < cutoff + 3_600_000L) it.delete() }
        incomingDir.listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 3_600_000L) it.delete() }
        ctx.cacheDir.listFiles()?.forEach { if (it.name.startsWith("rec_") && it.lastModified() < System.currentTimeMillis() - 3_600_000L) it.delete() }
    }
}
