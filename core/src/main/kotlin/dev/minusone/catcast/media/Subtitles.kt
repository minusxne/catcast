package dev.minusone.catcast.media

import dev.minusone.catcast.server.Body
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.Resource
import dev.minusone.catcast.server.TextResource
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Locale

/** A subtitle track to choose from. [resource] is an SRT or WebVTT file. */
data class Subtitle(val language: String, val label: String, val resource: Resource)

/** Remembers a small file, so that seeking around in a film doesn't download its subtitles again. */
internal class CachedResource(private val original: Resource) : Resource {
    private val bytes by lazy { original.read() }
    override val mime get() = original.mime
    override fun open(range: ByteRange?) = Body(bytes.inputStream(), 0, bytes.size - 1L, bytes.size.toLong(), false)
}

private fun Resource.read(): ByteArray = open(null).use { it.stream.readBytes() }

/** Serves a subtitle file as WebVTT, the only kind the player reads, with times moved back by [shiftSec]. */
internal class VttResource(private val original: Resource, private val shiftSec: Double) : Resource {
    override val mime = "text/vtt"
    override fun open(range: ByteRange?): Body = TextResource(toVtt(decode(original.read()), shiftSec), mime).open(null)

    internal companion object {
        private val TIMES = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{3})(.*)""")

        /** UTF-8 if it is valid UTF-8, else the usual encoding of older Central European files. */
        fun decode(bytes: ByteArray): String = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, runCatching { Charset.forName("windows-1250") }.getOrDefault(Charsets.ISO_8859_1))
        }.removePrefix("\uFEFF")

        fun toVtt(text: String, shiftSec: Double): String = buildString {
            append("WEBVTT\n\n")
            for (block in text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n\\s*\n"))) {
                val lines = block.trim('\n').lines()
                val at = lines.indexOfFirst { TIMES.matches(it.trim()) }
                if (at < 0) continue
                val g = TIMES.matchEntire(lines[at].trim())!!.groupValues
                val start = seconds(g, 1) - shiftSec
                val end = seconds(g, 5) - shiftSec
                if (end <= 0) continue
                append(stamp(start.coerceAtLeast(0.0))).append(" --> ").append(stamp(end)).append(g[9]).append('\n')
                lines.drop(at + 1).forEach { append(it.replace(Regex("""\{\\[^}]*\}|</?font[^>]*>"""), "")).append('\n') }
                append('\n')
            }
        }

        private fun seconds(g: List<String>, i: Int) =
            (g[i].toLongOrNull() ?: 0) * 3600 + g[i + 1].toLong() * 60 + g[i + 2].toLong() + g[i + 3].toLong() / 1000.0

        private fun stamp(s: Double): String {
            val ms = Math.round(s * 1000)
            return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
        }
    }
}
