package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.ListItem

import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Episode
import com.streamflixreborn.streamflix.models.Genre
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.People
import com.streamflixreborn.streamflix.models.Season
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.DnsResolver
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.streamflixreborn.streamflix.utils.NetworkClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import com.streamflixreborn.streamflix.utils.UserPreferences
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Path

object WiflixProvider : Provider, ProviderPortalUrl, ProviderConfigUrl {

    override val name = "Wiflix"

    override val defaultPortalUrl: String = "https://ww1.wiflix-adresses.fun/"
    override val portalUrl: String = defaultPortalUrl
        get() {
            val cachePortalURL = UserPreferences.getProviderCache(this, UserPreferences.PROVIDER_PORTAL_URL)
            return cachePortalURL.ifEmpty{ field }
        }

    override val defaultBaseUrl: String = "https://flemmix.land/"
    override val baseUrl: String = defaultBaseUrl
        get() {
            val cacheURL = UserPreferences.getProviderCache(this, UserPreferences.PROVIDER_URL)
            return cacheURL.ifEmpty{ field }
        }

    override val logo: String
        get() {
            var cacheLogo = UserPreferences.getProviderCache(this,UserPreferences.PROVIDER_LOGO)
            return cacheLogo.ifEmpty { "" }
        }

    override val language = "fr"
    override val changeUrlMutex = Mutex()

    private lateinit var service: Service
    private var serviceInitialized = false
    private val initializationMutex = Mutex()

    // false once a page returns fewer items than asked, dont bother paging past that
    private var hasMore = true

    override suspend fun getHome(): List<Category> {
        initializeService()
        val document = service.getHome()

        val categories = mutableListOf<Category>()

        categories.add(
            Category(
                name = "TOP Séries",
                list = document.select("div.block-main").getOrNull(0)?.select("div.mov")?.map {
                    TvShow(
                        id = it.selectFirst("a.mov-t")
                            ?.attr("href")?.substringAfterLast("/")
                            ?: "",
                        title = listOfNotNull(
                            it.selectFirst("a.mov-t")?.text(),
                            it.selectFirst("span.block-sai")?.text(),
                        ).joinToString(" - "),
                        poster = it.selectFirst("img")
                            ?.attr("src")?.let { src -> baseUrl + src },
                    )
                } ?: emptyList(),
            )
        )

        categories.add(
            Category(
                name = "TOP Films",
                list = document.select("div.block-main").getOrNull(1)?.select("div.mov")?.map {
                    Movie(
                        id = it.selectFirst("a.mov-t")
                            ?.attr("href")?.substringAfterLast("/")
                            ?: "",
                        title = it.selectFirst("a.mov-t")
                            ?.text()
                            ?: "",
                        poster = it.selectFirst("img")
                            ?.attr("src")?.let { src -> baseUrl + src },
                    )
                } ?: emptyList(),
            )
        )
        categories.add(
            Category(
                name = "Films Anciens",
                list = document.select("div.block-main").getOrNull(2)?.select("div.mov")?.map {
                    Movie(
                        id = it.selectFirst("a.mov-t")
                            ?.attr("href")?.substringAfterLast("/")
                            ?: "",
                        title = it.selectFirst("a.mov-t")
                            ?.text()
                            ?: "",
                        poster = it.selectFirst("img")
                            ?.attr("src")?.let { src -> baseUrl + src },
                    )
                } ?: emptyList(),
            )
        )

        return categories
    }

    suspend fun ignoreSource(source: String): Boolean {
        if (arrayOf("netu", "vudeo").any { it.equals(source, true)})
            return true
        return false
    }

    // data-v is base64 of the rot13'd url, same as the site's own decodeStream()
    private fun serverSrc(a: Element, document: Document): String {
        val raw = a.attr("data-v")
        if (raw.isEmpty()) return a.attr("onclick").substringAfter("loadVideo('").substringBeforeLast("'")
        if (raw.startsWith("http") || raw.startsWith("//")) return document.location().toHttpUrl().resolve(raw).toString()
        if (raw.startsWith("fx1_") || raw.startsWith("sk1_")) {
            return "wiflix-player:" + JSONObject()
                .put("page", document.location()).put("fields", JSONObject(playerFields(raw, document.html())))
        }
        val decoded = runCatching { String(java.util.Base64.getDecoder().decode(raw)) }.getOrDefault(raw)
        return decoded.map { c ->
            when (c) {
                in 'a'..'z' -> 'a' + (c - 'a' + 13) % 26
                in 'A'..'Z' -> 'A' + (c - 'A' + 13) % 26
                else -> c
            }
        }.joinToString("")
    }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        initializeService()

        if (page <= 1) {
            hasMore = true
        }

        if (query.isEmpty()) {
            val document = service.getHome()

            val genres = document.select("div.side-b").getOrNull(1)?.select("ul li")?.map {
                Genre(
                    id = it.selectFirst("a")
                        ?.attr("href")?.substringBeforeLast("/")?.substringAfterLast("/")
                        ?: "",
                    name = it.selectFirst("a")
                        ?.text()
                        ?: "",
                )
            } ?: emptyList()

            return genres
        }

        if (page > 1 && !hasMore) return emptyList()

        val document = service.search(
            story = query,
            searchStart = page,
        )

        // #no-results-rec is a hidden "recommendations" block, not real results
        val results = document.select("div.mov")
            .filter { el -> el.parents().none { parent -> parent.id() == "no-results-rec" } }
            .mapNotNull {
            val showId = it.selectFirst("a.mov-t")
                ?.attr("href")?.substringAfterLast("/")
                ?: ""
            val showPoster = it.selectFirst("img")
                ?.attr("src")?.let { src -> baseUrl + src }

            val href = it.selectFirst("a.mov-t")
                ?.attr("href")
                ?: ""
            if (href.contains("film-en-streaming/") || href.contains("film-ancien/")) {
                Movie(
                    id = showId,
                    title = it.selectFirst("a.mov-t")
                        ?.text()
                        ?: "",
                    poster = showPoster,
                )
            } else if (href.contains("serie-en-streaming/") || href.contains("vf/")) {
                TvShow(
                    id = showId,
                    title = listOfNotNull(
                        it.selectFirst("a.mov-t")?.text(),
                        it.selectFirst("span.block-sai")?.text(),
                    ).joinToString(" - "),
                    poster = showPoster,
                )
            } else {
                null
            }
        }

        val navElement = document.selectFirst(".navigation")
        hasMore = if (navElement != null) {
            val pageNumbers = navElement.select("a, span")
                .mapNotNull { it.text().trim().toIntOrNull() }
            val maxPage = pageNumbers.maxOrNull() ?: 1
            maxPage > page
        } else {
            results.size >= 20
        }

        return results
    }

    override suspend fun getMovies(page: Int): List<Movie> {
        initializeService()
        val document = service.getMovies(page)

        val movies = document.select("div.mov").map {
            Movie(
                id = it.selectFirst("a.mov-t")
                    ?.attr("href")?.substringAfterLast("/")
                    ?: "",
                title = it.selectFirst("a.mov-t")
                    ?.text()
                    ?: "",
                poster = it.selectFirst("img")
                    ?.attr("src")?.let { src -> baseUrl + src },
            )
        }

        return movies
    }

    override suspend fun getTvShows(page: Int): List<TvShow> {
        initializeService()
        val document = service.getTvShows(page)

        val tvShows = document.select("div.mov").map {
            TvShow(
                id = it.selectFirst("a.mov-t")
                    ?.attr("href")?.substringAfterLast("/")
                    ?: "",
                title = listOfNotNull(
                    it.selectFirst("a.mov-t")?.text(),
                    it.selectFirst("span.block-sai")?.text(),
                ).joinToString(" - "),
                poster = it.selectFirst("img")
                    ?.attr("src")?.let { src -> baseUrl + src },
            )
        }

        return tvShows
    }

    override suspend fun getMovie(id: String): Movie {
        initializeService()
        val document = service.getMovie(id)

        val movie = Movie(
            id = id,
            title = document.selectFirst("header.full-title h1")
                ?.text()
                ?: "",
            overview = document.selectFirst("div.screenshots-full")
                ?.ownText()
                ?.substringAfter("en Streaming Complet:")
                ?.trim(),
            released = document.select("ul.mov-list li")
                .find {
                    it.selectFirst("div.mov-label")?.text()?.contains("Date de sortie") == true
                }
                ?.selectFirst("div.mov-desc")
                ?.text()?.trim(),
            runtime = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("Durée") == true }
                ?.selectFirst("div.mov-desc")
                ?.text()?.let {
                    val hours = it.substringBefore("h").toIntOrNull() ?: 0
                    val minutes =
                        it.substringBeforeLast("min").substringAfterLast("h").trim().toIntOrNull() ?: 0
                    hours * 60 + minutes
                }?.takeIf { it != 0 },
            quality = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("Qualité") == true }
                ?.selectFirst("div.mov-desc")
                ?.text(),
            poster = document.selectFirst("img#posterimg")
                ?.attr("src")?.let { baseUrl + it },

            genres = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("GENRE") == true }
                ?.select("div.mov-desc a")?.mapNotNull {
                    if (it.text() == "Film") return@mapNotNull null

                    Genre(
                        id = it.attr("href").substringBeforeLast("/").substringAfterLast("/"),
                        name = it.text(),
                    )
                }
                ?: emptyList(),
            directors = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("ALISATEUR") == true }
                ?.selectFirst("div.mov-desc span")
                ?.let { element ->
                    element.text()
                        .split(", ")
                        .mapIndexed { index, name ->
                            People(
                                id = "director$index",
                                name = name,
                            )
                        }
                }
                ?: emptyList(),
            cast = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("ACTEURS") == true }
                ?.select("div.mov-desc a")?.map {
                    People(
                        id = it.attr("href").substringBeforeLast("/").substringAfterLast("/"),
                        name = it.text(),
                    )
                }
                ?: emptyList(),
            recommendations = document.select("div.related div.item").mapNotNull {
                if (it.hasClass("cloned")) return@mapNotNull null

                val showId = it.selectFirst("a")
                    ?.attr("href")?.substringAfterLast("/")
                    ?: ""
                val showTitle = it.selectFirst("span.title1")
                    ?.text()
                    ?: ""
                val showPoster = it.selectFirst("img")
                    ?.attr("src")?.let { src -> baseUrl + src }

                val href = it.selectFirst("a")
                    ?.attr("href")
                    ?: ""
                if (href.contains("film-en-streaming/") || href.contains("film-ancien/")) {
                    Movie(
                        id = showId,
                        title = showTitle,
                        poster = showPoster,
                    )
                } else if (href.contains("serie-en-streaming/") || href.contains("vf/")) {
                    TvShow(
                        id = showId,
                        title = showTitle,
                        poster = showPoster,
                    )
                } else {
                    null
                }
            }
        )

        return movie
    }

    override suspend fun getTvShow(id: String): TvShow {
        initializeService()
        val document = service.getTvShow(id)
        val title = document.selectFirst("header.full-title h1")
            ?.text()
            ?: ""
        val seasonNumber = title.substringAfter("Saison ").trim().toIntOrNull() ?: 0
        val tvShow = TvShow(
            id = id,
            title = title,
            overview = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("Synopsis") == true }
                ?.selectFirst("div.mov-desc")
                ?.text()
                ?.substringAfter("en Streaming Complet:")
                ?.trim(),
            released = document.select("ul.mov-list li")
                .find {
                    it.selectFirst("div.mov-label")?.text()?.contains("Date de sortie") == true
                }
                ?.selectFirst("div.mov-desc")
                ?.text()?.trim(),
            runtime = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("Durée") == true }
                ?.selectFirst("div.mov-desc")
                ?.text()?.let {
                    val hours = it.substringBefore("h").toIntOrNull() ?: 0
                    val minutes =
                        it.substringBeforeLast(" mn").substringAfterLast(" ").toIntOrNull() ?: 0
                    hours * 60 + minutes
                }?.takeIf { it != 0 },
            poster = document.selectFirst("img#posterimg")
                ?.attr("src")?.let { baseUrl + it },

            seasons = listOfNotNull(
                Season(
                    id = "$id/blocvostfr",
                    title = "Épisodes - VOSTFR",
                    number = seasonNumber
                ).takeIf { document.select("div.blocvostfr ul.eplist li").size > 0 },
                Season(
                    id = "$id/blocfr",
                    title = "Épisodes - VF",
                    number = seasonNumber
                ).takeIf { document.select("div.blocfr ul.eplist li").size > 0 },
            ),
            directors = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("ALISATEUR") == true }
                ?.selectFirst("div.mov-desc span")
                ?.let { element ->
                    element.text()
                        .split(", ")
                        .mapIndexed { index, name ->
                            People(
                                id = "director$index",
                                name = name,
                            )
                        }
                }
                ?: emptyList(),
            cast = document.select("ul.mov-list li")
                .find { it.selectFirst("div.mov-label")?.text()?.contains("ACTEURS") == true }
                ?.select("div.mov-desc a")?.map {
                    People(
                        id = it.attr("href").substringBeforeLast("/").substringAfterLast("/"),
                        name = it.text(),
                    )
                }
                ?: emptyList(),
            recommendations = document.select("div.related div.item").mapNotNull {
                if (it.hasClass("cloned")) return@mapNotNull null

                val showId = it.selectFirst("a")
                    ?.attr("href")?.substringAfterLast("/")
                    ?: ""
                val showTitle = it.selectFirst("span.title1")
                    ?.text()
                    ?: ""
                val showPoster = it.selectFirst("img")
                    ?.attr("src")?.let { src -> baseUrl + src }

                val href = it.selectFirst("a")
                    ?.attr("href")
                    ?: ""
                if (href.contains("film-en-streaming/") || href.contains("film-ancien/")) {
                    Movie(
                        id = showId,
                        title = showTitle,
                        poster = showPoster,
                    )
                } else if (href.contains("serie-en-streaming/") || href.contains("vf/")) {
                    TvShow(
                        id = showId,
                        title = showTitle,
                        poster = showPoster,
                    )
                } else {
                    null
                }
            }
        )

        return tvShow
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        initializeService()
        val (tvShowId, className) = seasonId.split("/")

        val document = service.getTvShow(tvShowId)

        val episodes = document.select("div.$className ul.eplist li").map {
            Episode(
                id = "$tvShowId/${it.attr("rel")}",
                number = it.text().substringAfter("Episode ").toIntOrNull() ?: 0,
                title = it.text(),
            )
        }

        return episodes
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        initializeService()
        val document = service.getGenre(id, page)

        val genre = Genre(
            id = id,
            name = "",

            shows = document.select("div.mov").map {
                Movie(
                    id = it.selectFirst("a.mov-t")
                        ?.attr("href")?.substringAfterLast("/")
                        ?: "",
                    title = it.selectFirst("a.mov-t")
                        ?.text()
                        ?: "",
                    poster = it.selectFirst("img")
                        ?.attr("src")?.let { src -> baseUrl + src },
                )
            },
        )

        return genre
    }

    override suspend fun getPeople(id: String, page: Int): People {
        initializeService()
        val document = try {
            service.getPeople(id, page)
        } catch (e: HttpException) {
            when (e.code()) {
                404 -> return People(id, "")
                else -> throw e
            }
        }


        val people = People(
            id = id,
            name = "",

            filmography = document.select("div.mov").mapNotNull {
                val showId = it.selectFirst("a.mov-t")
                    ?.attr("href")?.substringAfterLast("/")
                    ?: ""
                val showPoster = it.selectFirst("img")
                    ?.attr("src")?.let { src -> baseUrl + src }

                val href = it.selectFirst("a.mov-t")
                    ?.attr("href")
                    ?: ""
                if (href.contains("film-en-streaming/") || href.contains("film-ancien/")) {
                    Movie(
                        id = showId,
                        title = it.selectFirst("a.mov-t")
                            ?.text()
                            ?: "",
                        poster = showPoster,
                    )
                } else if (href.contains("serie-en-streaming/") || href.contains("vf/")) {
                    TvShow(
                        id = showId,
                        title = listOfNotNull(
                            it.selectFirst("a.mov-t")?.text(),
                            it.selectFirst("span.block-sai")?.text(),
                        ).joinToString(" - "),
                        poster = showPoster,
                    )
                } else {
                    null
                }
            },
        )

        return people
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        initializeService()
        val servers = when (videoType) {
            is Video.Type.Episode -> {
                val (tvShowId, rel) = id.split("/")

                val document = service.getTvShow(tvShowId)

                document.select("div.$rel a").
                    filter { ignoreSource(it.text().trim() ) == false }.
                    mapIndexed { index, it ->
                        Video.Server(
                            id = it.selectFirst("span")
                                ?.text()
                                ?: index.toString(),
                            name = it.selectFirst("span")
                                ?.text()
                                ?: "",
                            src = serverSrc(it, document),
                    )
                }
            }

            is Video.Type.Movie -> {
                val document = service.getMovie(id)

                document.select("div.tabs-sel a").
                    filter { ignoreSource(it.text().trim() ) == false }.
                    mapIndexed { index, it ->
                        Video.Server(
                            id = it.selectFirst("span")
                                ?.text()
                                ?: index.toString(),
                            name = it.selectFirst("span")
                                ?.text()
                                ?: "",
                            src = serverSrc(it, document),
                    )
                }
            }
        }

        return servers
    }

    override suspend fun getVideo(server: Video.Server): Video {
        val source = if (server.src.startsWith("wiflix-player:")) {
            val payload = JSONObject(server.src.removePrefix("wiflix-player:"))
            val page = payload.getString("page").toHttpUrl()
            val fields = payload.getJSONObject("fields")
            val body = FormBody.Builder().apply {
                fields.keys().forEach { add(it, fields.getString(it)) }
            }.build()
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(page.resolve("/ajax_player.php")!!)
                    .header("Referer", page.toString()).header("Cookie", "h_check=25").post(body).build()
                NetworkClient.default.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Wiflix player HTTP ${response.code}" }
                    JSONObject(response.body?.string().orEmpty()).optString("u")
                        .takeIf { it.startsWith("http") } ?: error("Wiflix player did not return a URL")
                }
            }
        } else server.src
        val video = Extractor.extract(source)

        return video
    }

    // var names are randomized per page, so everything is found by how it's used
    internal fun playerFields(token: String, html: String): Map<String, String> {
        val concat = Regex("""(\w+)=(\w+)\.concat\((\w+)\)""").find(html) ?: return legacyPlayerFields(token, html)
        val arrays = Regex("""(\w+)=\[([\d,\s]+)]""").findAll(html).associate { m ->
            m.groupValues[1] to m.groupValues[2].split(',').map { it.trim().toInt() }
        }
        val values = Regex("""(\w+)=\((-?\d+)\s*([+\-^])\s*(\d+)\)""").findAll(html).associate { m ->
            val a = m.groupValues[2].toLong()
            val b = m.groupValues[4].toLong()
            m.groupValues[1] to when (m.groupValues[3]) { "+" -> a + b; "-" -> a - b; else -> a xor b }
        }
        fun value(name: String) = values[name] ?: error("Wiflix player parameter $name missing")
        val (offset, step) = Regex("""\(\((\w+)\+\(i\*(\w+)\)\)&127\)""").find(html)?.destructured
            ?: error("Wiflix player key missing")
        val (seed, _) = Regex("""h=\((\w+)\+(\w+)\)&0x7fffffff""").find(html)?.destructured
            ?: error("Wiflix player seed missing")
        val mul = Regex("""p1=\(h\*(\w+)\)""").find(html)?.groupValues?.get(1) ?: error("Wiflix player multiplier missing")
        val add = Regex("""h=\(\(p1\^p2\)\+(\w+)\)&0x7fffffff""").find(html)?.groupValues?.get(1)
            ?: error("Wiflix player increment missing")
        val encoded = (arrays[concat.groupValues[2]].orEmpty() + arrays[concat.groupValues[3]].orEmpty())
            .takeIf { it.isNotEmpty() } ?: error("Wiflix player key missing")
        val keyParts = encoded.mapIndexed { i, n -> (n xor (((value(offset) + i * value(step)) and 127).toInt())).toChar() }
            .joinToString("").split('|', limit = 2)
        val key = keyParts.first()
        var hash = (value(seed)) and 0x7fffffff
        for ((c, ch) in "$token|$key|${keyParts.getOrElse(1) { "" }}".withIndex()) {
            val p1 = (hash * value(mul)) and 0x7fffffff
            val p2 = (ch.code + (c % 13) * value(step)) and 0x7fffffff
            hash = ((p1 xor p2) + value(add)) and 0x7fffffff
        }
        return mapOf("v" to token, "k" to key, "b" to "1", "s" to hash.toString(16).padStart(8, '0'), "t" to "1")
    }

    private fun legacyPlayerFields(token: String, html: String): Map<String, String> {
        fun number(name: String): Long = Regex("""\b$name\s*=\s*(\d+)""").find(html)?.groupValues?.get(1)?.toLong()
            ?: error("Wiflix player parameter $name missing")
        val encoded = Regex("""\b_a\s*=\s*\[([\d,\s]+)]""").find(html)?.groupValues?.get(1)
            ?: error("Wiflix player key missing")
        val mask = number("_m").toInt()
        val keyParts = encoded.split(',').map { (it.trim().toInt() xor mask).toChar() }
            .joinToString("").split('|', limit = 2)
        val key = keyParts.first()
        var hash = number("_in")
        val multiplier = number("_mu")
        for (c in "$token|$key|${keyParts.getOrElse(1) { "" }}") hash = (hash * multiplier + c.code) and 0x7fffffff
        return mapOf("v" to token, "k" to key, "b" to "1", "s" to hash.toString(16).padStart(8, '0'), "t" to "1")
    }

    /**
     * Initializes the service with the current domain URL.
     * This function is necessary because the provider's domain frequently changes.
     * We fetch the latest URL from a dedicated website that tracks these changes.
     */
    override suspend fun onChangeUrl(forceRefresh: Boolean): String {
        changeUrlMutex.withLock {
            if (forceRefresh || UserPreferences.getProviderCache(this,UserPreferences.PROVIDER_AUTOUPDATE) != "false") {
                val addressService = Service.buildAddressFetcher()

                try {
                    val document = addressService.getHome()

                    // real domain is base64'd in an inline script now, hrefs are all href="#"
                    val newUrl = Regex(""""([A-Za-z0-9+/]{16,}=?=?)"""")
                        .findAll(document.html())
                        .mapNotNull { runCatching { String(java.util.Base64.getDecoder().decode(it.groupValues[1])) }.getOrNull() }
                        .firstOrNull { it.startsWith("http") && !it.contains("wiflix-adresses") }
                        ?: document.select("div.card-featured-wrap a.card-featured, div.alert-success a, div.alert-info a, a.btn-success, div.entry-content a")
                        .map { it.attr("href").trim() }
                        .firstOrNull { link ->
                            link.startsWith("http") &&
                            !link.contains("wiflix-adresses") &&
                            !link.contains("facebook") &&
                            !link.contains("twitter") &&
                            !link.contains("t.me") &&
                            !link.contains("instagram") &&
                            !link.contains("pinterest")
                        }

                    val resolvedUrl = newUrl?.replace("http://", "https://")

                    if (!resolvedUrl.isNullOrEmpty()) {
                        val formattedUrl = if (resolvedUrl.endsWith("/")) resolvedUrl else "$resolvedUrl/"
                        UserPreferences.setProviderCache(this, UserPreferences.PROVIDER_URL, formattedUrl)
                        UserPreferences.setProviderCache(
                            this,
                            UserPreferences.PROVIDER_LOGO,
                            formattedUrl + "templates/flemmixnew/images/favicon.png"
                        )
                    }
                } catch (e: Exception) {
                }
            }
            service = Service.build(baseUrl)
            serviceInitialized = true
        }

        return baseUrl
    }

    private suspend fun initializeService() {
        initializationMutex.withLock {
            if (serviceInitialized) return

            onChangeUrl()
        }
    }

    private interface Service {

        companion object {
            private val client = NetworkClient.newBuilder()
                .readTimeout(30, TimeUnit.SECONDS)
                .connectTimeout(30, TimeUnit.SECONDS)
                .dns(DnsResolver.doh)
                .addInterceptor { chain ->
                    val newRequest = chain.request().newBuilder()
                        .header("Cookie", "h_check=25")
                        .build()
                    chain.proceed(newRequest)
                }
                .build()

            fun buildAddressFetcher(): Service {
                val addressRetrofit = Retrofit.Builder()
                    .baseUrl(portalUrl)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .client(client)
                    .build()

                return addressRetrofit.create(Service::class.java)
            }

            fun build(baseUrl: String): Service {
                val retrofit = Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .addConverterFactory(GsonConverterFactory.create())
                    .client(client)
                    .build()

                return retrofit.create(Service::class.java)
            }
        }


        @GET(".")
        suspend fun getHome(): Document

        // the waf 403s a form post that claims Sec-Fetch-Site: none, a real search form is same-origin
        @Headers("Sec-Fetch-Site: same-origin")
        @POST("index.php?do=search")
        @FormUrlEncoded
        suspend fun search(
            @Field("story") story: String,
            @Field("do") doo: String = "search",
            @Field("subaction") subaction: String = "search",
            @Field("search_start") searchStart: Int = 0,
            @Field("full_search") fullSearch: Int = 1,
        ): Document

        @GET("film-en-streaming/page/{page}")
        suspend fun getMovies(@Path("page") page: Int): Document

        @GET("serie-en-streaming/page/{page}")
        suspend fun getTvShows(@Path("page") page: Int): Document

        @GET("film-en-streaming/{id}")
        suspend fun getMovie(@Path("id") id: String): Document

        @GET("serie-en-streaming/{id}")
        suspend fun getTvShow(@Path("id") id: String): Document

        @GET("film-en-streaming/{genre}/page/{page}")
        suspend fun getGenre(
            @Path("genre") genre: String,
            @Path("page") page: Int,
        ): Document

        @GET("xfsearch/acteurs/{id}/page/{page}")
        suspend fun getPeople(
            @Path("id") id: String,
            @Path("page") page: Int,
        ): Document
    }
}
