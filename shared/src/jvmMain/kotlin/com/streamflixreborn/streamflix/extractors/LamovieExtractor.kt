package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.JsUnpacker
import com.streamflixreborn.streamflix.utils.NetworkClient
import org.json.JSONObject
import org.jsoup.nodes.Document

class LamovieExtractor : Extractor() {

    override val name = "Lamovie"
    override val mainUrl = "https://lamovie.link"
    override val aliasUrls = listOf("https://vimeos.net")

    override suspend fun extract(link: String): Video {
        val document = com.streamflixreborn.streamflix.utils.PlaybackPage.load(link)
        return parseVideo(document, link)
    }

    internal fun parseVideo(document: Document, link: String): Video {
        // (.|\n)*? recurses per character in java.util.regex and blows the stack on a full page body,
        // DOT_MATCHES_ALL does the same match without the per-char group backtracking
        val packedJS = Regex("(eval\\(function\\(p,a,c,k,e,d\\).*?)</script>", RegexOption.DOT_MATCHES_ALL)
            .find(document.toString())?.let { it.groupValues[1] }
            ?: throw Exception("Packed JS not found")
        
        val unPacked = JsUnpacker(packedJS).unpack()
            ?: throw Exception("Unpacked is null")
        
        val grant = Regex("""XVSPlaybackGuard\.create\((\{[^<]+?\})\)""")
            .find(document.html())?.groupValues?.get(1)?.let(::JSONObject)
        val streamUrl = grant?.optString("url")?.takeIf { it.isNotBlank() }
            ?: Regex("""sources\s*:\s*\[\s*\{\s*file\s*:\s*["']([^"']+)["']""").find(unPacked)?.groupValues?.get(1)
            ?: throw Exception("No video source found")

        val subtitles = Regex("""file\s*:\s*["']([^"']+)["']\s*,\s*label\s*:\s*["']([^"']+)["']""").findAll(
            Regex("""tracks\s*:\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL).find(unPacked)
                ?.groupValues?.get(1)
                ?: ""
        ).map {
            Video.Subtitle(
                label = it.groupValues[2],
                file = it.groupValues[1],
            )
        }.filter { it.label != "Upload captions" }
        .toList()

        return Video(
            source = streamUrl,
            subtitles = subtitles,
            headers = mapOf(
                "User-Agent" to NetworkClient.USER_AGENT,
                "Referer" to link,
                "Origin" to okhttp3.HttpUrl.Companion.run { link.toHttpUrl().let { "${it.scheme}://${it.host}" } },
                "Accept-Language" to "en-US,en;q=0.9",
            ) + (grant?.optString("credential")?.takeIf { it.isNotBlank() }?.let { mapOf("X-XVS-Playback" to it) } ?: emptyMap())
        )
    }
}
