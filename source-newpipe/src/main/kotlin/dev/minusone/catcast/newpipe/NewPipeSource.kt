package dev.minusone.catcast.newpipe

import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.ResultPage
import dev.minusone.catcast.media.SearchableSource
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.HttpResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.util.Locale

/** YouTube, YouTube Music and SoundCloud the way NewPipe reads them: no account, no API key, no ads. */
class NewPipeSource(private val http: OkHttpClient) : SearchableSource {
    override val id = "newpipe"
    override val name = "NewPipe"

    private class Category(val service: StreamingService, val filter: String?, val kind: MediaKind)
    private val byName = linkedMapOf(
        "YouTube" to Category(ServiceList.YouTube, YoutubeSearchQueryHandlerFactory.VIDEOS, MediaKind.VIDEO),
        "YouTube Music" to Category(ServiceList.YouTube, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS, MediaKind.AUDIO),
        "SoundCloud" to Category(ServiceList.SoundCloud, "tracks", MediaKind.AUDIO),
    )
    override val categories = byName.keys.toList()

    init {
        val locale = Locale.getDefault()
        val country = locale.country.takeIf { it.length == 2 } ?: "US"
        NewPipe.init(NewPipeDownloader(http), Localization(locale.language.ifBlank { "en" }, country), ContentCountry(country))
    }

    override suspend fun search(query: String, category: String, next: Any?): ResultPage = io {
        val c = byName.getValue(category)
        val handler = c.service.searchQHFactory.fromQuery(query, listOfNotNull(c.filter), "")
        fun page(items: List<InfoItem>, nextPage: Page?) = ResultPage(
            items.filterIsInstance<StreamInfoItem>().filterNot { it.streamType.isLive() }.map { entry(it, c.kind) },
            nextPage?.takeIf { Page.isValid(it) },
        )
        if (next == null) SearchInfo.getInfo(c.service, handler).let { page(it.relatedItems, it.nextPage) }
        else SearchInfo.getMoreItems(c.service, handler, next as Page).let { page(it.items, it.nextPage) }
    }

    override suspend fun open(link: String): MediaEntry? = io {
        val service = runCatching { NewPipe.getServiceByUrl(link) }.getOrNull() ?: return@io null
        if (service.getLinkTypeByUrl(link) != StreamingService.LinkType.STREAM) return@io null
        val info = StreamInfo.getInfo(service, link)
        val kind = if (info.streamType.isAudio()) MediaKind.AUDIO else MediaKind.VIDEO
        MediaEntry(id, info.url, info.name, info.uploaderName.orEmpty().artist(), info.thumbnails.best(), info.duration, kind)
    }

    override suspend fun resolve(entry: MediaEntry, quality: Quality): Playable = io {
        val info = workingStreams(entry.uri)
        if (info.streamType.isLive()) throw IOException("Live streams aren't supported yet")
        val audio = info.audioStreams.filter(::isPlainFile)
        if (entry.kind == MediaKind.AUDIO || quality == Quality.AUDIO) {
            pickAudio(audio)?.let { return@io Playable.Single(resource(it), safe = true) }
            // SoundCloud has only playlists, open to any player.
            val hls = pickAudio(info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.HLS })
                ?: throw IOException("No audio the Chromecast can play")
            return@io Playable.Hls(hls.content, fragmentedMp4 = hls.format?.mimeType == "audio/mp4")
        }
        val video = pickVideo(info.videoOnlyStreams.filter(::isPlainFile), quality.maxHeight)
        // DASH needs the index of each file, so only AAC in MP4 qualifies here.
        val sound = pickAudio(audio.filter { it.indexEnd > 0 && it.codec.orEmpty().startsWith("mp4a") })
        if (video != null && sound != null) {
            return@io Playable.Split(track(video), track(sound), info.duration.toDouble())
        }
        val combined = info.videoStreams.filter(::isPlainFile).filter { it.format?.mimeType == "video/mp4" }
        val best = combined.filter { it.height() <= quality.maxHeight }.maxByOrNull { it.height() } ?: combined.minByOrNull { it.height() }
        Playable.Single(resource(best ?: throw IOException("No video the Chromecast can play")), safe = true)
    }

    /**
     * About one in eight YouTube lookups returns links that stop working after the first megabyte.
     * It affects all streams of that lookup, so check the end of one and ask again. Bad ones come in bursts,
     * hence the growing pause.
     */
    private fun workingStreams(url: String): StreamInfo {
        repeat(MAX_LOOKUPS) { attempt ->
            if (attempt > 1) Thread.sleep(400L * attempt)
            val info = StreamInfo.getInfo(NewPipe.getServiceByUrl(url), url)
            val sample = info.audioStreams.firstOrNull(::isPlainFile) ?: return info
            val size = sample.content.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull() ?: return info
            if (runCatching { resource(sample).open(ByteRange(size - 1)).close() }.isSuccess) return info
        }
        throw IOException("YouTube is refusing this video right now. Try again in a moment.")
    }

    private fun resource(s: Stream): HttpResource {
        // YouTube only serves a stream to the client identity its URL was made for.
        val agent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(s.content)) YoutubeParsingHelper.getVisionOsUserAgent(null)
        else NewPipeDownloader.USER_AGENT
        return HttpResource(http, s.content, s.format?.mimeType ?: "video/mp4", mapOf("User-Agent" to agent))
    }

    private fun track(s: VideoStream) = Playable.Track(
        resource(s), s.codec, s.bitrate, s.initStart.toLong()..s.initEnd, s.indexStart.toLong()..s.indexEnd, s.width, s.height,
    )

    private fun track(s: AudioStream) = Playable.Track(
        resource(s), s.codec, s.bitrate, s.initStart.toLong()..s.initEnd, s.indexStart.toLong()..s.indexEnd,
    )

    private fun entry(item: StreamInfoItem, kind: MediaKind) = MediaEntry(
        id, item.url, item.name, item.uploaderName.orEmpty().artist(), item.thumbnails.best(), item.duration.takeIf { it > 0 }, kind,
    )

    internal companion object {
        private const val MAX_LOOKUPS = 5

        /**
         * Everything since the 2013 model decodes H.264, up to 1080p30 or 720p60. Only the wanted size is
         * offered: given a choice, old models settle on 480p even when the network can carry far more.
         */
        fun pickVideo(streams: List<VideoStream>, maxHeight: Int): VideoStream? {
            val usable = streams
                .filter { it.codec.orEmpty().startsWith("avc1") && it.indexEnd > 0 }
                .filter { it.fps <= if (it.height > 720) 30 else 60 }
            return usable.filter { it.height <= maxHeight }.maxWithOrNull(compareBy<VideoStream> { it.height }.thenBy { it.bitrate })
                ?: usable.minByOrNull { it.height }
        }

        /** The original language if there are dubs, then AAC/MP3 (Opus is patchy on old models), then bitrate. */
        fun pickAudio(streams: List<AudioStream>): AudioStream? = streams.maxWithOrNull(
            compareBy<AudioStream> { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
                .thenBy { it.format?.mimeType == "audio/mp4" || it.format?.mimeType == "audio/mpeg" }
                .thenBy { it.averageBitrate },
        )

        fun isPlainFile(s: Stream) = s.isUrl && s.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP

        private fun VideoStream.height() = height.takeIf { it > 0 } ?: resolution.substringBefore('p').toIntOrNull() ?: 0
        private fun StreamType.isLive() = this == StreamType.LIVE_STREAM || this == StreamType.AUDIO_LIVE_STREAM
        private fun StreamType.isAudio() = this == StreamType.AUDIO_STREAM || this == StreamType.POST_LIVE_AUDIO_STREAM

        /** YouTube Music's auto-generated channels are called "Artist - Topic". */
        private fun String.artist() = removeSuffix(" - Topic")

        /** Largest one. Album art on googleusercontent.com comes in whatever size the URL asks for. */
        private fun List<Image>.best() = maxByOrNull { it.height }?.url?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")

        private suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO, block)
    }
}
