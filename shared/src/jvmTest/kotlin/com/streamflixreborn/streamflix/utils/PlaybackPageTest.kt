package com.streamflixreborn.streamflix.utils

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import kotlin.test.*

class PlaybackPageTest {
    @Test fun autoSubmittingPlayerFormPreservesCookieOriginAndHiddenFields() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin = "http://127.0.0.1:${server.address.port}"
        val posts = mutableListOf<Map<String, String>>()
        server.createContext("/embed") { exchange ->
            val html = if (exchange.requestMethod == "GET") {
                exchange.responseHeaders.add("Set-Cookie", "session=one; Path=/")
                """<form id=playback method=post action=/embed><input name=op value=embed><input name=credential value="signed&amp;value"></form>"""
            } else {
                posts += mapOf("cookie" to exchange.requestHeaders.getFirst("Cookie").orEmpty(),
                    "origin" to exchange.requestHeaders.getFirst("Origin").orEmpty(),
                    "referer" to exchange.requestHeaders.getFirst("Referer").orEmpty(),
                    "body" to exchange.requestBody.readBytes().decodeToString())
                "<script>playerReady=true;</script>"
            }
            val bytes = html.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val jar = object : CookieJar {
                var cookies = emptyList<Cookie>()
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { this.cookies = cookies }
                override fun loadForRequest(url: HttpUrl) = cookies
            }
            val doc = runBlocking { PlaybackPage.load("$origin/embed?cf=signed", client = OkHttpClient.Builder().cookieJar(jar).build()) }
            assertTrue(doc.html().contains("playerReady"))
            assertEquals(1, posts.size)
            assertEquals("session=one", posts.single()["cookie"])
            assertEquals(origin, posts.single()["origin"])
            assertEquals("$origin/embed?cf=signed", posts.single()["referer"])
            assertEquals("op=embed&credential=signed%26value", posts.single()["body"])
        } finally { server.stop(0) }
    }
}
