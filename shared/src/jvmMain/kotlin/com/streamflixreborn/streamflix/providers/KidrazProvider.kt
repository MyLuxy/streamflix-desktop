package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.utils.NetworkClient
import com.streamflixreborn.streamflix.models.ListItem

import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Episode
import com.streamflixreborn.streamflix.models.Genre
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.People
import com.streamflixreborn.streamflix.models.TvShow
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.DnsResolver
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import com.streamflixreborn.streamflix.utils.UserPreferences
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url

object KidrazProvider : Provider, ProviderPortalUrl, ProviderConfigUrl {

    override val name = "Kidraz"

    override val defaultPortalUrl: String = "http://chezlesducs.free.fr/films.php"
    override val portalUrl: String = defaultPortalUrl
        get() {
            val cachePortalURL = UserPreferences.getProviderCache(this, UserPreferences.PROVIDER_PORTAL_URL)
            return cachePortalURL.ifEmpty{ field }
        }

    override val defaultBaseUrl: String = "https://zagziv.com/65b2ee4/home/zagziv"
    override val baseUrl: String = defaultBaseUrl
        get() {
            val cacheURL = UserPreferences.getProviderCache(this, UserPreferences.PROVIDER_URL)
            return cacheURL.ifEmpty{ field }
        }

    override val logo: String
        get() {
            var cacheLogo = UserPreferences.getProviderCache(this,UserPreferences.PROVIDER_LOGO)
            return cacheLogo.ifEmpty { baseUrl.toHttpUrl().resolve("/favicon.png").toString() }
        }

    const val user_agent = "Mozilla/5.0 (X11; Ubuntu; Linux x86_64; rv:147.0) Gecko/20100101 Firefox/147.0"

    private var homePath = ""
    private var moviePath = ""

    override val language = "fr"
    override val changeUrlMutex = Mutex()

    private lateinit var service: Service
    private var serviceInitialized = false
    private val initializationMutex = Mutex()
    
    data class FilmResponse(
        val films: List<KidrazFilm>,
        val total: Int? = null,
        val hasMore: Boolean? = null
    )

    data class KidrazFilm(
        val id: String,
        val title: String,
        val poster: String?,
        val link: String?,
        val cat: String? = null,
        val hd: Boolean? = null
    )

    override suspend fun getHome(): List<Category> {
        initializeService()
        return parseHome(service.loadPage(homePath))
    }

    internal fun parseHome(doc: Document): List<Category> = doc.select("section.rg").mapNotNull { section ->
        val title = section.selectFirst("h3.rg__titre")?.text()?.replace(Regex("""(?i)tout voir|voir tout"""), "")?.trim()
        if (title.isNullOrEmpty()) return@mapNotNull null
        val movies = section.select("div.c, div.tp").mapNotNull { card ->
            val link = card.selectFirst("a.c__titre") ?: return@mapNotNull null
            Movie(
                id = link.attr("href"),
                title = link.text().trim(),
                released = card.selectFirst(".note span")?.text()?.trim(),
                poster = card.selectFirst("img")?.attr("src")?.replace("/original/", "/w300/"),
            )
        }.distinctBy { it.id }
        if (movies.isEmpty()) null else Category(title, movies)
    }.distinctBy { it.name.lowercase() }

    override suspend fun search(query: String, page: Int): List<ListItem> = coroutineScope {
        initializeService()

        if (query.isEmpty()) {
            val doc = service.loadPage(homePath)
            val genres = doc.select("nav.mp__liens a[href*=/c/]").map { a ->
                val name = a.text().trim()
                val catid = a.attr("href").substringAfter("/c/").split("/").getOrNull(1).orEmpty()
                Genre(
                    name = name,
                    id = "$name|$catid"
                )
            }.distinctBy { it.id }
            return@coroutineScope genres
        }

        val apiBase = homePath.substringBefore("/home/")
        val folder = apiBase.removePrefix("/").substringBefore("/")
        val pr = homePath.substringAfterLast("/")

        val response = service.search(
            "$apiBase/api_search.php",
            query = query,
            offset = (page - 1) * 20,
            limit = 20,
            folder = folder,
            pr = pr
        )

        response.films.map { film ->
            val titleMatch = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$").find(film.title.trim())
            val displayTitle = titleMatch?.groupValues?.getOrNull(1)?.trim() ?: film.title
            val year = titleMatch?.groupValues?.getOrNull(2)

            Movie(
                id = film.link ?: "",
                title = displayTitle,
                released = year,
                poster = film.poster?.replace("/original/", "/w300/"),
                quality = if (film.hd == true) "HD" else null
            )
        }
    }

    override suspend fun getMovies(page: Int): List<Movie> = coroutineScope {
        initializeService()

        val apiBase = homePath.substringBefore("/home/")
        val folder = apiBase.removePrefix("/").substringBefore("/")
        val pr = homePath.substringAfterLast("/")

        val response = service.apiFilms(
            "$apiBase/api_films.php",
            offset = (page - 1) * 20,
            limit = 20,
            folder = folder,
            pr = pr
        )

        response.films.map { film ->
            val titleMatch = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$").find(film.title.trim())
            val displayTitle = titleMatch?.groupValues?.getOrNull(1)?.trim() ?: film.title
            val year = titleMatch?.groupValues?.getOrNull(2)

            Movie(
                id = film.link ?: "",
                title = displayTitle,
                released = year,
                poster = film.poster?.replace("/original/", "/w300/"),
                quality = if (film.hd == true) "HD" else null
            )
        }
    }

    override suspend fun getTvShows(page: Int): List<TvShow> = emptyList()

    override suspend fun getMovie(id: String): Movie {
        initializeService()
        return parseMovie(id, service.loadPage(id))
    }

    internal fun parseMovie(id: String, doc: Document): Movie {
        val facts = doc.select("p.faits > span:not(.de)").map { it.text().trim() }
        val runtime = facts.firstNotNullOfOrNull { Regex("""(\d+)\s*h\s*(\d+)""").find(it) }
            ?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
        val mainGenre = doc.selectFirst("p.genres a.genre")
        val genres = (listOfNotNull(mainGenre?.text()) + doc.select("p.genres .genres__autres").text().split(",").map { it.trim() })
            .filter { it.isNotEmpty() }
            .mapIndexed { i, name ->
                val catid = if (i == 0) mainGenre?.attr("href")?.substringAfter("/c/")?.split("/")?.getOrNull(1) else null
                Genre(id = if (catid != null) "$name|$catid" else name, name = name)
            }

        return Movie(
            id = id,
            title = doc.selectFirst("h1.titre-lettres")?.text()?.trim() ?: doc.title(),
            released = facts.firstOrNull { Regex("""\d{4}""").matches(it) },
            runtime = runtime,
            overview = doc.selectFirst(".resume__texte")?.text()?.trim(),
            genres = genres,
            cast = doc.select("p.noms a").map { People(id = it.attr("href"), name = it.text().trim()) },
            poster = doc.selectFirst("a.grande-affiche img")?.attr("src"),
        )
    }

    override suspend fun getTvShow(id: String): TvShow {
        return TvShow()
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        return emptyList()
    }

    override suspend fun getGenre(id: String, page: Int): Genre = coroutineScope {
        initializeService()
        val (name, catid) = id.split("|", limit = 2)

        val apiBase = homePath.substringBefore("/home/")
        val folder = apiBase.removePrefix("/").substringBefore("/")
        val pr = homePath.substringAfterLast("/")

        val response = service.apiCategory(
            "$apiBase/api_category.php",
            catid = catid,
            offset = (page - 1) * 20,
            limit = 20,
            folder = folder,
            pr = pr
        )

        val movies = response.films.map { film ->
            val titleMatch = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$").find(film.title.trim())
            val displayTitle = titleMatch?.groupValues?.getOrNull(1)?.trim() ?: film.title
            val year = titleMatch?.groupValues?.getOrNull(2)

            Movie(
                id = film.link ?: "",
                title = displayTitle,
                released = year,
                poster = film.poster?.replace("/original/", "/w300/"),
                quality = if (film.hd == true) "HD" else null
            )
        }

        Genre(
            id = name,
            name = name,
            shows = movies
        )
    }

    override suspend fun getPeople(id: String, page: Int): People {
        return People(id="", name="")
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        initializeService()
        val document = service.loadPage(id)

        val url = document.selectFirst("iframe")?.attr("src")
        if (url == null) throw Exception("Video unavailable")
        val urlobj = url.toHttpUrl()

        return listOf(Video.Server(
            id = urlobj.host,
            name = urlobj.host.replace(".com", ""),
            src = url))
    }

    override suspend fun getVideo(server: Video.Server): Video {
        val video = Extractor.extract(server.src)

        return video
    }

    /**
     * Initializes the service with the current domain URL.
     * This function is necessary because the provider's domain frequently changes.
     * We fetch the latest URL from a dedicated website that tracks these changes.
     */
    override suspend fun onChangeUrl(forceRefresh: Boolean): String {
        changeUrlMutex.withLock {
            if (forceRefresh || UserPreferences.getProviderCache(this,UserPreferences.PROVIDER_AUTOUPDATE) != "false") {
                val url = portalUrl.toHttpUrl()
                val addressService = Service.buildAddressFetcher(url)
                try {
                    var document = addressService.loadPage(url.encodedPath.removePrefix("/"))
                    val link = document.selectFirst("a:contains(kidraz)")
                    var newUrl = link?.attr("href")?.takeIf { it.isNotBlank() }
                        ?: baseUrl.toHttpUrl().resolve("/")!!.toString()

                    if (!newUrl.isNullOrEmpty()) {

                        newUrl = if (newUrl.endsWith("/")) newUrl else "$newUrl/"

                        document = addressService.loadPage(newUrl)
                        // portal still lists the old domain, it just shows a "kidraz devient X" page now
                        val visited = mutableSetOf(newUrl)
                        for (attempt in 0 until 4) {
                            val movedTo = document.selectFirst("a.nom[href^=http]")?.attr("href")
                                ?.takeIf { it.isNotBlank() && it !in visited } ?: break
                            newUrl = if (movedTo.endsWith("/")) movedTo else "$movedTo/"
                            visited.add(newUrl)
                            document = addressService.loadPage(newUrl)
                        }
                        val newPath = document.selectFirst("a#kidrazc, a[aria-label^=Entrer]")?.attr("href") ?: ""
                        val entryUrl = newUrl.toHttpUrl().resolve(newPath)?.toString()
                            ?: throw IllegalStateException("Invalid Kidraz entry URL")
                        val raw = addressService.loadPageRaw(entryUrl)
                        val homeUrl = raw.raw().request.url
                        if (raw.isSuccessful && homeUrl.encodedPath.contains("/home/")) {
                            homePath = homeUrl.encodedPath //.removePrefix("/")

                            UserPreferences.setProviderCache(this,
                                UserPreferences.PROVIDER_URL, homeUrl.toString())
                            UserPreferences.setProviderCache(
                            this,
                            UserPreferences.PROVIDER_LOGO,
                            newUrl + "favicon.png")

                        }
                    }
                } catch (e: Exception) {
                    // In case of failure, we'll use the default URL
                    // No need to throw as we already have a fallback URL
                }
            }
            val url = baseUrl.toHttpUrl()
            service = Service.build(url)
            homePath = url.encodedPath.removePrefix("/")
            moviePath = ""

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
                .addInterceptor { chain ->
                    val newRequest = chain.request().newBuilder()
                        .addHeader("User-agent", user_agent)
                        .addHeader("Cookie", "g=true")
                        .build()
                    chain.proceed(newRequest)
                }
                .dns(DnsResolver.doh)
                .build()

            fun buildAddressFetcher(url: HttpUrl): Service {
                val burl = url.newBuilder()
                    .encodedPath("/")
                    .query(null)
                    .build()
                    .toString()

                val addressRetrofit = Retrofit.Builder()
                    .baseUrl(burl)
                    .addConverterFactory(ScalarsConverterFactory.create())
                    .addConverterFactory(JsoupConverterFactory.create())
                    .client(client)
                    .build()

                return addressRetrofit.create(Service::class.java)
            }

            fun build(url: HttpUrl): Service {
                val burl = url.newBuilder()
                    .encodedPath("/")
                    .query(null)
                    .build()
                    .toString()

                val retrofit = Retrofit.Builder()
                    .baseUrl(burl)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .addConverterFactory(GsonConverterFactory.create())
                    .client(client)
                    .build()

                return retrofit.create(Service::class.java)
            }
        }


        @GET
        suspend fun search(
            @Url url: String,
            @Query("searchword") query: String,
            @Query("offset") offset: Int,
            @Query("limit") limit: Int,
            @Query("folder") folder: String,
            @Query("pr") pr: String
        ): FilmResponse

        @GET
        suspend fun apiFilms(
            @Url url: String,
            @Query("offset") offset: Int,
            @Query("limit") limit: Int,
            @Query("folder") folder: String,
            @Query("pr") pr: String
        ): FilmResponse

        @GET
        suspend fun apiCategory(
            @Url url: String,
            @Query("catid") catid: String,
            @Query("offset") offset: Int,
            @Query("limit") limit: Int,
            @Query("folder") folder: String,
            @Query("pr") pr: String
        ): FilmResponse

        @GET
        suspend fun loadPage(
            @Url url: String
        ): Document

        @GET
        suspend fun loadPageRaw(
            @Url url: String
        ): Response<ResponseBody>
    }
}
