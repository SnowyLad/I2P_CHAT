package org.i2pchat.net

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

object LocalProxyVerifier {
    fun verifyI2pHttpProxy(port: Int): Result<Unit> = runCatching {
        require(port in 1..65535) { "Invalid proxy port" }
        val proxy = Proxy(
            Proxy.Type.HTTP,
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), port),
        )
        val connection = URL("http://notbob.i2p/").openConnection(proxy) as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "text/html")
            val status = connection.responseCode
            check(status in 200..599 && status != HttpURLConnection.HTTP_PROXY_AUTH) {
                "The configured endpoint did not return a usable HTTP proxy response"
            }
        } finally {
            connection.disconnect()
        }
    }
}
