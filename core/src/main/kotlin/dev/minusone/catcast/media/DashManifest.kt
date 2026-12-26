package dev.minusone.catcast.media

import java.util.Locale

/** Joins separate video and audio files into one stream the Chromecast's player understands. */
internal object DashManifest {
    const val MIME = "application/dash+xml"

    fun build(media: Playable.Split, urlOf: (Playable.Track) -> String): String = buildString {
        val duration = String.format(Locale.ROOT, "PT%.3fS", media.durationSec)
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" """)
        append("""type="static" minBufferTime="PT2S" mediaPresentationDuration="$duration"><Period>""")
        set("video", media.videos, urlOf)
        set("audio", listOf(media.audio), urlOf)
        append("</Period></MPD>")
    }

    private fun StringBuilder.set(type: String, tracks: List<Playable.Track>, urlOf: (Playable.Track) -> String) {
        append("""<AdaptationSet contentType="$type" mimeType="${tracks.first().resource.mime}" """)
        append("""subsegmentAlignment="true" subsegmentStartsWithSAP="1">""")
        tracks.forEachIndexed { i, t ->
            append("""<Representation id="$type$i" codecs="${t.codecs}" bandwidth="${t.bandwidth}"""")
            if (t.height > 0) append(""" width="${t.width}" height="${t.height}"""")
            append("><BaseURL>${urlOf(t)}</BaseURL>")
            append("""<SegmentBase indexRange="${t.index.first}-${t.index.last}">""")
            append("""<Initialization range="${t.init.first}-${t.init.last}"/></SegmentBase></Representation>""")
        }
        append("</AdaptationSet>")
    }
}
