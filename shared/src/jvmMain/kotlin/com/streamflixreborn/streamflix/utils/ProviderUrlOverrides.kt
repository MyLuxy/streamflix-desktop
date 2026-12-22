package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.providers.Provider
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// manual domain per provider: every request aimed at the provider's original host goes to the chosen one instead
object ProviderUrlOverrides {
    private const val KEY = "provider_url_overrides"

    private class Entry(val from: String, val to: String)

    @Volatile private var entries: Map<String, Entry> = load()
    @Volatile private var byHost: Map<String, String> = index(entries)

    private fun load(): Map<String, Entry> = runCatching {
        val root = JSONObject(UserPreferences.getRaw(KEY) ?: "{}")
        root.keys().asSequence().associateWith { name ->
            root.getJSONObject(name).let { Entry(it.getString("from"), it.getString("to")) }
        }
    }.getOrDefault(emptyMap())

    private fun index(map: Map<String, Entry>) = map.values.associate { it.from to it.to }

    private fun save(map: Map<String, Entry>) {
        val root = JSONObject()
        map.forEach { (name, e) -> root.put(name, JSONObject().put("from", e.from).put("to", e.to)) }
        UserPreferences.setRaw(KEY, if (map.isEmpty()) null else root.toString())
        entries = map
        byHost = index(map)
    }

    fun hostOf(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val withScheme = if (text.contains("://")) text else "https://$text"
        return withScheme.toHttpUrlOrNull()?.host
    }

    fun hostFor(provider: String): String? = entries[provider]?.to

    // providers that discover their own address (portal, cache) never hit the default host, so match the one in use right now too
    fun targetFor(host: String): String? {
        byHost[host]?.let { return it }
        if (entries.isEmpty()) return null
        return entries.entries.firstNotNullOfOrNull { (name, e) ->
            val live = Provider.providers.keys.firstOrNull { it.name == name }?.baseUrl?.let(::hostOf)
            if (live == host) e.to else null
        }
    }

    // returns the host that was stored, null when the input isnt a usable address
    fun set(provider: String, defaultHost: String, input: String): String? {
        val host = hostOf(input) ?: return null
        if (host == defaultHost) {
            clear(provider)
            return host
        }
        save(entries + (provider to Entry(defaultHost, host)))
        return host
    }

    fun clear(provider: String) {
        if (provider in entries) save(entries - provider)
    }

    private const val REMOTE_LIST_URL = "https://raw.githubusercontent.com/MyLuxy/streamflix-desktop/main/domains.json"

    @Volatile private var remoteCache: Pair<Long, JSONObject?>? = null

    // the list kept in the repo, hosts for one key (null/empty when it cant be fetched)
    fun remoteHosts(key: String): List<String> {
        val cached = remoteCache
        val list = if (cached != null && System.currentTimeMillis() - cached.first < 10 * 60_000L) cached.second else {
            val fetched = runCatching {
                val request = okhttp3.Request.Builder().url(REMOTE_LIST_URL).header("Cache-Control", "no-cache").get().build()
                NetworkClient.default.newBuilder().callTimeout(4, TimeUnit.SECONDS).build().newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()) else null
                }
            }.getOrNull()
            remoteCache = System.currentTimeMillis() to fetched
            fetched
        }
        val array = list?.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { hostOf(array.getString(it)) }
    }

    // any answer under 500 counts, cloudflare challenges and 403s still mean the site is there
    fun isReachable(host: String): Boolean = runCatching {
        val request = okhttp3.Request.Builder().url("https://$host/").get().build()
        NetworkClient.default.newBuilder().callTimeout(8, TimeUnit.SECONDS).build().newCall(request).execute().use { it.code < 500 }
    }.getOrDefault(false)
}
