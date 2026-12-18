package org.i2pchat.net

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

class SamException(msg: String) : Exception(msg)

/** Minimal SAM v3 client. A router running on this phone (i2pd) or elsewhere on the network works. */
class SamSession private constructor(
    private val host: String,
    private val port: Int,
    val sessionId: String,
    private val ctrl: Socket,
) {
    @Volatile var closed = false
        private set
    private val socks = ConcurrentHashMap.newKeySet<Socket>()

    companion object {
        /** Reads one line byte by byte: no buffering, so raw stream data after the line is never swallowed. */
        fun readLine(ins: InputStream): String {
            val sb = ByteArrayOutputStream()
            while (true) {
                val b = ins.read()
                if (b < 0) { if (sb.size() == 0) throw EOFException(); break }
                if (b == '\n'.code) break
                if (sb.size() > 70_000) throw SamException("line too long")
                sb.write(b)
            }
            return sb.toString("UTF-8").trimEnd('\r')
        }

        fun parse(line: String): Map<String, String> {
            val m = HashMap<String, String>()
            var i = 0
            val n = line.length
            while (i < n) {
                while (i < n && line[i] == ' ') i++
                val st = i
                while (i < n && line[i] != ' ' && line[i] != '=') i++
                if (i < n && line[i] == '=') {
                    val k = line.substring(st, i); i++
                    val v: String
                    if (i < n && line[i] == '"') {
                        i++; val vs = i
                        while (i < n && line[i] != '"') i++
                        v = line.substring(vs, i); i++
                    } else {
                        val vs = i
                        while (i < n && line[i] != ' ') i++
                        v = line.substring(vs, i)
                    }
                    m[k] = v
                }
            }
            return m
        }

        private fun send(s: Socket, line: String) {
            s.getOutputStream().apply { write((line + "\n").toByteArray()); flush() }
        }

        private fun openSock(host: String, port: Int, timeoutMs: Int = 180_000): Socket {
            val s = Socket()
            try {
                s.connect(InetSocketAddress(host, port), 10_000)
                s.soTimeout = timeoutMs
                s.tcpNoDelay = true
                return s
            } catch (e: Exception) { s.close(); throw e }
        }

        private fun hello(s: Socket) {
            send(s, "HELLO VERSION MIN=3.1 MAX=3.1")
            val r = parse(readLine(s.getInputStream()))
            if (r["RESULT"] != "OK") throw SamException("SAM hello failed: ${r["MESSAGE"] ?: r["RESULT"]}")
        }

        /** Creates a new persistent destination; returns (publicDestination, privateKeys), both I2P-base64. */
        fun generate(host: String, port: Int): Pair<String, String> = openSock(host, port).use { s ->
            hello(s)
            send(s, "DEST GENERATE SIGNATURE_TYPE=7")
            val r = parse(readLine(s.getInputStream()))
            (r["PUB"] ?: throw SamException("no PUB in DEST REPLY")) to (r["PRIV"] ?: throw SamException("no PRIV in DEST REPLY"))
        }

        fun open(host: String, port: Int, priv: String): SamSession {
            val s = openSock(host, port)
            try {
                hello(s)
                val id = "i2pchat" + Random.nextInt(100000, 999999)
                send(s, "SESSION CREATE STYLE=STREAM ID=$id DESTINATION=$priv inbound.length=2 outbound.length=2 inbound.quantity=2 outbound.quantity=2")
                val r = parse(readLine(s.getInputStream()))
                if (r["RESULT"] != "OK") throw SamException("SESSION CREATE failed: ${r["RESULT"]} ${r["MESSAGE"] ?: ""}")
                s.soTimeout = 0
                return SamSession(host, port, id, s)
            } catch (e: Exception) { s.close(); throw e }
        }
    }

    /** Blocks until the router drops the control connection; answers keep-alive PINGs. */
    fun controlLoop() {
        val ins = ctrl.getInputStream()
        while (!closed) {
            val line = readLine(ins)
            if (line.startsWith("PING")) send(ctrl, "PONG" + line.removePrefix("PING"))
        }
    }

    /** Opens a stream to an I2P destination (hostname.i2p, xxx.b32.i2p or full base64). Slow: tunnels may need building. */
    fun connect(dest: String): Socket {
        val s = openSock(host, port, 180_000)
        socks.add(s)
        try {
            hello(s)
            send(s, "STREAM CONNECT ID=$sessionId DESTINATION=$dest SILENT=false")
            val r = parse(readLine(s.getInputStream()))
            if (r["RESULT"] != "OK") throw SamException("connect failed: ${r["RESULT"]} ${r["MESSAGE"] ?: ""}")
            return s
        } catch (e: Exception) { release(s); throw e }
    }

    /** Waits for one incoming stream; returns the socket and the caller's full destination. */
    fun accept(): Pair<Socket, String> {
        val s = openSock(host, port, 60_000)
        socks.add(s)
        try {
            hello(s)
            send(s, "STREAM ACCEPT ID=$sessionId SILENT=false")
            val r = parse(readLine(s.getInputStream()))
            if (r["RESULT"] != "OK") throw SamException("accept failed: ${r["RESULT"]}")
            s.soTimeout = 0 // wait as long as it takes
            val peer = readLine(s.getInputStream()).trim().substringBefore(' ')
            return s to peer
        } catch (e: Exception) { release(s); throw e }
    }

    fun release(s: Socket) { socks.remove(s); runCatching { s.close() } }

    fun close() {
        closed = true
        runCatching { ctrl.close() }
        socks.forEach { runCatching { it.close() } }
        socks.clear()
    }
}
