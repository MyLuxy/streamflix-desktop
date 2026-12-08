package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Verify an HLS media playlist and a small range of its first segment, not just a successful embed page. */
internal class PlaybackProbe(private val client: OkHttpClient = NetworkClient.default) {
    private val transport = client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

    suspend fun playable(video: Video): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
            val headers = video.headers.orEmpty()
            fun read(url: String, maximum: Int, range: Boolean = false): Pair<ByteArray, String>? {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return null
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (key, value) -> header(key, value) }
                    if (range) header("Range", "bytes=0-${maximum - 1}")
                }.build()
                val call = transport.newCall(request)
                call.timeout().timeout(minOf(remaining, TimeUnit.SECONDS.toNanos(5)), TimeUnit.NANOSECONDS)
                return call.execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body ?: return@use null
                    val bytes = body.byteStream().readNBytes(maximum + 1)
                    if (!range && bytes.size > maximum) return@use null
                    bytes.take(maximum).toByteArray() to response.request.url.toString()
                }
            }
            var url = video.source
            var text: String? = null
            if (url.startsWith("data:")) {
                if (!url.substringBefore(',').contains("mpegurl", true)) return@runCatching false
                text = String(Base64.getDecoder().decode(url.substringAfter(',')))
                if (text.length > 512 * 1024) return@runCatching false
            }
            repeat(4) {
                if (text == null) {
                    val fetched = read(url, 512 * 1024) ?: return@runCatching false
                    text = fetched.first.toString(Charsets.UTF_8)
                    url = fetched.second
                }
                val playlist = text!!.trimStart('\uFEFF', ' ', '\r', '\n', '\t')
                if (!playlist.startsWith("#EXTM3U")) return@runCatching false
                val target = playlist.lineSequence().map(String::trim).firstOrNull { it.isNotBlank() && !it.startsWith('#') }
                    ?: return@runCatching false
                val resolved = target.toHttpUrlOrNull()?.toString() ?: url.toHttpUrlOrNull()?.resolve(target)?.toString()
                    ?: return@runCatching false
                if (playlist.contains("#EXTINF:")) {
                    val bytes = read(resolved, 512, range = true)?.first ?: return@runCatching false
                    if (bytes.isEmpty()) return@runCatching false
                    val prefix = bytes.toString(Charsets.UTF_8).trimStart()
                    return@runCatching !prefix.startsWith('<') && !prefix.startsWith('{') && !prefix.startsWith("#EXTM3U")
                }
                url = resolved
                text = null
            }
            false
        }.getOrDefault(false)
    }
}
