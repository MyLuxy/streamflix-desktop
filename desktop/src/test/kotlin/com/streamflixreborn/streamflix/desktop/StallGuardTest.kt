package com.streamflixreborn.streamflix.desktop

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.*

class StallGuardTest {
    private val release = CountDownLatch(1)
    private val pool = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = pool
        createContext("/silent") {
            it.sendResponseHeaders(200, 1000)
            it.responseBody.write(ByteArray(100))
            it.responseBody.flush()
            release.await()
        }
        createContext("/slow") {
            it.sendResponseHeaders(200, 5)
            repeat(5) { _ -> Thread.sleep(200); it.responseBody.write(1); it.responseBody.flush() }
            it.close()
        }
        start()
    }

    @AfterTest fun stop() {
        release.countDown()
        server.stop(0)
        pool.shutdownNow()
    }

    private fun read(path: String): ByteArray {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.address.port}$path")).build()
        val body = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream()).body()
        return StallGuard(body, 600).use { it.readBytes() }
    }

    @Test fun silentConnectionFails() {
        assertFailsWith<IOException> { read("/silent") }
    }

    @Test fun slowConnectionIsFine() {
        assertEquals(5, read("/slow").size)
    }
}
