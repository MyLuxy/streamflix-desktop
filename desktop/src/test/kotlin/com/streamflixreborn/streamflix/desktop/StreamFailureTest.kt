package com.streamflixreborn.streamflix.desktop

import com.streamflixreborn.streamflix.extractors.ContentNotFoundException
import java.io.IOException
import kotlin.test.*

class StreamFailureTest {
    @Test fun oneMissingMirrorDoesNotHideNetworkFailures() {
        val network = IOException("connection timed out")
        assertSame(network, streamFailure(listOf(ContentNotFoundException("missing"), network), 2, "AnyMovie"))
    }
    @Test fun unansweredMirrorsDoNotConfirmAbsence() {
        assertFalse(streamFailure(listOf(ContentNotFoundException("missing")), 2, "AnyMovie") is ContentNotFoundException)
    }
    @Test fun allMirrorsMissingConfirmsAbsence() {
        assertTrue(streamFailure(listOf(ContentNotFoundException("missing"), ContentNotFoundException("missing")), 2, "AnyMovie") is ContentNotFoundException)
    }
    @Test fun zeroServersIsNotAContentNotFoundResponse() {
        assertFalse(streamFailure(emptyList(), 0, "AnyMovie") is ContentNotFoundException)
    }
}
