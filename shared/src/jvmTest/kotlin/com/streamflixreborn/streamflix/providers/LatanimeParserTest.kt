package com.streamflixreborn.streamflix.providers

import org.jsoup.Jsoup
import kotlin.test.*

class LatanimeParserTest {
    @Test fun homeIncludesRecentSeriesAndEpisodesAlongsideHero() {
        val doc = Jsoup.parse("""
            <div class=carousel-item><a href=/anime/hero><img src=/hero-wide.jpg><span class=span-slider>Hero</span><div class=carousel-caption></div><div class=hero-poster><img data-src=/hero-poster.jpg src=/img/anime.png></div></a></div>
            <a href=/ver/recent-episodio-2><img src=/episode.jpg alt="Recent capitulo 2"><h3>Episodio 2 - Recent</h3></a>
            <a href=/anime/recent><img src=/recent.jpg><h3 class=title_cap>Recent</h3></a>
        """)
        val rows = LatanimeParser.home(doc)
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.list.isNotEmpty() })
        assertEquals("https://latanime.org/anime/recent", rows[1].list.single().let { (it as com.streamflixreborn.streamflix.models.TvShow).id })
        assertEquals("https://latanime.org/hero-poster.jpg", (rows.first().list.first() as com.streamflixreborn.streamflix.models.TvShow).poster)
    }
    @Test fun directoryUsesNewH2HeadingAndSkipsUnrelatedLinks() {
        val doc = Jsoup.parse("""<a href=/anime/example><div class=series><img src=/poster.jpg><div class=seriedetails><h2>Example</h2></div></div></a><a href=/other>Other</a>""")
        val show = LatanimeParser.shows(doc).single()
        assertEquals("Example", show.title)
        assertEquals("https://latanime.org/poster.jpg", show.poster)
    }
    @Test fun detailTitleAndSynopsisDoNotDependOnOldRowNesting() {
        val doc = Jsoup.parse("""<main><header><h1 class=h2>Example</h1></header><section><p class="my-2 opacity-75">Full synopsis.</p><div class=serieimgficha><img src=/poster.jpg></div><a href=/genero/aventura>Aventura</a></section></main>""")
        val show = LatanimeParser.details(doc, "https://latanime.org/anime/example")
        assertEquals("Example", show.title)
        assertEquals("Full synopsis.", show.overview)
        assertEquals("https://latanime.org/poster.jpg", show.poster)
        assertEquals("aventura", show.genres.single().id)
    }
    @Test fun episodeImagesAcceptSrcAndLazySrcAndResolveRelativeUrls() {
        val doc = Jsoup.parse("""<a href=/ver/example-episodio-2><img src=/thumb2.jpg>Episode 2</a><a href=/ver/example-episodio-1><img src=/img/capblank.png data-src=//images.example/thumb1.jpg>Episode 1</a>""")
        val episodes = LatanimeParser.episodes(doc)
        assertEquals(listOf(1, 2), episodes.map { it.number })
        assertEquals(listOf("https://images.example/thumb1.jpg", "https://latanime.org/thumb2.jpg"), episodes.map { it.poster })
    }
}
