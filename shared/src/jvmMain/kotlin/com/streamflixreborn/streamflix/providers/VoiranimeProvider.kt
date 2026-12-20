package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Episode
import com.streamflixreborn.streamflix.models.Genre
import com.streamflixreborn.streamflix.models.ListItem
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.People
import com.streamflixreborn.streamflix.models.Season
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

object VoiranimeProvider : Provider {

    override val name = "Voiranime"
    override val baseUrl = "https://voiranime.cx/"
    override val logo = "https://www.google.com/s2/favicons?domain=voiranime.cx&sz=128"
    override val language = "fr"

    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private suspend fun load(path: String): Document = withContext(Dispatchers.IO) {
        val url = if (path.startsWith("http")) path else baseUrl + path.removePrefix("/")
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        NetworkClient.default.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Voiranime HTTP ${response.code}" }
            Jsoup.parse(response.body?.string().orEmpty(), url)
        }
    }

    private fun cleanTitle(text: String) = text.replace(Regex("""\s+"""), " ").trim()

    // home/listing cards and search cards use different markup
    internal fun parseShows(doc: Document): List<TvShow> {
        val listing = doc.select("div.page-item-detail").mapNotNull { item ->
            val link = item.selectFirst(".post-title a") ?: return@mapNotNull null
            TvShow(
                id = link.absUrl("href"),
                title = cleanTitle(link.text()),
                poster = item.selectFirst("img")?.let { posterOf(it) },
                rating = item.selectFirst(".score")?.text()?.toDoubleOrNull()?.takeIf { it > 0 },
            )
        }
        val results = doc.select("div.c-tabs-item__content").mapNotNull { item ->
            val link = item.selectFirst(".post-title a") ?: return@mapNotNull null
            TvShow(
                id = link.absUrl("href"),
                title = cleanTitle(link.text()),
                poster = item.selectFirst("img")?.let { posterOf(it) },
            )
        }
        return (listing + results).distinctBy { it.id }
    }

    // thumbs are 110px wide, the bigger srcset entry looks way better in the grid
    private fun posterOf(img: Element): String? {
        val srcset = img.attr("srcset").split(",").map { it.trim().substringBefore(" ") }.filter { it.isNotEmpty() }
        return srcset.getOrNull(1)?.let { runCatching { java.net.URI(img.baseUri()).resolve(it).toString() }.getOrDefault(it) }
            ?: img.absUrl("src").takeIf { it.isNotEmpty() }
    }

    override suspend fun getHome(): List<Category> {
        val pages = listOf("Derniers ajouts" to "", "VOSTFR" to "?filter=subbed", "VF" to "?filter=dubbed")
        return pages.mapNotNull { (title, path) ->
            val shows = runCatching { parseShows(load(path)) }.getOrDefault(emptyList())
            if (shows.isEmpty()) null else Category(title, shows)
        }
    }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isEmpty()) {
            return load("").select("a[href*=/anime-genre/]").map { it.absUrl("href") to cleanTitle(it.text()) }
                .filter { it.second.isNotEmpty() }.distinctBy { it.first }
                .map { (url, label) -> Genre(id = url.substringAfter("/anime-genre/").trim('/'), name = label) }
        }
        val doc = load("page/$page/?s=${URLEncoder.encode(query, "UTF-8")}&post_type=wp-manga")
        return parseShows(doc)
    }

    override suspend fun getMovies(page: Int): List<Movie> = emptyList()

    override suspend fun getTvShows(page: Int): List<TvShow> = parseShows(load("anime/page/$page/"))

    override suspend fun getTvShow(id: String): TvShow {
        val doc = load(id)
        return TvShow(
            id = id,
            title = cleanTitle(doc.selectFirst("h1")?.text().orEmpty()),
            overview = doc.selectFirst(".summary__content")?.text()?.trim()?.takeIf { it.isNotEmpty() },
            poster = doc.selectFirst(".summary_image img")?.let { posterOf(it) },
            rating = doc.selectFirst("#averagerating, .score")?.text()?.toDoubleOrNull()?.takeIf { it > 0 },
            genres = doc.select(".genres-content a").map { Genre(id = it.absUrl("href").substringAfter("/anime-genre/").trim('/'), name = it.text().trim()) },
            seasons = listOf(Season(id = id, number = 1, title = "Épisodes")),
        )
    }

    internal fun parseEpisodes(doc: Document): List<Episode> = doc.select("li.wp-manga-chapter a").mapNotNull { link ->
        val url = link.absUrl("href").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val label = cleanTitle(link.text())
        // slugs end like "...-10-vostfr", labels like "Dragon Ball Super Beerus - 10 VOSTFR - 10"
        val number = Regex("""-(\d+)(?:-[a-z]+)?/?$""").find(url)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""(\d+)\D*$""").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        Episode(id = url, number = number, title = label)
    }.distinctBy { it.id }.sortedBy { it.number }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> = parseEpisodes(load(seasonId))

    override suspend fun getGenre(id: String, page: Int): Genre {
        val shows = parseShows(load("anime-genre/$id/page/$page/"))
        return Genre(id = id, name = id, shows = shows, nextPage = if (shows.isEmpty()) null else page + 1)
    }

    override suspend fun getMovie(id: String): Movie = Movie(id = id, title = id)

    override suspend fun getPeople(id: String, page: Int): People = People(id = id, name = id)

    internal fun parseServers(doc: Document): List<Video.Server> {
        val raw = Regex("""thisChapterSources\s*=\s*(\{.*?});""", RegexOption.DOT_MATCHES_ALL).find(doc.html())
            ?.groupValues?.get(1) ?: return emptyList()
        val sources = JSONObject(raw)
        return sources.keys().asSequence().mapNotNull { label ->
            val src = Regex("""src="([^"]+)"""").find(sources.getString(label))?.groupValues?.get(1)
                ?: return@mapNotNull null
            Video.Server(id = label, name = label.removePrefix("LECTEUR ").trim(), src = src)
        }.toList()
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> = parseServers(load(id))

    override suspend fun getVideo(server: Video.Server): Video = Extractor.extract(server.src)
}
