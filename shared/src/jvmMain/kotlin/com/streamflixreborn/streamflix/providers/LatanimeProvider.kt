package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.utils.NetworkClient
import com.streamflixreborn.streamflix.extractors.Extractor
import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.utils.DnsResolver
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Url
import java.io.File
import java.time.Year
import java.util.Base64
import java.util.concurrent.TimeUnit

object LatanimeProvider : Provider {
    override val name = "Latanime"
    override val baseUrl = "https://latanime.org"
    override val language = "es"
    override val logo = "$baseUrl/public/img/logito.png"

    private val client = NetworkClient.newBuilder()
        .cache(Cache(File(System.getProperty("user.home"), ".streamflix/cache/latanime"), 10 * 1024 * 1024))
        .dns(DnsResolver.doh).connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36").build())
        }.build()
    private val service = Retrofit.Builder().baseUrl("$baseUrl/").client(client)
        .addConverterFactory(JsoupConverterFactory.create()).build().create(Service::class.java)
    private interface Service { @GET suspend fun page(@Url url: String): Document }

    private fun url(path: String, params: Map<String, String> = emptyMap()) = baseUrl.toHttpUrl().resolve(path)!!.newBuilder()
        .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build().toString()

    override suspend fun getHome(): List<Category> = coroutineScope {
        val home = async { service.page(baseUrl) }
        val year = Year.now().value
        val annual = (year downTo year - 3).map { current -> async {
            try {
                val shows = LatanimeParser.shows(service.page(url("/animes", mapOf("fecha" to "$current")))).take(16)
                shows.takeIf { it.isNotEmpty() }?.let { Category("Animes del $current", it) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        } }
        LatanimeParser.home(home.await()) + annual.awaitAll().filterNotNull()
    }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isBlank()) return if (page > 1) emptyList() else LatanimeParser.genres(service.page(baseUrl))
        return LatanimeParser.shows(service.page(url("/buscar", mapOf("q" to query, "p" to "$page"))))
    }
    override suspend fun getMovies(page: Int): List<Movie> =
        LatanimeParser.shows(service.page(url("/animes", mapOf("categoria" to "Película", "p" to "$page"))))
            .map { Movie(id = it.id, title = it.title, poster = it.poster, released = it.released) }
    override suspend fun getTvShows(page: Int): List<TvShow> =
        LatanimeParser.shows(service.page(url("/animes", mapOf("p" to "$page"))))
    override suspend fun getTvShow(id: String): TvShow = LatanimeParser.details(service.page(url(id)), id)
    override suspend fun getMovie(id: String): Movie {
        val show = LatanimeParser.details(service.page(url(id)), id)
        return Movie(id = id, title = show.title, overview = show.overview, poster = show.poster,
            banner = show.banner, genres = show.genres, recommendations = show.recommendations)
    }
    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> =
        LatanimeParser.episodes(service.page(url(seasonId)))
    override suspend fun getGenre(id: String, page: Int) = Genre(id = id, name = id.replaceFirstChar { it.uppercase() },
        shows = LatanimeParser.shows(service.page(url("/genero/$id", mapOf("p" to "$page")))))
    override suspend fun getPeople(id: String, page: Int): People = error("No soportado")
    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> =
        service.page(url(id)).select("a.play-video[data-player]").mapNotNull { a ->
            val embed = runCatching { String(Base64.getDecoder().decode(a.attr("data-player"))) }.getOrNull()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null
            Video.Server(id = embed, name = a.ownText().trim(), src = embed)
        }.distinctBy { it.src }
    override suspend fun getVideo(server: Video.Server): Video = Extractor.extract(server.src, server)
}
