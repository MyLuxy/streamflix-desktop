package com.streamflixreborn.streamflix.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.TimeUnit

/** Cache only completed playback checks; concurrent home/search/genre requests share one probe. */
internal class VerifiedPlaybackCache(
    private val clock: () -> Long = System::nanoTime,
    private val positiveTtl: Long = TimeUnit.MINUTES.toNanos(5),
    private val negativeTtl: Long = TimeUnit.MINUTES.toNanos(1),
) {
    private data class Entry(val available: Boolean, val expiresAt: Long)
    private val mutex = Mutex()
    private val probes = Semaphore(10)
    private val results = LinkedHashMap<String, Entry>(128, .75f, true)
    private val running = mutableMapOf<String, CompletableDeferred<Boolean>>()

    suspend fun check(key: String, probe: suspend () -> Boolean): Boolean {
        var owner = false
        val pending = mutex.withLock {
            results[key]?.takeIf { it.expiresAt - clock() > 0 }?.let { return it.available }
            running[key] ?: CompletableDeferred<Boolean>().also { running[key] = it; owner = true }
        }
        if (!owner) return pending.await()
        try {
            val value = try { probes.withPermit { probe() } }
                catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            mutex.withLock {
                results[key] = Entry(value, clock() + if (value) positiveTtl else negativeTtl)
                while (results.size > 2000) results.remove(results.keys.first())
                pending.complete(value)
            }
            return value
        } catch (e: Throwable) {
            pending.completeExceptionally(e)
            throw e
        } finally {
            withContext(NonCancellable) { mutex.withLock { running.remove(key) } }
        }
    }

    suspend fun unavailable(key: String) = mutex.withLock {
        results[key] = Entry(false, clock() + negativeTtl)
    }

    suspend fun knownAvailable(key: String): Boolean = mutex.withLock {
        results[key]?.let { it.available && it.expiresAt - clock() > 0 } == true
    }
}
