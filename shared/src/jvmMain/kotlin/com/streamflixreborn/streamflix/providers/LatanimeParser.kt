package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Element

internal object LatanimeParser {
    private fun absolute(value: String?) = value?.takeIf { it.isNotBlank() }
        ?.let { LatanimeProvider.baseUrl.toHttpUrl().resolve(it)?.toString() }
    private fun image(img: Element?): String? = sequenceOf("data-src", "data-lazy-src", "src")
        .mapNotNull { img?.attr(it)?.takeIf(String::isNotBlank) }
        .filterNot { it.startsWith("data:") || it.contains("/img/anime.png") || it.contains("/img/capblank.png") }
        .mapNotNull(::absolute).firstOrNull()

    private fun card(a: Element): TvShow? {
        val id = absolute(a.attr("href")) ?: return null
        if (!id.contains("/anime/")) return null
        val title = a.selectFirst(".span-slider, .seriedetails h2, .seriedetails h3, h3, h2")?.text()?.trim()
            ?: a.selectFirst("img")?.attr("alt")?.removePrefix("Ver ")?.removeSuffix(" online")?.trim()
        if (title.isNullOrBlank()) return null
        return TvShow(id = id, title = title, poster = image(a.selectFirst(".hero-poster img") ?: a.selectFirst("img")),
            banner = if (a.selectFirst(".carousel-caption") != null) image(a.selectFirst("img")) else null,
            overview = a.selectFirst(".p-slider")?.text())
    }
    fun shows(root: Element): List<TvShow> = root.select("a[href*=/anime/]").mapNotNull(::card).distinctBy { it.id }
    fun genres(root: Element): List<Genre> = root.select("a[href*=/genero/]").mapNotNull { a ->
        val name = a.text().trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Genre(id = a.attr("href").substringAfter("/genero/").trim('/'), name = name)
    }.distinctBy { it.id }

    fun home(root: Element): List<Category> {
        val featured = root.select(".carousel-item a[href*=/anime/]").mapNotNull(::card).distinctBy { it.id }
        val recent = root.select("a[href*=/anime/]").filter { a -> a.parents().none { it.hasClass("carousel-item") } }
            .mapNotNull(::card).distinctBy { it.id }
        val episodes = root.select("a[href*=/ver/]").mapNotNull { a ->
            val episodeUrl = absolute(a.attr("href")) ?: return@mapNotNull null
            val id = episodeUrl.replace("/ver/", "/anime/").replace(Regex("-episodio-\\d+/?$"), "")
            val title = a.selectFirst("img")?.attr("alt")?.takeIf { it.isNotBlank() }
                ?.replace(Regex("(?i)\\s*(?:cap[ií]tulo|episodio)\\s+\\d+.*$"), "")
                ?: a.text().replace(Regex("(?i)^episodio\\s+\\d+\\s*-\\s*"), "").trim()
            if (title.isBlank()) return@mapNotNull null
            TvShow(id = id, title = title, poster = image(a.selectFirst("img")))
        }.distinctBy { it.id }
        return listOf(Category(Category.FEATURED, featured), Category("Añadidos recientemente", episodes),
            Category("Series recientes", recent)).filter { it.list.isNotEmpty() }
    }

    fun details(root: Element, id: String): TvShow {
        val title = root.selectFirst("h1")?.text()?.trim()?.takeIf(String::isNotBlank)
            ?: root.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        val overview = root.selectFirst("p.my-2")?.text()?.takeIf(String::isNotBlank)
            ?: root.selectFirst("meta[property=og:description]")?.attr("content")
        return TvShow(id = id, title = title, overview = overview, poster = image(root.selectFirst(".serieimgficha img")),
            genres = genres(root), seasons = listOf(Season(id = id, number = 1, title = "Episodios")),
            recommendations = shows(root).filterNot { it.id == id })
    }

    fun episodes(root: Element): List<Episode> = root.select("a[href*=/ver/]").mapNotNull { a ->
        val id = absolute(a.attr("href")) ?: return@mapNotNull null
        val number = Regex("episodio-(\\d+)").find(id)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
        Episode(id = id, number = number, title = a.text().trim(), poster = image(a.selectFirst("img")))
    }.distinctBy { it.id }.sortedBy { it.number }
}
