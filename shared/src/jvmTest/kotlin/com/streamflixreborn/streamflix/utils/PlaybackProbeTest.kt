package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.*

class PlaybackProbeTest {
    @Test fun verifiesNestedPlaylistAndFirstMediaBytesWithTheRequiredHeaders() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var range = ""
        var referer = ""
        server.createContext("/") { exchange ->
            val bytes = when (exchange.requestURI.path) {
                "/master.m3u8" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\n/media.m3u8".toByteArray()
                "/media.m3u8" -> "#EXTM3U\n#EXTINF:6,\n/segment.ts".toByteArray()
                else -> {
                    range = exchange.requestHeaders.getFirst("Range").orEmpty()
                    referer = exchange.requestHeaders.getFirst("Referer").orEmpty()
                    ByteArray(512) { 0x47 }
                }
            }
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/master.m3u8"
            assertTrue(PlaybackProbe(OkHttpClient()).playable(Video(url, headers = mapOf("Referer" to "https://player.test/"))))
            assertEquals("bytes=0-511", range)
            assertEquals("https://player.test/", referer)
        } finally { server.stop(0) }
    }

    @Test fun rejectsHtmlResponsesEvenWithHttp200() = runBlocking {
        val html = Base64.getEncoder().encodeToString("<html>Unavailable</html>".toByteArray())
        assertFalse(PlaybackProbe(OkHttpClient()).playable(Video("data:application/vnd.apple.mpegurl;base64,$html")))
    }

    @Test fun aWorkingManifestWithAnUnreachableSegmentIsNotPlayable() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val playlist = "#EXTM3U\n#EXTINF:6,\n/missing.ts".toByteArray()
            if (exchange.requestURI.path == "/missing.ts") exchange.sendResponseHeaders(404, -1)
            else { exchange.sendResponseHeaders(200, playlist.size.toLong()); exchange.responseBody.use { it.write(playlist) } }
            exchange.close()
        }
        server.start()
        try {
            assertFalse(PlaybackProbe(OkHttpClient()).playable(Video("http://127.0.0.1:${server.address.port}/media.m3u8")))
        } finally { server.stop(0) }
    }
}
