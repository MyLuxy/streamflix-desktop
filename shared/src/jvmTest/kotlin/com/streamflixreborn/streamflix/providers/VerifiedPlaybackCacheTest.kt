package com.streamflixreborn.streamflix.providers

import kotlinx.coroutines.*
import kotlin.test.*

class VerifiedPlaybackCacheTest {
    @Test fun concurrentRequestsShareOneProbe() = runBlocking {
        val cache = VerifiedPlaybackCache()
        var probes = 0
        val results = (1..10).map { async { cache.check("movie/19995") { probes++; delay(10); true } } }.awaitAll()
        assertEquals(1, probes)
        assertTrue(results.all { it })
    }
    @Test fun failedChecksExpireAndCanRecover() = runBlocking {
        var now = 0L
        val cache = VerifiedPlaybackCache(clock = { now }, positiveTtl = 100, negativeTtl = 10)
        assertFalse(cache.knownAvailable("tv/1399/1/1"))
        assertFalse(cache.check("tv/1399/1/1") { false })
        now = 5
        assertFalse(cache.check("tv/1399/1/1") { fail("Still cached") })
        now = 11
        assertTrue(cache.check("tv/1399/1/1") { true })
        assertTrue(cache.knownAvailable("tv/1399/1/1"))
        cache.unavailable("tv/1399/1/1")
        assertFalse(cache.knownAvailable("tv/1399/1/1"))
        assertFalse(cache.check("tv/1399/1/1") { fail("Invalidated result must stay unavailable briefly") })
    }
    @Test fun cancellationDoesNotPoisonLaterRequests() = runBlocking {
        val cache = VerifiedPlaybackCache()
        val started = CompletableDeferred<Unit>()
        val owner = launch { cache.check("movie/19995") { started.complete(Unit); awaitCancellation() } }
        started.await()
        owner.cancelAndJoin()
        assertTrue(cache.check("movie/19995") { true })
    }
}
