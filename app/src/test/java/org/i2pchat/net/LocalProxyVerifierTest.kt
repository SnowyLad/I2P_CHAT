package org.i2pchat.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class LocalProxyVerifierTest {
    @Test
    fun acceptsProxyResponseEvenWhenTheRemoteDestinationIsUnavailable() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val port = server.localPort
        val responder = thread(isDaemon = true) {
            server.use { listener ->
                listener.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (reader.readLine()?.isNotEmpty() == true) { }
                    socket.getOutputStream().write(
                        "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
                    )
                }
            }
        }

        assertTrue(LocalProxyVerifier.verifyI2pHttpProxy(port).isSuccess)
        responder.join(2_000)
    }

    @Test
    fun rejectsProxyAuthenticationThatTheBrowserCannotProvide() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val port = server.localPort
        val responder = thread(isDaemon = true) {
            server.use { listener ->
                listener.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (reader.readLine()?.isNotEmpty() == true) { }
                    socket.getOutputStream().write(
                        "HTTP/1.1 407 Proxy Authentication Required\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
                    )
                }
            }
        }

        assertFalse(LocalProxyVerifier.verifyI2pHttpProxy(port).isSuccess)
        responder.join(2_000)
    }
}
