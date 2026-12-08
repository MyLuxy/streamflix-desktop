package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.utils.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

object AniWorldProvider : Provider {
    override val name = "AniWorld"
    override val baseUrl = "https://aniworld.to/"
    override val logo = "${baseUrl}favicon.ico"
    override val language = "de"

    private fun absolute(path: String) = baseUrl.toHttpUrl().resolve(path)!!.toString()
    private fun seriesPath(id: String) = "/anime/" + id.substringAfter("/anime/", id)
        .removePrefix("stream/").trim('/').substringBefore('/')
    private suspend fun page(path: String): Document = withContext(Dispatchers.IO) {
        NetworkClient.default.newCall(Request.Builder().url(absolute(path)).build()).execute().use {
            check(it.isSuccessful) { "AniWorld HTTP ${it.code}" }
            Jsoup.parse(it.body?.string().orEmpty(), it.request.url.toString())
        }
    }

    internal fun parseShows(doc: Document): List<TvShow> =
        doc.select("a.v2-poster, a[href^=/anime/], .coverListItem a").mapNotNull { a ->
            val href = a.attr("href")
            val slug = href.substringAfter("/anime/", "").removePrefix("stream/").trim('/')
            if (slug.isBlank() || '/' in slug) return@mapNotNull null
            val title = a.selectFirst(".v2-poster__title")?.let { it.attr("title").ifBlank { it.text() } }
                ?: a.selectFirst("h3, h2")?.text() ?: a.selectFirst("img")?.attr("alt")?.takeIf { it.isNotBlank() } ?: a.text()
            if (title.isBlank()) return@mapNotNull null
            val img = a.selectFirst("img")
            val poster = img?.attr("data-src")?.ifBlank { null } ?: img?.attr("src")
            TvShow(id = slug, title = title, poster = poster?.let(::absolute))
        }.distinctBy { it.id }

    override suspend fun getHome(): List<Category> {
        val doc = page("/")
        val categories = doc.select("section").mapNotNull { section ->
            val shows = parseShows(Jsoup.parse(section.outerHtml(), baseUrl))
            val title = section.selectFirst("h2, h3")?.text()
            if (shows.isEmpty() || title.isNullOrBlank()) null else Category(title, shows)
        }
        return categories.ifEmpty { listOf(Category("Beliebt bei AniWorld", parseShows(doc))) }
    }
    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isBlank()) {
            if (page > 1) return emptyList()
            return page("/").select("a[href^=/genre/]").map {
                Genre(id = it.attr("href").substringAfterLast('/'), name = it.text())
            }.distinctBy { it.id }
        }
        val url = baseUrl.toHttpUrl().resolve("/suche")!!.newBuilder()
            .addQueryParameter("term", query).addQueryParameter("page", page.toString()).build()
        return parseShows(page(url.toString()))
    }
    override suspend fun getMovies(page: Int): List<Movie> = emptyList()
    override suspend fun getTvShows(page: Int): List<TvShow> {
        // The alphabet directory is a complete list, without server-side pagination.
        val all = parseShows(page("/animes"))
        return all.drop((page - 1).coerceAtLeast(0) * 50).take(50)
    }
    override suspend fun getMovie(id: String): Movie = error("AniWorld only provides series")

    override suspend fun getTvShow(id: String): TvShow {
        val path = seriesPath(id)
        val doc = page(path)
        val seasons = doc.select("a[data-season-pill], #stream > ul:first-child a").mapNotNull { a ->
            val href = a.attr("href")
            val number = Regex("staffel-(\\d+)").find(href)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            Season(id = href.removePrefix("/anime/").removePrefix("stream/"), number = number, title = "Staffel $number")
        }.distinctBy { it.id }.sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }
        val img = doc.selectFirst(".series-hero__poster img, .seriesCoverBox img")
        val poster = img?.attr("data-src")?.ifBlank { null } ?: img?.attr("src")
        return TvShow(
            id = path.removePrefix("/anime/"), title = doc.selectFirst("h1")?.text().orEmpty(),
            overview = doc.selectFirst("meta[property=og:description]")?.attr("content"),
            released = doc.selectFirst("a[href^=/jahr/]")?.text(), poster = poster?.let(::absolute),
            seasons = seasons,
            genres = doc.select(".series-hero__meta a[href^=/genre/], .genres a").map {
                Genre(id = it.attr("href").substringAfterLast('/'), name = it.text())
            }.distinctBy { it.id },
        )
    }

    internal fun parseEpisodes(doc: Document): List<Episode> =
        doc.select("tr.episode-row, tbody tr").mapNotNull { row ->
            val href = row.selectFirst("a[href*=episode-]")?.attr("href")
                ?: Regex("['\"]([^'\"]*/episode-\\d+)['\"]").find(row.attr("onclick"))?.groupValues?.get(1)
                ?: return@mapNotNull null
            val number = Regex("episode-(\\d+)").find(href)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            Episode(id = href.removePrefix("/anime/").removePrefix("stream/"), number = number,
                title = row.selectFirst(".episode-title-ger, strong")?.text()?.ifBlank { null } ?: "Episode $number")
        }.distinctBy { it.id }
    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> =
        parseEpisodes(page("/anime/" + seasonId.removePrefix("/anime/").removePrefix("stream/")))

    override suspend fun getGenre(id: String, page: Int) = Genre(
        id = id, name = id.replaceFirstChar { it.uppercase() }, shows = parseShows(page("/genre/$id?page=$page")),
    )
    override suspend fun getPeople(id: String, page: Int) = People(
        id = id, name = id, filmography = parseShows(page("/person/$id?page=$page")),
    )
    internal fun parseServers(doc: Document): List<Video.Server> {
        val modern = doc.select("[data-play-url]").map { button ->
            Video.Server(id = button.attr("data-link-id"),
                name = button.attr("data-provider-name") + " - " + button.attr("data-language-label"),
                src = absolute(button.attr("data-play-url")))
        }.distinctBy { it.src }
        return modern.ifEmpty {
            doc.select(".hosterSiteVideo li a[href]").map { a ->
                Video.Server(id = a.attr("href"), name = a.text(), src = absolute(a.attr("href")))
            }
        }
    }
    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> =
        parseServers(page("/anime/" + id.removePrefix("/anime/").removePrefix("stream/")))

    override suspend fun getVideo(server: Video.Server): Video {
        var link = server.src
        // Stop at the external host: following it here would fetch the video page twice.
        for (attempt in 0 until 5) {
            if (link.toHttpUrl().host != baseUrl.toHttpUrl().host) break
            link = withContext(Dispatchers.IO) {
                NetworkClient.noRedirects.newCall(Request.Builder().url(link).header("Referer", baseUrl).build()).execute().use { r ->
                    val target = r.header("Location") ?: Jsoup.parse(r.body?.string().orEmpty()).selectFirst("iframe[src]")?.attr("src")
                        ?: error("AniWorld redirect target missing (HTTP ${r.code})")
                    r.request.url.resolve(target)?.toString() ?: error("Invalid AniWorld redirect")
                }
            }
        }
        return Extractor.extract(link, server)
    }
}
