package com.spcrk.app.transfer

import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfSignedCertificateTest {

    @Test
    fun `generates a parseable self signed certificate`() {
        val material = SelfSignedCertificate.create("spcrk.local")
        val certificate = material.certificate
        assertEquals("X.509", certificate.type)
        assertTrue(certificate.subjectX500Principal.name.contains("CN=spcrk.local"))
        assertTrue(certificate.notAfter.after(certificate.notBefore))
        // 自簽：用自己的公鑰驗自己的簽章
        certificate.verify(certificate.publicKey)
        assertEquals("SHA256WITHRSA", certificate.sigAlgName.uppercase().replace("_", ""))
    }

    @Test
    fun `ssl context can complete a loopback handshake`() {
        val material = SelfSignedCertificate.create("127.0.0.1")
        val serverContext = material.sslContext
        val serverSocket = serverContext.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        val port = serverSocket.localPort

        val clientContext = trustAllContext()
        val thread = Thread {
            runCatching {
                (serverSocket.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.inputStream
                    val output = socket.outputStream
                    val line = input.bufferedReader().readLine()
                    output.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                    output.flush()
                    if (line == null) throw IllegalStateException("no request line")
                }
            }
        }
        thread.start()

        val client = clientContext.socketFactory.createSocket("127.0.0.1", port) as SSLSocket
        client.use { socket ->
            socket.soTimeout = 5000
            socket.startHandshake()
            socket.outputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            socket.outputStream.flush()
            val response = socket.inputStream.bufferedReader().readText()
            assertTrue("response was: $response", response.contains("200 OK"))
            assertTrue(response.contains("OK"))
        }
        thread.join(TimeUnit.SECONDS.toMillis(5))
        serverSocket.close()
        assertNotNull(material.certificate)
    }

    private fun trustAllContext(): SSLContext {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        })
        return SSLContext.getInstance("TLS").apply { init(null, trustAll, null) }
    }
}
