package com.streamflixreborn.streamflix.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Some XFS hosts first return an auto-submitting playback form, not the player script. */
object PlaybackPage {
    suspend fun load(url: String, referer: String? = null, client: OkHttpClient = NetworkClient.default): Document = withContext(Dispatchers.IO) {
        var request = Request.Builder().url(url).apply { referer?.let { header("Referer", it) } }.build()
        repeat(3) {
            val doc = client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Player HTTP ${response.code}" }
                Jsoup.parse(response.body?.string().orEmpty(), response.request.url.toString())
            }
            val form = doc.selectFirst("form#playback[method=post]") ?: return@withContext doc
            val action = request.url.resolve(form.attr("action")) ?: error("Invalid playback action")
            check(action.host == request.url.host && action.scheme == request.url.scheme) { "Unexpected playback form destination" }
            val body = FormBody.Builder().apply {
                form.select("input[name]").forEach { add(it.attr("name"), it.attr("value")) }
            }.build()
            val origin = action.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
            request = Request.Builder().url(action).post(body).header("Referer", doc.location())
                .header("Origin", origin)
                .header("Sec-Fetch-Site", "same-origin").build()
        }
        error("Playback form did not return a player")
    }
}
