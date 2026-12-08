package com.streamflixreborn.streamflix.desktop

import com.streamflixreborn.streamflix.extractors.ContentNotFoundException

internal fun streamFailure(errors: List<Throwable>, serverCount: Int, providerName: String): Throwable {
    if (serverCount > 0 && errors.size == serverCount && errors.all { it is ContentNotFoundException }) {
        return ContentNotFoundException("Not available on $providerName")
    }
    return errors.firstOrNull { it !is ContentNotFoundException }
        ?: Exception("No working stream found on $providerName; availability could not be confirmed")
}
