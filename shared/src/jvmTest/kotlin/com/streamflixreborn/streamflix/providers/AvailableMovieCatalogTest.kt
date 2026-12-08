package com.streamflixreborn.streamflix.providers

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.*

class AvailableMovieCatalogTest {
    @Test fun concurrentRequestsShareOneInventoryLoad() = runBlocking {
        var loads = 0
        val catalog = AvailableMovieCatalog { loads++; kotlinx.coroutines.delay(10); setOf("1", "2") }
        val results = (1..10).map { async { catalog.ids() } }.awaitAll()
        assertEquals(1, loads)
        assertTrue(results.all { it == setOf("1", "2") })
    }
    @Test fun expiredInventorySurvivesNetworkFailureWithoutRepeatedRetries() = runBlocking {
        var now = 0L
        var loads = 0
        val catalog = AvailableMovieCatalog(ttlNanos = 10, clock = { now }) {
            if (++loads == 1) setOf("19995") else throw IOException("unreachable")
        }
        assertEquals(setOf("19995"), catalog.ids())
        now = 11
        assertEquals(setOf("19995"), catalog.ids())
        now += 1
        assertEquals(setOf("19995"), catalog.ids())
        assertEquals(2, loads)
        now += TimeUnit.MINUTES.toNanos(2)
        catalog.ids()
        assertEquals(3, loads)
    }
    @Test fun unavailableInventoryWithoutCacheIsAnErrorRatherThanEmptyCatalog() {
        var loads = 0
        val catalog = AvailableMovieCatalog { loads++; throw IOException("unreachable") }
        assertFailsWith<IOException> { runBlocking { catalog.ids() } }
        assertFailsWith<IOException> { runBlocking { catalog.ids() } }
        assertEquals(1, loads)
    }
    @Test fun playerIdCanBeRelativeOrAbsoluteWithoutUsingTheHostnameAsId() {
        for (src in listOf("/embed/movie/19995", "https://anymovie.site/embed/movie/19995?autoplay=1", "/embed/tv/1399/1/1")) {
            val expected = if (src.contains("/tv/")) "1399" else "19995"
            assertEquals(expected, AnyMovieProvider.extractTmdbId(Jsoup.parse("""<iframe data-src="$src"></iframe>""")))
        }
        assertNull(AnyMovieProvider.extractTmdbId(Jsoup.parse("""<iframe src=/embed/movie/not-a-number></iframe>""")))
        assertEquals("19995", AnyMovieProvider.extractTmdbId(Jsoup.parse("""<iframe src=about:blank></iframe><iframe src=/ads></iframe><iframe id=cfMoviePlayer data-src=/embed/movie/19995></iframe>""")))
    }
}
