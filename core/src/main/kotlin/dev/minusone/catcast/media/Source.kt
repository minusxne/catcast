package dev.minusone.catcast.media

import dev.minusone.catcast.server.Resource

enum class MediaKind { VIDEO, AUDIO, IMAGE }

/** Something a source can play. [uri] only has to mean something to the source it came from. */
data class MediaEntry(
    val sourceId: String,
    val uri: String,
    val title: String,
    val subtitle: String = "",
    val thumbnail: String? = null,
    val durationSec: Long? = null,
    val kind: MediaKind = MediaKind.VIDEO,
)

/** One page of results; [next] is an opaque token for the following page, null on the last one. */
data class ResultPage(val entries: List<MediaEntry>, val next: Any? = null)

enum class Quality(val label: String, val maxHeight: Int) {
    P1080("1080p", 1080), P720("720p", 720), P480("480p", 480), P360("360p", 360), AUDIO("Audio only", 0)
}

/** How to get the bytes of an entry. */
sealed interface Playable {
    /** One file with everything in it. [safe] when the source already made sure a Chromecast can play it. */
    data class Single(val resource: Resource, val safe: Boolean = false) : Playable

    /** Video and audio as separate files, as YouTube serves them. */
    data class Split(val video: Track, val audio: Track, val durationSec: Double) : Playable

    /** An HLS playlist open to anyone: the Chromecast fetches it itself, nothing is relayed. */
    data class Hls(val url: String, val fragmentedMp4: Boolean) : Playable

    data class Track(
        val resource: Resource,
        val codecs: String,
        val bandwidth: Int,
        val init: LongRange,
        val index: LongRange,
        val width: Int = 0,
        val height: Int = 0,
    )
}

/**
 * A place media comes from. Adding one (Stremio, Navidrome, ...) means implementing this in its own
 * module and passing it to CastController; nothing in the core knows about particular sources.
 */
interface Source {
    val id: String
    val name: String

    /** Turns [entry] into bytes. Called right before playing, so short-lived stream URLs are fine. */
    suspend fun resolve(entry: MediaEntry, quality: Quality): Playable

    /** The entry behind a pasted link, or null if the link isn't for this source. */
    suspend fun open(link: String): MediaEntry? = null

    /** Subtitles to offer for [entry]. */
    suspend fun subtitles(entry: MediaEntry): List<Subtitle> = emptyList()
}

interface SearchableSource : Source {
    /** What can be searched, e.g. "YouTube" or "SoundCloud". The first one is the default. */
    val categories: List<String>
    suspend fun search(query: String, category: String, next: Any? = null): ResultPage
}
