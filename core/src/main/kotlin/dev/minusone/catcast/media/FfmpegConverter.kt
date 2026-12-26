package dev.minusone.catcast.media

import dev.minusone.catcast.server.Body
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.RangeNotSatisfiable
import dev.minusone.catcast.server.Resource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Converts with the ffmpeg and ffprobe programs at the given paths, touching only what needs it. */
class FfmpegConverter(private val ffmpeg: String, private val ffprobe: String) : Converter {

    override suspend fun inspect(input: String, quality: Quality): Conversion? {
        val info = runInterruptible(Dispatchers.IO) { probe(input) }
        return plan(info, quality)?.let { Job(input, it) }
    }

    private fun probe(input: String): JsonObject {
        val process = ProcessBuilder(ffprobe, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", input).start()
        val problem = StringBuilder()
        val errors = thread(isDaemon = true) { runCatching { process.errorStream.bufferedReader().forEachLine { problem.append(it).append('\n') } } }
        // A torrent with few peers can take a while to produce its first bytes.
        val watchdog = thread(isDaemon = true) {
            runCatching { if (!process.waitFor(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)) process.destroyForcibly() }
        }
        try {
            val text = process.inputStream.bufferedReader().readText()
            errors.join(1000)
            val json = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()
            if (json?.get("streams") !is JsonArray) {
                throw IOException(if (watchdog.isAlive || problem.isNotEmpty()) "Can't read this: ${reason(problem.toString())}" else "No data arrived. The stream may have no sources right now.")
            }
            return json
        } finally {
            process.destroyForcibly()
        }
    }

    internal data class Plan(
        val video: Int?, val copyVideo: Boolean, val height: Int, val fps: Double, val hdr: Boolean,
        val audio: Int?, val copyAudio: Boolean, val durationSec: Double?,
    )

    private inner class Job(private val input: String, private val plan: Plan) : Conversion {
        override val durationSec get() = plan.durationSec
        override fun from(seconds: Double): Resource = Output(command(input, plan, seconds), if (plan.video != null) "video/mp4" else "audio/mp4")
    }

    private inner class Output(private val arguments: List<String>, override val mime: String) : Resource {
        override fun open(range: ByteRange?): Body {
            // Made on the fly: there is only a beginning.
            if (range != null && range.first != 0L) throw RangeNotSatisfiable(-1)
            val process = ProcessBuilder(listOf(ffmpeg) + arguments).start()
            val problem = StringBuffer()
            val errors = thread(isDaemon = true) { runCatching { process.errorStream.bufferedReader().forEachLine { problem.append(it).append('\n') } } }
            val stream = object : FilterInputStream(process.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n < 0 && process.waitFor() != 0) {
                        errors.join(1000)
                        throw IOException("Conversion failed: ${reason(problem.toString())}")
                    }
                    return n
                }
                override fun close() { process.destroyForcibly(); runCatching { super.close() } }
            }
            return Body(stream, 0, -1, -1, partial = false)
        }
    }

    companion object {
        /** null when ffmpeg isn't installed. */
        fun find(): FfmpegConverter? {
            // Apps started from a menu don't always get ~/.local/bin in their PATH.
            val folders = System.getenv("PATH").orEmpty().split(File.pathSeparator) + "${System.getProperty("user.home")}/.local/bin"
            fun program(name: String) = folders.map { File(it, name) }.firstOrNull { it.canExecute() }?.path
            return FfmpegConverter(program("ffmpeg") ?: return null, program("ffprobe") ?: return null)
        }

        private const val PROBE_TIMEOUT_SEC = 90L

        /** More than this and ordinary Wi-Fi to an old Chromecast starts to stall. */
        private const val MAX_BITRATE = 12_000_000L

        /** What plays without conversion, by container. */
        private val CONTAINERS = setOf("mp4", "mov", "matroska", "webm", "mp3", "flac", "ogg", "wav", "aac")
        private val AUDIO = setOf("aac", "mp3", "opus", "vorbis", "flac")
        private val HDR = setOf("smpte2084", "arib-std-b67")

        private fun reason(log: String) = log.lines().lastOrNull { it.isNotBlank() }?.substringAfter("] ")?.take(160) ?: "unknown error"

        internal fun plan(info: JsonObject, quality: Quality): Plan? {
            fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
            fun JsonObject.int(key: String) = text(key)?.toIntOrNull()
            fun JsonObject.flag(key: String) = (get("disposition") as? JsonObject)?.int(key) == 1

            val format = info["format"] as? JsonObject ?: JsonObject(emptyMap())
            val streams = (info["streams"] as JsonArray).filterIsInstance<JsonObject>()
            // Cover art counts as a video stream; it isn't one.
            val video = streams.firstOrNull { it.text("codec_type") == "video" && !it.flag("attached_pic") }.takeIf { quality != Quality.AUDIO }
            val sounds = streams.filter { it.text("codec_type") == "audio" }
            val audio = sounds.firstOrNull { it.flag("default") } ?: sounds.firstOrNull()
            if (video == null && audio == null) throw IOException("There is no video or sound in this")

            val height = video?.int("height") ?: 0
            val fps = video?.text("avg_frame_rate")?.split('/')?.mapNotNull { it.toDoubleOrNull() }
                ?.takeIf { it.size == 2 && it[1] > 0 }?.let { it[0] / it[1] } ?: 0.0
            val bitrate = format.text("bit_rate")?.toLongOrNull() ?: 0
            val videoPlays = video == null || (
                (video.text("codec_name") == "h264" && video.text("pix_fmt") in setOf("yuv420p", "yuvj420p") && (video.int("level") ?: 0) <= 42 ||
                    video.text("codec_name") == "vp8") &&
                    height <= quality.maxHeight && fps <= (if (height > 720) 30.5 else 60.5) && bitrate <= MAX_BITRATE
                )
            val audioPlays = audio == null || (audio.text("codec_name") in AUDIO && (audio.int("channels") ?: 2) <= 2)
            // The player takes whichever sound track comes first, so a wanted one further down needs picking out.
            val rightTrack = audio == null || audio === sounds.first()
            val containerPlays = format.text("format_name").orEmpty().split(',').any { it in CONTAINERS }
            val droppedVideo = video == null && streams.any { it.text("codec_type") == "video" && !it.flag("attached_pic") }
            if (videoPlays && audioPlays && rightTrack && containerPlays && !droppedVideo) return null

            return Plan(
                video = video?.int("index"), copyVideo = videoPlays && video?.text("codec_name") == "h264",
                height = height, fps = fps, hdr = video?.text("color_transfer") in HDR,
                audio = audio?.int("index"), copyAudio = audioPlays && audio?.text("codec_name") == "aac",
                durationSec = format.text("duration")?.toDoubleOrNull()?.takeIf { it > 0 },
            ).let { p -> p.copy(height = targetHeight(p, quality)) }
        }

        /** 1080 lines only up to 30 frames a second: the limit of the first Chromecasts. */
        private fun targetHeight(p: Plan, quality: Quality) = minOf(p.height, quality.maxHeight, if (p.fps > 30.5) 720 else 1080)

        internal fun command(input: String, plan: Plan, start: Double): List<String> = buildList {
            this += listOf("-v", "error", "-nostdin")
            if (input.startsWith("http")) this += listOf("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5")
            if (start > 0) {
                // Copied video can only start on a key frame; have the sound start there too.
                if (plan.copyVideo) this += "-noaccurate_seek"
                this += listOf("-ss", "%.3f".format(java.util.Locale.ROOT, start))
            }
            this += listOf("-i", input)
            if (plan.video != null) {
                this += listOf("-map", "0:${plan.video}")
                if (plan.copyVideo) this += listOf("-c:v", "copy")
                else {
                    val (rate, buffer) = when { plan.height > 720 -> "8M" to "12M"; plan.height > 480 -> "5M" to "8M"; else -> "2500k" to "4M" }
                    val fit = "scale=-2:${plan.height}:flags=bicubic"
                    // Without tone mapping, HDR films come out grey and washed out.
                    val sdr = "zscale=t=linear:npl=100,format=gbrpf32le,zscale=p=bt709,tonemap=hable:desat=0,zscale=t=bt709:m=bt709:r=tv"
                    this += listOf("-vf", if (plan.hdr) "$fit,$sdr,format=yuv420p" else "$fit,format=yuv420p")
                    this += listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-maxrate", rate, "-bufsize", buffer)
                    this += listOf("-profile:v", "high", "-level", "4.1", "-force_key_frames", "expr:gte(t,n_forced*2)")
                }
            }
            if (plan.audio != null) {
                this += listOf("-map", "0:${plan.audio}")
                this += if (plan.copyAudio) listOf("-c:a", "copy") else listOf("-c:a", "aac", "-b:a", "192k", "-ac", "2")
            }
            this += listOf("-sn", "-dn", "-map_chapters", "-1", "-movflags", "frag_keyframe+empty_moov+default_base_moof", "-f", "mp4", "pipe:1")
        }
    }
}
