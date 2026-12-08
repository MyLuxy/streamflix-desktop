package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.Episode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import kotlin.test.*

class AnimeEpisodesTest {
    private fun unityEpisode(number: Int, hidden: Boolean = false) = JSONObject()
        .put("number", number.toString()).put("seq_number_start", number)
        .put("videos", JSONArray().put(JSONObject().put("id", number + 100)
            .put("language", "ita").put("is_hidden", hidden)))

    private fun unityPage(start: Int, total: Int, offset: Int, vararg episodes: JSONObject) = JSONObject()
        .put("start", start).put("total", total).put("offset", offset).put("tab_size", 2)
        .put("episodes", JSONArray(episodes.toList()))

    @Test fun unityKeepsPlayableVideosRegardlessOfThePresentationFlag() = runBlocking {
        val result = AnimeUnityProvider.collectEpisodes("7803-show") {
            unityPage(1, 2, 1, unityEpisode(1), unityEpisode(2, hidden = true))
        }
        assertEquals(listOf(1, 2), result.map { it.number })
        assertEquals("7803-show/102", result.last().id)
    }

    @Test fun unityUsesTheOffsetAndDoesNotStopAtAnEmptyIntermediateTab() = runBlocking {
        val requested = mutableListOf<Int>()
        val result = AnimeUnityProvider.collectEpisodes("show") { start ->
            requested += start
            when (start) {
                1 -> unityPage(101, 6, 101, unityEpisode(101), unityEpisode(102))
                103 -> unityPage(103, 6, 101)
                105 -> unityPage(105, 6, 101, unityEpisode(105), unityEpisode(106))
                else -> fail("Unexpected start $start")
            }
        }
        assertEquals(listOf(1, 103, 105), requested)
        assertEquals(listOf(101, 102, 105, 106), result.map { it.number })
    }

    @Test fun unitySeparatesLanguagesAndDeduplicatesVideoIds() = runBlocking {
        val episode = unityEpisode(1)
        episode.getJSONArray("videos").put(JSONObject().put("id", 201).put("language", "jpn"))
        val dub = AnimeUnityProvider.collectEpisodes("show", "ita") { unityPage(1, 2, 1, episode, episode) }
        val sub = AnimeUnityProvider.collectEpisodes("show", "jpn") { unityPage(1, 2, 1, episode, episode) }
        assertEquals(listOf("show/101"), dub.map { it.id })
        assertEquals(listOf("show/201"), sub.map { it.id })
        assertEquals("Episodio 1 (ITA)", dub.single().title)
        assertEquals("Episodio 1 (SUB ITA)", sub.single().title)
    }

    @Test fun unityUsesStableSeparateSelectorsEvenWhenOnlyOneLanguageExists() {
        val anime = JSONObject().put("id", 7803).put("slug", "show")
            .put("variants", JSONArray().put(JSONObject().put("language", "jpn")).put(JSONObject().put("language", "ita")))
        val seasons = AnimeUnityProvider.languageSeasons(anime)
        assertEquals(listOf("7803-show/ita", "7803-show/jpn"), seasons.map { it.id })
        assertEquals(listOf("DUB ITA", "SUB ITA"), seasons.map { it.title })
        anime.put("variants", JSONArray().put(JSONObject().put("language", "jpn")))
        assertEquals(2, AnimeUnityProvider.languageSeasons(anime).single().number)
    }

    @Test fun unityDoesNotSubstituteSubtitlesWhenTheDubbedEpisodeIsMissing() = runBlocking {
        val episode = unityEpisode(1)
        episode.getJSONArray("videos").getJSONObject(0).put("language", "jpn")
        val dub = AnimeUnityProvider.collectEpisodes("show", "ita") { unityPage(1, 1, 1, episode) }
        assertTrue(dub.isEmpty())
    }

    @Test fun saturnDecodesChunkJsonIncludingEscapedQuotesAndUnicode() {
        val html = "<li><a href=\"/episode/2\">L’episodio: \"Città\"</a></li>\n"
        val response = JSONObject().put("success", true).put("data", JSONObject().put("html", html)).toString(2)
        assertEquals(html, AnimeSaturnProvider.parseEpisodeChunk(response))
        assertNull(AnimeSaturnProvider.parseEpisodeChunk("""{"success":false,"data":{"html":"busy"}}"""))
        assertNull(AnimeSaturnProvider.parseEpisodeChunk("0"))
    }

    @Test fun saturnReadsNonceWithoutDependingOnQuoteStyleOrSpacing() {
        assertEquals("token", AnimeSaturnProvider.episodeNonce(Jsoup.parse("""<script>const nonce="token";</script>""")))
        assertEquals("other", AnimeSaturnProvider.episodeNonce(Jsoup.parse("""<script>var nonce   = 'other';</script>""")))
    }

    @Test fun saturnDetectsMissingEarlyEpisodesButAcceptsDoubleEpisodes() {
        assertTrue(AnimeSaturnProvider.hasEpisodeGaps(listOf(Episode(number = 10))))
        assertFalse(AnimeSaturnProvider.hasEpisodeGaps(listOf(
            Episode(number = 1, title = "Show Episodio 1-2 Streaming Sub ITA"), Episode(number = 3))))
    }

    @Test fun saturnReplacesAPartialSourceWithACompleteAlternative() {
        val primary = listOf(Episode(id = "ro/10", number = 10))
        val alternative = (1..10).map { Episode(id = "net/$it", number = it) }
        assertEquals(alternative, AnimeSaturnProvider.preferCompleteEpisodes(primary, alternative))
        // A fallback missing the latest episode must not replace the primary list.
        assertEquals(primary, AnimeSaturnProvider.preferCompleteEpisodes(primary, alternative.dropLast(1)))
    }
}
