package dev.minusone.catcast.media

import dev.minusone.catcast.server.Resource

/** Makes things playable that the Chromecast can't decode by itself. */
interface Converter {
    /**
     * Looks at the media behind [input] (a path or URL). Returns null if it plays as it is within
     * [quality], otherwise how to convert it.
     */
    suspend fun inspect(input: String, quality: Quality): Conversion?
}

interface Conversion {
    /** null for live streams. */
    val durationSec: Double?

    /** The converted stream beginning at [seconds]. Its own clock starts at zero and it can't be seeked. */
    fun from(seconds: Double): Resource
}
