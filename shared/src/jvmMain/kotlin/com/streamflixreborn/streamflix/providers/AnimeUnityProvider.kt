package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.extractors.VixcloudExtractor
import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.utils.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/** AnimeUnity now serves Inertia page props and GET APIs, instead of Vue custom elements. */
object AnimeUnityProvider : Provider {
    override val name = "AnimeUnity"
    override val baseUrl = "https://animeunity.cv"
    override val logo get() = "$baseUrl/favicon.ico"
    override val language = "it"

    private suspend fun fetch(path: String, params: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val url = baseUrl.toHttpUrl().resolve(path)!!.newBuilder()
            .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        NetworkClient.default.newCall(Request.Builder().url(url).build()).execute().use {
            check(it.isSuccessful) { "AnimeUnity HTTP ${it.code}" }
            it.body?.string() ?: error("Empty AnimeUnity response")
        }
    }

    internal fun pageProps(html: String): JSONObject {
        val page = Jsoup.parse(html).selectFirst("[data-page]")?.attr("data-page")
            ?: error("AnimeUnity page data not found")
        return JSONObject(page).getJSONObject("props")
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.text(key: String) = optString(key).takeUnless { it.isBlank() || it == "null" }
    private fun animeId(anime: JSONObject) = "${anime.getInt("id")}-${anime.getString("slug")}"
    private fun genres(anime: JSONObject) = anime.optJSONArray("genres").objects().map {
        Genre(id = it.get("id").toString(), name = it.getString("name"))
    }
    private fun movie(a: JSONObject) = Movie(
        id = animeId(a), title = a.getString("title"), overview = a.text("plot"),
        released = a.text("year"), runtime = a.optInt("episode_runtime").takeIf { it > 0 },
        rating = a.text("score")?.toDoubleOrNull(), poster = a.optJSONObject("images")?.text("poster"),
        banner = a.optJSONObject("images")?.text("banner"), genres = genres(a),
    )
    private fun tv(a: JSONObject, detailed: Boolean = false) = TvShow(
        id = animeId(a), title = a.getString("title"), overview = a.text("plot"),
        released = a.text("year"), runtime = a.optInt("episode_runtime").takeIf { it > 0 },
        rating = a.text("score")?.toDoubleOrNull(), poster = a.optJSONObject("images")?.text("poster"),
        banner = a.optJSONObject("images")?.text("banner"), genres = genres(a),
        seasons = if (detailed) languageSeasons(a) else emptyList(),
    )
    internal fun languageSeasons(anime: JSONObject): List<Season> {
        val languages = anime.optJSONArray("variants").objects().map { it.optString("language") }.toSet()
        return listOf("ita", "jpn").filter { it in languages || (languages.isEmpty() && it == "jpn") }.map { language ->
            Season(id = "${animeId(anime)}/$language", number = if (language == "ita") 1 else 2,
                title = if (language == "ita") "DUB ITA" else "SUB ITA")
        }
    }
    private fun show(a: JSONObject): Show = if (a.optString("type") == "movie") movie(a) else tv(a)
    private fun shows(items: JSONArray?) = items.objects().filterNot { it.optBoolean("is_adult") }.map(::show)

    override suspend fun getHome(): List<Category> {
        val props = pageProps(fetch("/"))
        val recent = props.optJSONObject("latestEpisodes")?.optJSONArray("data").objects()
            .mapNotNull { it.optJSONObject("episode")?.optJSONObject("anime") }
            .distinctBy { it.optInt("id") }.filterNot { it.optBoolean("is_adult") }.map(::show)
        return listOf(
            Category(Category.FEATURED, shows(props.optJSONArray("carouselAnimes"))),
            Category("Ultimi episodi", recent),
            Category("Ultimi aggiunti", shows(props.optJSONArray("latestAnimes"))),
            Category("Più popolari", shows(props.optJSONObject("topAnimes")?.optJSONArray("week"))),
        ).filter { it.list.isNotEmpty() }
    }

    private suspend fun archive(page: Int, filters: Map<String, String> = emptyMap()): List<JSONObject> =
        JSONObject(fetch("/api/archive", filters + mapOf("page" to page.toString(), "adult" to "0")))
            .optJSONArray("data").objects().filterNot { it.optBoolean("is_adult") }

    override suspend fun search(query: String, page: Int): List<ListItem> {
        if (query.isBlank()) {
            if (page > 1) return emptyList()
            val props = pageProps(fetch("/archive"))
            return props.optJSONArray("animeGenres").objects().map {
                Genre(id = it.get("id").toString(), name = it.getString("name"))
            }
        }
        return archive(page, mapOf("query" to query)).map(::show)
    }
    override suspend fun getMovies(page: Int) = archive(page, mapOf("type" to "movie")).map(::movie)
    override suspend fun getTvShows(page: Int) = archive(page, mapOf("type" to "tv")).map { tv(it) }
    override suspend fun getMovie(id: String) = movie(pageProps(fetch("/anime/$id")).getJSONObject("anime"))
    override suspend fun getTvShow(id: String) = tv(pageProps(fetch("/anime/$id")).getJSONObject("anime"), true)

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val anime = seasonId.substringBefore('/')
        val selectedLanguage = seasonId.substringAfter('/', "").takeIf { it == "ita" || it == "jpn" }
            ?: languageSeasons(pageProps(fetch("/anime/$anime")).getJSONObject("anime"))
                .firstOrNull()?.id?.substringAfter('/') ?: return emptyList()
        return collectEpisodes(anime, selectedLanguage) { start ->
            JSONObject(fetch("/api/anime/${anime.substringBefore('-')}/episodes", mapOf("start" to start.toString())))
        }
    }

    internal suspend fun collectEpisodes(anime: String, language: String = "ita", load: suspend (Int) -> JSONObject): List<Episode> {
        val first = load(1)
        val size = first.optInt("tab_size", 120).coerceAtLeast(1)
        val offset = first.optInt("offset", 1)
        val total = first.optInt("total", first.optJSONArray("episodes")?.length() ?: 0)
        val starts = (0 until total.coerceAtLeast(0) step size).map { offset + it }
        val result = mutableListOf<Episode>()
        fun append(data: JSONObject) {
            val episodes = data.optJSONArray("episodes").objects()
            result += episodes.flatMap { ep ->
                // is_hidden controls site presentation, not playback availability. The site's
                // player accepts these videos too; filtering them drops whole aired episodes.
                ep.optJSONArray("videos").objects().filter { it.optString("language") == language }.map { video ->
                    Episode(id = "$anime/${video.getInt("id")}", number = ep.optInt("seq_number_start"),
                        title = "Episodio ${ep.get("number")}" + if (video.optString("language") == "ita") " (ITA)" else " (SUB ITA)")
                }
            }
        }
        append(first)
        for (start in starts) {
            if (start != first.optInt("start", 1)) append(load(start))
        }
        return result.distinctBy { it.id }.sortedBy { it.number }
    }

    override suspend fun getGenre(id: String, page: Int) = Genre(
        id = id, name = id, shows = archive(page, mapOf("genres[0]" to id)).map(::show),
    )
    override suspend fun getPeople(id: String, page: Int): People = error("People are not available on AnimeUnity")

    override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
        val path = when {
            '/' in id -> id
            videoType is Video.Type.Episode && id.toIntOrNull() != null -> "${videoType.tvShow.id}/$id"
            videoType is Video.Type.Episode -> getEpisodesBySeason(
                "${videoType.tvShow.id}/${if (videoType.season.number == 2) "jpn" else "ita"}"
            ).firstOrNull { it.number == videoType.number }?.id
                ?: error("AnimeUnity episode ${videoType.number} not found")
            else -> id
        }
        val props = pageProps(fetch("/anime/$path"))
        val embed = props.text("embedUrl") ?: return emptyList()
        return listOf(Video.Server(id = embed, name = "Vixcloud", src = embed))
    }
    override suspend fun getVideo(server: Video.Server): Video =
        VixcloudExtractor(customReferer = "$baseUrl/").extract(server.src)
}
