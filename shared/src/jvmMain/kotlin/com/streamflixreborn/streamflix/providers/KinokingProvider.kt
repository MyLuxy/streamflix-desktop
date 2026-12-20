package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Episode
import com.streamflixreborn.streamflix.models.Genre
import com.streamflixreborn.streamflix.models.ListItem
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.People
import com.streamflixreborn.streamflix.models.Season
import com.streamflixreborn.streamflix.models.Show
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

object KinokingProvider : Provider {

    override val name = "Kinoking"
    override val baseUrl = "https://kinoking.cc/"
    override val logo = "https://www.google.com/s2/favicons?domain=kinoking.cc&sz=128"
    override val language = "de"

    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    // hosts we actually have extractors for, the site also lists a bunch of embeds we cant read
    private val SUPPORTED_HOSTS = Regex("""(?i)voe\.|dood|filemoon|veev\.|supervideo|dropload""")

    private suspend fun load(path: String): Document = withContext(Dispatchers.IO) {
        val url = if (path.startsWith("http")) path else baseUrl + path.removePrefix("/")
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        NetworkClient.default.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Kinoking HTTP ${response.code}" }
            Jsoup.parse(response.body?.string().orEmpty(), url)
        }
    }

    private fun showUrl(id: String, type: String) = if (type == "movie") "movie.php?id=$id" else "series.php?id=$id"

    private fun cardToShow(card: Element): Show? {
        val id = card.attr("data-id").takeIf { it.isNotEmpty() } ?: return null
        val title = card.attr("data-title").takeIf { it.isNotEmpty() } ?: return null
        val poster = card.attr("data-img").takeIf { it.isNotEmpty() }?.replace("/original/", "/w342/")
        val quality = card.attr("data-quality").takeIf { it.isNotEmpty() }
        return if (card.attr("data-type") == "movie") Movie(id = showUrl(id, "movie"), title = title, poster = poster, quality = quality)
        else TvShow(id = showUrl(id, "series"), title = title, poster = poster, quality = quality)
    }

    private const val CARD = ".fav-data-source[data-id][data-type]:not(.hero-slide)"

    internal fun parseCards(root: Element): List<Show> = root.select(CARD).mapNotNull(::cardToShow).distinctBy { it.id }

    // sections are plain h2 headings followed by cards, no wrapper to select on
    internal fun parseHome(doc: Document): List<Category> {
        val sections = linkedMapOf<String, MutableList<Show>>()
        var current: String? = null
        for (el in doc.select("h2, $CARD")) {
            if (el.tagName() == "h2") {
                current = listOf("Top Filme", "Top Serien", "Neue Releases").firstOrNull { el.text().contains(it, ignoreCase = true) }
            } else {
                val section = current ?: continue
                cardToShow(el)?.let { sections.getOrPut(section) { mutableListOf() }.add(it) }
            }
        }
        return sections.map { (name, shows) -> Category(name, shows.distinctBy { it.id }) }
    }

    private suspend fun feed(name: String, page: Int): List<Show> =
        parseCards(load("index.php?genre=$name&view=grid&page=$page"))

    // site filters on tmdb genre ids
    private val genres = listOf(
        "28" to "Action", "12" to "Abenteuer", "35" to "Komödie", "18" to "Drama", "27" to "Horror", "53" to "Thriller",
        "878" to "Science Fiction", "14" to "Fantasy", "16" to "Animation", "80" to "Krimi", "10749" to "Liebe",
    )

    override suspend fun getHome(): List<Category> = coroutineScope {
        val home = async { parseHome(load("index.php")) }
        val feeds = listOf("Aktuelle Filme" to "current-movies", "Aktuelle Serien" to "current-series", "Trending" to "top10-movies")
            .map { (title, name) -> title to async { runCatching { feed(name, 1) }.getOrDefault(emptyList()) } }
        home.await() + feeds.mapNotNull { (title, list) -> list.await().takeIf { it.isNotEmpty() }?.let { Category(title, it) } }
    }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isEmpty()) return genres.map { (id, name) -> Genre(id = id, name = name) }
        val doc = load("index.php?search=${URLEncoder.encode(query, "UTF-8")}&filter=all&view=grid&page=$page")
        return parseCards(doc)
    }

    override suspend fun getMovies(page: Int): List<Movie> = feed("current-movies", page).filterIsInstance<Movie>()

    override suspend fun getTvShows(page: Int): List<TvShow> = feed("current-series", page).filterIsInstance<TvShow>()

    private fun titleParts(doc: Document): Triple<String, String?, Double?> {
        val raw = doc.title()
        val match = Regex("""^(.*?)\s*\((\d{4})\)""").find(raw)
        val title = match?.groupValues?.get(1)?.trim() ?: raw.substringBefore(" JETZT").trim()
        val rating = Regex("""⭐\s*([\d.]+)""").find(raw)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }
        return Triple(title, match?.groupValues?.get(2), rating)
    }

    // first p.leading-relaxed on series pages is the adblock nag
    private fun overview(doc: Document) = doc.select("p.leading-relaxed").map { it.text().trim() }
        .firstOrNull { it.length > 40 && !it.contains("Ad-Blocker", ignoreCase = true) }

    private fun posterOf(doc: Document) = Regex("""img:\s*["']([^"']+)["']""").find(doc.html())
        ?.groupValues?.get(1)?.replace("\\/", "/")

    private fun bannerOf(doc: Document) = Regex("""background-image:\s*url\(['"]?([^'")]+)""").find(doc.html())
        ?.groupValues?.get(1)?.replace("\\/", "/")?.replace("/w500/", "/w1280/")

    override suspend fun getMovie(id: String): Movie {
        val doc = load(id)
        val (title, year, rating) = titleParts(doc)
        return Movie(id = id, title = title, released = year, rating = rating, overview = overview(doc), poster = posterOf(doc), banner = bannerOf(doc))
    }

    internal fun parseEpisodes(doc: Document): JSONArray {
        val raw = Regex("""allEpisodesData\s*=\s*(\[.*?]);\s*\n""", RegexOption.DOT_MATCHES_ALL).find(doc.html())
            ?.groupValues?.get(1) ?: return JSONArray()
        return JSONArray(raw)
    }

    override suspend fun getTvShow(id: String): TvShow {
        val doc = load(id)
        val (title, year, rating) = titleParts(doc)
        val episodes = parseEpisodes(doc)
        val seasons = (0 until episodes.length()).map { episodes.getJSONObject(it).optInt("season_number") }
            .distinct().sorted().map { Season(id = "$id|$it", number = it, title = "Staffel $it") }
        return TvShow(
            id = id, title = title, released = year, rating = rating, overview = overview(doc),
            poster = posterOf(doc), banner = bannerOf(doc), seasons = seasons,
        )
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val showId = seasonId.substringBeforeLast("|")
        val season = seasonId.substringAfterLast("|").toIntOrNull() ?: return emptyList()
        val episodes = parseEpisodes(load(showId))
        return (0 until episodes.length()).map { episodes.getJSONObject(it) }
            .filter { it.optInt("season_number") == season && hasLinks(it.optString("video_links")) }
            .sortedBy { it.optInt("episode_number") }
            .map { ep ->
                Episode(
                    id = "$showId|${ep.optString("id")}",
                    number = ep.optInt("episode_number"),
                    title = ep.optString("name").takeIf { it.isNotEmpty() && it != "null" },
                    released = ep.optString("air_date").takeIf { it.isNotEmpty() && it != "null" },
                    poster = ep.optString("still_path").takeIf { it.isNotEmpty() && it != "null" }
                        ?.let { "https://image.tmdb.org/t/p/w300$it" },
                    overview = ep.optString("overview").takeIf { it.isNotEmpty() && it != "null" },
                )
            }
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        val shows = feed(id, page)
        return Genre(id = id, name = genres.firstOrNull { it.first == id }?.second ?: id, shows = shows, nextPage = if (shows.isEmpty()) null else page + 1)
    }

    override suspend fun getPeople(id: String, page: Int): People = People(id = id, name = id)

    internal fun movieServers(doc: Document): List<Video.Server> {
        val raw = Regex("""const SERVERS\s*=\s*(\[.*?]);\s*\n""", RegexOption.DOT_MATCHES_ALL).find(doc.html())
            ?.groupValues?.get(1) ?: return emptyList()
        val servers = JSONArray(raw)
        return (0 until servers.length()).map { servers.getJSONObject(it) }
            .filterNot { it.optBoolean("is_huhu_direct") }
            .flatMap { server ->
                val mirrors = server.optJSONArray("mirrors") ?: JSONArray()
                (0 until mirrors.length()).map { server.optString("name") to mirrors.getString(it) }
            }
            .filter { (_, url) -> SUPPORTED_HOSTS.containsMatchIn(url) }
            .distinctBy { it.second }
            .sortedByDescending { (label, _) -> label.contains("(DE)") || label.contains("DE)") }
            .map { (label, url) -> Video.Server(id = url, name = label, src = url) }
    }

    // unreleased episodes are listed as tmdb_* placeholders with no links at all
    private fun hasLinks(raw: String) = raw.split(Regex("""[\s,|]+""")).any { it.startsWith("http") && SUPPORTED_HOSTS.containsMatchIn(it) }

    internal fun episodeServers(doc: Document, episodeId: String): List<Video.Server> {
        val episodes = parseEpisodes(doc)
        val episode = (0 until episodes.length()).map { episodes.getJSONObject(it) }
            .firstOrNull { it.optString("id") == episodeId } ?: return emptyList()
        return episode.optString("video_links").split(Regex("""[\s,|]+"""))
            .filter { it.startsWith("http") && SUPPORTED_HOSTS.containsMatchIn(it) }
            .distinct()
            .map { url -> Video.Server(id = url, name = url.substringAfter("//").substringBefore("/"), src = url) }
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> = when (videoType) {
        is Video.Type.Movie -> movieServers(load(id))
        is Video.Type.Episode -> episodeServers(load(id.substringBeforeLast("|")), id.substringAfterLast("|"))
    }

    override suspend fun getVideo(server: Video.Server): Video = Extractor.extract(server.src)
}
