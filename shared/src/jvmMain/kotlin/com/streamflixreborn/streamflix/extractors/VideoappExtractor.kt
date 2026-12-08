package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.PlaybackPage

/** Videoapp supplies a signed iframe URL; keep its query parameters when handing it to the host. */
class VideoappExtractor : Extractor() {
    override val name = "Videoapp"
    override val mainUrl = "https://videoapp.zip"

    override suspend fun extract(link: String): Video {
        val doc = PlaybackPage.load(link)
        val embed = doc.selectFirst("iframe#frame[src]")?.absUrl("src")
            ?.takeIf { it.isNotBlank() } ?: error("Videoapp iframe not found")
        return Extractor.extract(embed)
    }
}
