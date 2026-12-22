package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.utils.NetworkClient
import com.streamflixreborn.streamflix.models.ListItem
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.extractors.VixSrcExtractor
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Episode
import com.streamflixreborn.streamflix.models.Genre
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.People
import com.streamflixreborn.streamflix.models.Season
import com.streamflixreborn.streamflix.models.Show
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.DnsResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import com.streamflixreborn.streamflix.utils.PlaybackProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Url
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object AnyMovieProvider : Provider {

    override val name = "AnyMovie"
    override val baseUrl = "https://anymovie.site"
    override val language = "en"
    override val logo = ""

    private val GENRES = listOf(
        "action" to "Action", "action-&-adventure" to "Action & Adventure", "adventure" to "Adventure",
        "animation" to "Animation", "comedy" to "Comedy", "crime" to "Crime", "documentary" to "Documentary",
        "drama" to "Drama", "family" to "Family", "fantasy" to "Fantasy", "history" to "History",
        "horror" to "Horror", "kids" to "Kids", "music" to "Music", "mystery" to "Mystery", "news" to "News",
        "reality" to "Reality", "romance" to "Romance", "sci-fi-&-fantasy" to "Sci-Fi & Fantasy",
        "science-fiction" to "Science Fiction", "soap" to "Soap", "talk" to "Talk", "thriller" to "Thriller",
        "tv-movie" to "TV Movie", "war" to "War", "war-&-politics" to "War & Politics", "western" to "Western",
    )

    private val client = NetworkClient.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .build()
            chain.proceed(request)
        }
        .readTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(30, TimeUnit.SECONDS)
        .dns(DnsResolver.doh)
        .build()

    private val service = Retrofit.Builder()
        .baseUrl("$baseUrl/")
        .addConverterFactory(JsoupConverterFactory.create())
        .client(client)
        .build()
        .create(AnyMovieService::class.java)

    private interface AnyMovieService {
        @GET
        suspend fun getPage(@Url url: String): Document
    }

    // every card needs its own detail fetch to get the tmdb id, a long gap here made each row take ~10s
    private val requestGate = Mutex()
    private var lastRequestAt: Long? = null
    private suspend fun sitePage(url: String): Document {
        requestGate.withLock {
            lastRequestAt?.let { last ->
                val wait = 40L - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - last)
                if (wait > 0) delay(wait)
            }
            lastRequestAt = System.nanoTime()
        }
        return service.getPage(url)
    }

    private data class CachedPage(val fetchedAt: Long, val document: Document)
    private val pageLoads = Semaphore(6)
    private val detailPages = Collections.synchronizedMap(object : LinkedHashMap<String, CachedPage>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPage>?) = size > 1000
    })
    private suspend fun detailPage(url: String): Document = pageLoads.withPermit {
        detailPages[url]?.takeIf { System.nanoTime() - it.fetchedAt < TimeUnit.HOURS.toNanos(1) }?.document
            ?: sitePage(url).also { detailPages[url] = CachedPage(System.nanoTime(), it) }
    }
    private val catalogClient = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val availableMovies = AvailableMovieCatalog {
        withContext(Dispatchers.IO) {
            catalogClient.newCall(Request.Builder().url("https://vixsrc.to/api/list/movie").build()).execute().use { r ->
                check(r.isSuccessful) { "Could not check the movie catalog (HTTP ${r.code})" }
                val data = JSONArray(r.body?.string().orEmpty())
                (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("tmdb_id")?.takeIf { id -> id.toLongOrNull() != null } }.toSet()
            }
        }
    }

    private val availableSeries = AvailableMovieCatalog {
        withContext(Dispatchers.IO) {
            catalogClient.newCall(Request.Builder().url("https://vixsrc.to/api/list/tv").build()).execute().use { r ->
                check(r.isSuccessful) { "Could not check the series catalog (HTTP ${r.code})" }
                val data = JSONArray(r.body?.string().orEmpty())
                (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("tmdb_id")?.takeIf { id -> id.toLongOrNull() != null } }.toSet()
            }
        }
    }
    private val playbackChecks = VerifiedPlaybackCache()
    private val playbackProbe = PlaybackProbe()

    private suspend fun confirmed(path: String): Boolean = playbackChecks.check(path) {
        withTimeoutOrNull(20_000L) {
            val video = VixSrcExtractor(language = language).extract("https://vixsrc.to/api/$path")
            playbackProbe.playable(video)
        } ?: false
    }

    internal fun firstEpisodePath(document: Document): String? = document.select("a.cf-episode-item[href]")
        .mapNotNull { Regex("""/season/(\d+)/episode/(\d+)""").find(it.attr("href"))?.let { match ->
            match.groupValues[1].toInt() to match.groupValues[2].toInt()
        } }.distinct().sortedWith(compareBy<Pair<Int, Int>> { if (it.first == 0) Int.MAX_VALUE else it.first }.thenBy { it.second })
        .firstOrNull()?.let { "${it.first}/${it.second}" }

    // Both films and series must pass the source inventory AND a real media probe.
    // In particular, unfiltered TV rows must not reintroduce unavailable titles into the home.
    private suspend fun available(items: List<ListItem>, verifiedOnly: Boolean = false): List<ListItem> = coroutineScope {
        val movies = async { if (items.any { it is Movie }) availableMovies.ids() else emptySet() }
        val series = async { if (items.any { it is TvShow }) availableSeries.ids() else emptySet() }
        val movieIds = movies.await()
        val seriesIds = series.await()
        filterListedItems(items, movieIds, seriesIds, document = { item ->
            val kind = if (item is Movie) "movie" else "tv"
            val url = "$baseUrl/$kind/${item.id}"
            if (verifiedOnly) detailPages[url]?.document else try { detailPage(url) } catch (e: retrofit2.HttpException) {
                if (e.code() == 404) null else throw e
            }
        }, verify = { if (verifiedOnly) playbackChecks.knownAvailable(it) else confirmed(it) })
    }

    internal suspend fun filterListedItems(
        items: List<ListItem>, movieIds: Set<String>, seriesIds: Set<String>,
        document: suspend (Show) -> Document?, verify: suspend (String) -> Boolean,
    ): List<ListItem> = coroutineScope {
        items.distinctBy { if (it is Show) "${it is Movie}/${it.id}" else it }.map { item -> async {
            if (item !is Show) return@async item
            val page = document(item) ?: return@async null
            val tmdb = extractTmdbId(page) ?: return@async null
            if (tmdb !in (if (item is Movie) movieIds else seriesIds)) return@async null
            val path = if (item is Movie) "movie/$tmdb" else {
                val episode = firstEpisodePath(page) ?: return@async null
                "tv/$tmdb/$episode"
            }
            if (!verify(path)) return@async null
            val detail = parseDetail(page)
            when (item) {
                is Movie -> item.copy(overview = detail.overview, banner = detail.banner)
                is TvShow -> item.copy(overview = detail.overview, banner = detail.banner)
            }
        } }.awaitAll().filterNotNull()
    }

    private fun getAbsoluteUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        return if (url.startsWith("http")) url else "$baseUrl$url"
    }

    // swiper cards use a sr-only "Title (Year)" heading, grid listing cards show them as separate divs
    private fun parseCard(a: Element): ListItem? {
        val href = a.attr("href")
        val poster = getAbsoluteUrl(a.selectFirst("img")?.attr("src"))
        val rating = a.selectFirst(".cf-radial-progress span")?.text()?.toDoubleOrNull()

        val gridTitle = a.selectFirst(".cf-film-title")?.text()?.trim()
        val (title, released) = if (gridTitle != null) {
            gridTitle to a.selectFirst(".cf-film-year")?.text()?.trim()
        } else {
            val srOnly = a.selectFirst("h3.sr-only")?.text()?.trim().orEmpty()
            val match = Regex("""^(.*)\s\((\d{4})\)$""").find(srOnly)
            if (match != null) match.groupValues[1] to match.groupValues[2] else srOnly to null
        }
        if (title.isBlank()) return null

        return when {
            href.contains("/movie/") -> Movie(id = href.substringAfter("/movie/").removeSuffix("/"), title = title, poster = poster, released = released, rating = rating)
            href.contains("/tv/") -> TvShow(id = href.substringAfter("/tv/").removeSuffix("/"), title = title, poster = poster, released = released, rating = rating)
            else -> null
        }
    }

    private fun parseCards(root: Element, selector: String = "a.cf-film-card") =
        root.select(selector).mapNotNull { parseCard(it) }

    // 2 seed rows instead of the homepage's own scraped sections, the real genre rows live in
    // CUSTOM_HOME_SECTIONS below (site's own /category/{slug} list, same as other providers)
    override suspend fun getHome(): List<Category> = coroutineScope {
        val moviesDeferred = async { getMovies(1) }
        val tvShowsDeferred = async { getTvShows(1) }
        listOfNotNull(
            moviesDeferred.await().takeIf { it.isNotEmpty() }?.let { Category(name = "Popular Movies", list = it) },
            tvShowsDeferred.await().takeIf { it.isNotEmpty() }?.let { Category(name = "Popular TV Shows", list = it) },
        )
    }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isBlank()) {
            if (page > 1) return emptyList()
            return GENRES.map { (id, label) -> Genre(id, label) }
        }
        if (page > 1) return emptyList()

        val document = sitePage("$baseUrl/search?q=${URLEncoder.encode(query, "UTF-8")}")
        return available(parseCards(document))
    }

    override suspend fun getMovies(page: Int): List<Movie> =
        available(parseCards(sitePage("$baseUrl/movies?sort=popular&page=$page"))).filterIsInstance<Movie>()

    override suspend fun getTvShows(page: Int): List<TvShow> =
        available(parseCards(sitePage("$baseUrl/tv-shows?sort=popular&page=$page"))).filterIsInstance<TvShow>()

    override suspend fun getGenre(id: String, page: Int): Genre {
        val document = sitePage("$baseUrl/category/$id?sort=popular&page=$page")
        val name = GENRES.find { it.first == id }?.second ?: document.selectFirst(".cf-page-title")?.text()?.trim() ?: id
        return Genre(id = id, name = name, shows = available(parseCards(document)).filterIsInstance<Show>(),
            nextPage = nextGenrePage(document, page))
    }

    // Follow source pagination even when every title on the current page was filtered out.
    internal fun nextGenrePage(document: Document, page: Int): Int? {
        val next = page + 1
        return next.takeIf {
            document.select("a.cf-page-btn[href], a[rel=next][href]").any { link ->
                baseUrl.toHttpUrlOrNull()?.resolve(link.attr("href"))
                    ?.queryParameter("page")?.toIntOrNull() == next
            }
        }
    }

    private data class DetailInfo(
        val title: String, val overview: String?, val poster: String?, val banner: String?,
        val released: String?, val runtime: Int?, val genres: List<Genre>, val cast: List<People>,
        val recommendations: List<Show>,
    )

    private fun parseDetail(document: Document): DetailInfo {
        val title = document.selectFirst("h1.sr-only")?.text()?.trim() ?: ""
        val banner = getAbsoluteUrl(document.selectFirst("figure.cf-detail-backdrop img")?.attr("src"))
        val poster = getAbsoluteUrl(document.selectFirst("figure.cf-detail-poster-fig img")?.attr("src"))
        val overview = document.selectFirst("p.cf-overview-text")?.text()?.trim()

        val headingText = document.selectFirst(".cf-detail-info-col h2")?.text().orEmpty()
        val released = Regex("""\((\d{4})\)""").find(headingText)?.groupValues?.get(1)

        val runtime = document.select("div.cf-detail-meta-row span")
            .firstNotNullOfOrNull { it.text().toMinutesOrNull() }

        val genres = document.select("div.cf-detail-genres a.cf-genre-pill").map {
            Genre(id = it.attr("href").substringAfter("/category/"), name = it.text().trim())
        }
        val cast = document.select("ul.cf-cast-list a.cf-cast-item").map {
            People(
                id = it.attr("href").substringAfter("/actor/"),
                name = it.selectFirst(".cf-cast-name")?.text()?.trim() ?: "",
                image = getAbsoluteUrl(it.selectFirst("img")?.attr("src")),
            )
        }
        val recommendations = parseCards(document).filterIsInstance<Show>()

        return DetailInfo(title, overview, poster, banner, released, runtime, genres, cast, recommendations)
    }

    override suspend fun getMovie(id: String): Movie {
        val info = parseDetail(detailPage("$baseUrl/movie/$id"))
        return Movie(
            id = id, title = info.title, overview = info.overview,
            poster = info.poster, banner = info.banner,
            released = info.released, runtime = info.runtime,
            genres = info.genres, cast = info.cast, recommendations = available(info.recommendations, verifiedOnly = true).filterIsInstance<Show>(),
        )
    }

    override suspend fun getTvShow(id: String): TvShow {
        val document = detailPage("$baseUrl/tv/$id")
        val info = parseDetail(document)

        val seasonNumbers = document.select("a.cf-episode-item").mapNotNull {
            Regex("""/season/(\d+)/episode/\d+""").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }

        return TvShow(
            id = id, title = info.title, overview = info.overview,
            poster = info.poster, banner = info.banner,
            released = info.released, runtime = info.runtime,
            genres = info.genres, cast = info.cast, recommendations = available(info.recommendations, verifiedOnly = true).filterIsInstance<Show>(),
            seasons = seasonNumbers.map { Season(id = "$id/$it", number = it, title = "Season $it") },
        )
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val showId = seasonId.substringBeforeLast("/")
        val seasonNumber = seasonId.substringAfterLast("/").toIntOrNull() ?: return emptyList()

        val document = detailPage("$baseUrl/tv/$showId")
        return document.select("a.cf-episode-item").mapNotNull { a ->
            val match = Regex("""/season/(\d+)/episode/(\d+)""").find(a.attr("href")) ?: return@mapNotNull null
            val (season, episode) = match.groupValues[1].toInt() to match.groupValues[2].toInt()
            if (season != seasonNumber) return@mapNotNull null
            Episode(
                id = "$showId/$season/$episode",
                number = episode,
                title = a.selectFirst(".cf-ep-title")?.text()?.trim(),
                overview = a.selectFirst(".cf-ep-desc")?.text()?.trim(),
                released = a.selectFirst(".cf-ep-meta-pill")?.text()?.trim(),
                poster = getAbsoluteUrl(a.selectFirst(".cf-ep-thumb img")?.attr("src")),
            )
        }.sortedBy { it.number }
    }

    override suspend fun getPeople(id: String, page: Int): People {
        if (page > 1) return People(id, "")

        val document = sitePage("$baseUrl/actor/$id")
        return People(
            id = id,
            name = document.selectFirst(".cf-actor-name")?.text()?.trim() ?: "",
            image = getAbsoluteUrl(document.selectFirst(".cf-actor-photo img")?.attr("src")),
            filmography = available(parseCards(document)).filterIsInstance<Show>(),
        )
    }

    // its own player just proxies a vidsrc-clone by tmdb id, skip it and hit those servers directly
    internal fun extractTmdbId(document: Document): String? {
        val fromPlayer = document.select("iframe[data-src], iframe[src]").firstNotNullOfOrNull { frame ->
            val source = frame.attr("data-src").ifBlank { frame.attr("src") }
            Regex("""/embed/(?:movie|tv)/(\d+)(?:[/?#]|$)""").find(source)?.groupValues?.get(1)
        }
        if (fromPlayer != null) return fromPlayer
        // Series detail pages have no player; their JSON-LD carries the canonical TMDB ID.
        return document.select("script[type=application/ld+json]").firstNotNullOfOrNull { script ->
            Regex("""https?://(?:www\.)?themoviedb\.org/(?:movie|tv)/(\d+)(?:["/#?]|$)""")
                .find(script.data().replace("\\/", "/"))?.groupValues?.get(1)
        }
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        val tmdbId = when (videoType) {
            is Video.Type.Movie -> extractTmdbId(detailPage("$baseUrl/movie/$id"))
            is Video.Type.Episode -> extractTmdbId(
                detailPage("$baseUrl/tv/${videoType.tvShow.id}")
            )
        } ?: return emptyList()

        val tmdbVideoType = when (videoType) {
            is Video.Type.Movie -> videoType.copy(id = tmdbId)
            is Video.Type.Episode -> videoType.copy(tvShow = videoType.tvShow.copy(id = tmdbId))
        }

        // Listing availability and playback must use the same verified source. Adding guessed
        // mirrors here caused timeouts and could not make absent titles available in the catalog.
        return listOf(VixSrcExtractor(language = language).server(tmdbVideoType))
    }

    override suspend fun getVideo(server: Video.Server): Video {
        try {
            val video = VixSrcExtractor(language = language).extract(server.src)
            check(playbackProbe.playable(video)) { "Source is no longer playable" }
            return video
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            playbackChecks.unavailable(server.src.substringAfter("/api/").substringBefore('?'))
            throw e
        }
    }

    private fun String.toMinutesOrNull(): Int? {
        val match = Regex("""(\d+)h\s*(\d+)m|(\d+)\s*min""").find(this) ?: return null
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[2].toIntOrNull() ?: match.groupValues[3].toIntOrNull() ?: 0
        return hours * 60 + minutes
    }
}
