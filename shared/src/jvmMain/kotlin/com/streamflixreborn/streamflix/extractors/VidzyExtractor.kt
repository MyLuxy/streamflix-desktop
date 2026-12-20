package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.UserPreferences
import com.streamflixreborn.streamflix.utils.Base64
import com.streamflixreborn.streamflix.utils.NetworkClient
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

class VidzyExtractor : Extractor() {

    override val name = "Vidzy"
    override val mainUrl = "https://vidzy.org"
    override val aliasUrls = listOf("https://vidzy.live")

    // key offset is hostname char sum + width of a 1in div (96 in any browser), brute force covers them tweaking it again
    private fun decodeXorSource(encoded: String, host: String): String? {
        val reversedBytes = Base64.decode(encoded, Base64.DEFAULT).reversedArray()
        val guess = (host.sumOf { it.code } + 96) and 0xFF
        return (listOf(guess) + (0..255))
            .map { decodeXor(reversedBytes, it) }
            .firstOrNull { it.startsWith("http") && it.all { c -> c.code in 0x21..0x7e } }
    }

    private fun decodeXor(reversedBytes: ByteArray, offset: Int): String {
        return buildString {
            reversedBytes.forEachIndexed { i, b ->
                val key = (0x3d + i * 89 + offset) and 0xFF
                append(((b.toInt() and 0xFF) xor key).toChar())
            }
        }
    }

    // subtitle urls aren't obfuscated anymore, just wrapped in a same-origin rewrite that's
    // a no-op for us since the literal url already points at the right host
    private fun extractSubtitles(html: String): List<Video.Subtitle> {
        val trackRegex = Regex(
            """kind:\s*'subtitles',\s*srclang:\s*'([^']*)',\s*label:\s*'([^']*)',\s*src:\s*\(function\(u\).*?\}\)\('([^']+)'\)"""
        )
        return trackRegex.findAll(html).map { match ->
            val (_, label, file) = match.destructured
            Video.Subtitle(
                file = file,
                label = label,
                default = !UserPreferences.serverAutoSubtitlesDisabled
            )
        }.toList()
    }

    internal fun plainSource(html: String): String? =
        Regex("""\bSRC="(https?:[^"]+)"""").find(html)?.groupValues?.get(1)?.replace("\\/", "/")

    override suspend fun extract(link: String): Video {
        val document = com.streamflixreborn.streamflix.utils.PlaybackPage.load(link, UserPreferences.currentProvider?.baseUrl)
        val html = document.html()

        plainSource(html)?.let { source ->
            // files get transcoded on demand, an unready one answers 5xx and would just spin in the player
            val ready = withContext(Dispatchers.IO) {
                runCatching {
                    val request = Request.Builder().url(source).header("Referer", mainUrl).build()
                    NetworkClient.default.newCall(request).execute().use { it.isSuccessful }
                }.getOrDefault(false)
            }
            if (!ready) throw Exception("Vidzy video not ready")
            return Video(
                source = source,
                headers = mapOf("Referer" to mainUrl),
                subtitles = extractSubtitles(html),
                useServerSubtitleSetting = true,
                bypassProxy = true,
            )
        }

        val encoded = Regex("""\}\)\("([A-Za-z0-9+/=]+)"\)""").find(html)?.groupValues?.get(1)
            ?: throw Exception("Packed JS not found")

        val host = runCatching { URL(link).host }.getOrDefault("")
        val streamUrl = decodeXorSource(encoded, host) ?: throw Exception("No src found")

        return Video(
            source = streamUrl,
            headers = mapOf("Referer" to mainUrl),
            subtitles = extractSubtitles(html),
            useServerSubtitleSetting = true,
            bypassProxy = true,
        )
    }

}
