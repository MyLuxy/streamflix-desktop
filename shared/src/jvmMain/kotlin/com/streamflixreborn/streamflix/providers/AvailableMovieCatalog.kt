package com.streamflixreborn.streamflix.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** A transient network failure keeps the last successful inventory instead of hiding every movie. */
internal class AvailableMovieCatalog(
    private val ttlNanos: Long = TimeUnit.MINUTES.toNanos(15),
    private val clock: () -> Long = System::nanoTime,
    private val load: suspend () -> Set<String>,
) {
    private val mutex = Mutex()
    private var snapshot: Set<String>? = null
    private var fetchedAt = 0L
    private var retryAt: Long? = null
    private var lastFailure: Exception? = null

    suspend fun ids(): Set<String> = mutex.withLock {
        val now = clock()
        val cached = snapshot
        if (cached != null && now - fetchedAt < ttlNanos) return@withLock cached
        if (retryAt?.let { now - it < 0 } == true) return@withLock cached ?: throw lastFailure!!
        try {
            load().also { snapshot = it; fetchedAt = now; retryAt = null; lastFailure = null }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            retryAt = now + TimeUnit.MINUTES.toNanos(1)
            lastFailure = e
            cached ?: throw e
        }
    }
}
