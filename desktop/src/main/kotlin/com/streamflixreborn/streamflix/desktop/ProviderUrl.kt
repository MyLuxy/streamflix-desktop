package com.streamflixreborn.streamflix.desktop

import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.ProviderConfigUrl
import com.streamflixreborn.streamflix.providers.StreamingCommunityProvider
import com.streamflixreborn.streamflix.utils.ProviderUrlOverrides
import com.sun.net.httpserver.HttpExchange
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class ProviderUrlInfo(
    val provider: String,
    val defaultHost: String,
    // only StreamingCommunity reads the list kept in the repo
    val remoteHost: String? = null,
    val customHost: String? = null,
    val effectiveHost: String,
    val editable: Boolean = true,
)

@Serializable
data class ProviderUrlRequest(val provider: String, val url: String? = null, val reset: Boolean = false, val force: Boolean = false)

@Serializable
data class ProviderUrlResult(
    val success: Boolean,
    val info: ProviderUrlInfo? = null,
    val reachable: Boolean? = null,
    val error: String? = null,
)

// shared raw host of several playlist providers, moving it would redirect all of them at once
private val SHARED_HOSTS = setOf("raw.githubusercontent.com")

// only StreamingCommunity reads the list kept in the repo
private fun remoteHostFor(provider: Provider): String? =
    if (provider.name.startsWith("StreamingCommunity")) ProviderUrlOverrides.remoteHosts("streamingcommunity").firstOrNull() else null

private fun defaultHostOf(provider: Provider): String =
    ProviderUrlOverrides.hostOf((provider as? ProviderConfigUrl)?.defaultBaseUrl ?: provider.baseUrl).orEmpty()

// a provider that fell back to tmdb stays there for the session, a new address deserves a fresh try
private fun retryRealSite() {
    Provider.providers.keys.filterIsInstance<StreamingCommunityProvider>().forEach { it.retryRealSite() }
}

fun providerCustomHost(provider: Provider): String? = ProviderUrlOverrides.hostFor(provider.name)

private fun infoFor(provider: Provider): ProviderUrlInfo {
    val default = defaultHostOf(provider)
    val custom = ProviderUrlOverrides.hostFor(provider.name)
    val remote = remoteHostFor(provider)
    return ProviderUrlInfo(provider.name, default, remote, custom, custom ?: remote ?: default, editable = default.isNotEmpty() && default !in SHARED_HOSTS)
}

fun handleProviderUrl(exchange: HttpExchange) {
    when (exchange.requestMethod) {
        "GET" -> {
            val provider = providerByName(queryParams(exchange)["provider"])
                ?: return sendJson(exchange, 404, """{"error":"unknown provider"}""")
            sendJson(exchange, 200, json.encodeToString(infoFor(provider)))
        }
        "POST" -> {
            val body = exchange.requestBody.use { it.readBytes().decodeToString() }
            val request = runCatching { json.decodeFromString<ProviderUrlRequest>(body) }.getOrNull()
                ?: return sendJson(exchange, 400, """{"error":"invalid body"}""")
            val provider = providerByName(request.provider)
                ?: return sendJson(exchange, 404, json.encodeToString(ProviderUrlResult(false, error = "unknown provider")))
            val before = infoFor(provider)
            if (!before.editable) {
                return sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(false, before, error = "not editable")))
            }

            if (request.reset) {
                ProviderUrlOverrides.clear(provider.name)
                if (provider is StreamingCommunityProvider) runBlocking { provider.useRemoteDomain() }
                retryRealSite()
                DebugLog.info("settings", "${provider.name} address reset")
                return sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(true, infoFor(provider))))
            }

            val candidate = ProviderUrlOverrides.hostOf(request.url.orEmpty())
                ?: return sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(false, before, error = "invalid address")))
            val reachable = ProviderUrlOverrides.isReachable(candidate)
            if (!reachable && !request.force) {
                return sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(false, before, reachable = false, error = "unreachable")))
            }
            val host = ProviderUrlOverrides.set(provider.name, before.defaultHost, request.url.orEmpty())
                ?: return sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(false, before, error = "invalid address")))
            retryRealSite()
            DebugLog.info("settings", "${provider.name} now points to $host (reachable: $reachable)")
            sendJson(exchange, 200, json.encodeToString(ProviderUrlResult(true, infoFor(provider), reachable)))
        }
        else -> sendJson(exchange, 405, """{"error":"GET or POST required"}""")
    }
}
