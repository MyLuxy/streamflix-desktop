package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.*
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import kotlin.test.*

class AnyMovieAvailabilityTest {
    @Test fun paginationContinuesEvenOnAnEmptyFilteredPage() {
        val doc = Jsoup.parse("""<a class=cf-page-btn href="/category/action?page=2">2</a><a class=cf-page-btn href="/category/action?page=893">Last</a>""")
        assertEquals(2, AnyMovieProvider.nextGenrePage(doc, 1))
        assertNull(AnyMovieProvider.nextGenrePage(doc, 2))
    }

    @Test fun paginationDoesNotRestartOrJumpToTheLastPage() {
        val doc = Jsoup.parse("""<a class=cf-page-btn href="?page=1">First</a><a rel=next href="/category/comedy?sort=popular&page=3">Next</a>""")
        assertEquals(3, AnyMovieProvider.nextGenrePage(doc, 2))
        assertNull(AnyMovieProvider.nextGenrePage(doc, 3))
    }

    private fun series(tmdb: String) = Jsoup.parse("""
        <script type="application/ld+json">{"@type":"TVSeries","sameAs":["https://www.themoviedb.org/tv/$tmdb"]}</script>
        <a class=cf-episode-item href=/tv/show/season/1/episode/1>Episode 1</a>
    """)

    @Test fun missingSeriesCannotBypassTheFilterAlongsideAvailableMovies() = runBlocking {
        val items = listOf(Movie(id = "avatar", title = "Avatar"),
            TvShow(id = "k4yk-cannibal-poet", title = "Cannibal Poet"),
            TvShow(id = "78klt-can-you-hide-shaq", title = "Can You Hide... Shaq?"),
            TvShow(id = "available-show", title = "Available series"))
        val docs = mapOf("avatar" to Jsoup.parse("""<iframe data-src=/embed/movie/19995></iframe>"""),
            "k4yk-cannibal-poet" to series("340285"), "78klt-can-you-hide-shaq" to series("343625"),
            "available-show" to series("1399"))
        val probes = mutableListOf<String>()
        val results = AnyMovieProvider.filterListedItems(items, setOf("19995"), setOf("1399"),
            document = { docs[it.id] }, verify = { probes += it; true }).filterIsInstance<Show>()
        assertEquals(listOf("avatar", "available-show"), results.map { it.id })
        assertEquals(setOf("movie/19995", "tv/1399/1/1"), probes.toSet())
    }

    @Test fun aCatalogEntryWithAnUnplayableSourceIsNotDisplayed() = runBlocking {
        val results = AnyMovieProvider.filterListedItems(listOf(TvShow(id = "show", title = "Show")),
            emptySet(), setOf("1399"), document = { series("1399") }, verify = { false })
        assertTrue(results.isEmpty())
    }

    @Test fun metadataWithoutAnEpisodeCannotBeAdvertisedAsPlayable() = runBlocking {
        val doc = Jsoup.parse("""<script type=application/ld+json>{"sameAs":["https://www.themoviedb.org/tv/1399"]}</script>""")
        val results = AnyMovieProvider.filterListedItems(listOf(TvShow(id = "show", title = "Show")),
            emptySet(), setOf("1399"), document = { doc }, verify = { fail("Must not probe an invented episode") })
        assertTrue(results.isEmpty())
    }

    @Test fun firstEpisodeMatchesPlaybackOrderAndPrefersNormalSeasonsOverSpecials() {
        val doc = Jsoup.parse("""<a class=cf-episode-item href=/season/0/episode/1></a><a class=cf-episode-item href=/season/2/episode/4></a><a class=cf-episode-item href=/season/1/episode/2></a><a class=cf-episode-item href=/season/1/episode/1></a>""")
        assertEquals("1/1", AnyMovieProvider.firstEpisodePath(doc))
    }
}
