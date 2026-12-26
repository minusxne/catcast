package dev.minusone.catcast

import dev.minusone.catcast.cast.CastClient
import dev.minusone.catcast.cast.CastDevice
import dev.minusone.catcast.cast.CastException
import dev.minusone.catcast.cast.CastStatus
import dev.minusone.catcast.cast.Discovery
import dev.minusone.catcast.cast.LoadRequest
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.cast.TextTrack
import dev.minusone.catcast.media.CachedResource
import dev.minusone.catcast.media.Conversion
import dev.minusone.catcast.media.Converter
import dev.minusone.catcast.media.DashManifest
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.media.Subtitle
import dev.minusone.catcast.media.VttResource
import dev.minusone.catcast.server.MediaServer
import dev.minusone.catcast.server.TextResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.Locale

data class Queue(val entries: List<MediaEntry> = emptyList(), val index: Int = 0) {
    val current get() = entries.getOrNull(index)
    val hasNext get() = index + 1 < entries.size
    val hasPrevious get() = index > 0
}

/**
 * The whole app minus the user interface: devices, connection, sources, queue.
 * Desktop and Android both drive this and draw its state.
 */
class CastController(
    val sources: List<Source>,
    val settings: Settings,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    /** Without one, only formats the Chromecast knows will play. */
    private val converter: Converter? = null,
) {
    private val discovery = Discovery(scope)
    val devices: StateFlow<List<CastDevice>> = discovery.devices

    private val _device = MutableStateFlow<CastDevice?>(null)
    val device: StateFlow<CastDevice?> = _device.asStateFlow()

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    private val _status = MutableStateFlow(CastStatus())
    val status: StateFlow<CastStatus> = _status.asStateFlow()

    private val _queue = MutableStateFlow(Queue())
    val queue: StateFlow<Queue> = _queue.asStateFlow()

    /** An entry is being looked up or opened on the TV. */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Last thing that went wrong, for the user. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _quality = MutableStateFlow(settings.quality)
    val quality: StateFlow<Quality> = _quality.asStateFlow()

    private val _subtitles = MutableStateFlow<List<Subtitle>>(emptyList())
    /** What can be chosen for the current entry. */
    val subtitles: StateFlow<List<Subtitle>> = _subtitles.asStateFlow()

    private val _subtitle = MutableStateFlow<Int?>(null)
    /** The one showing, as an index into [subtitles]. */
    val subtitle: StateFlow<Int?> = _subtitle.asStateFlow()

    /** A converted stream has its own clock starting at zero: where that zero is, for one media session. */
    private class Converted(val session: Int, val offset: Double, val duration: Double?)
    @Volatile private var converted: Converted? = null

    /** What was found out about the entry playing, kept because seeking and changing subtitles reopen it. */
    private class Prepared(val entry: MediaEntry, val quality: Quality, val playable: Playable, val conversion: Conversion?, val subtitles: List<Subtitle>)
    @Volatile private var prepared: Prepared? = null

    /** The [subtitles] the TV has loaded; it can switch among these at once. */
    @Volatile private var loadedSubtitles: List<Int> = emptyList()

    private class Connection(val client: CastClient, val server: MediaServer, val watcher: Job)
    private var connection: Connection? = null
    private val connectLock = Mutex()
    private var playJob: Job? = null
    private var reconnecting: Job? = null
    /** Disconnected on purpose, so don't reconnect by itself. */
    @Volatile private var left = false
    /** Something was chosen before there was a Chromecast to play it on. */
    @Volatile private var waiting = false
    /** Media session whose end was already acted on, so one ending can't skip two entries. */
    private var endedSession: Int? = null

    /** Whether formats the Chromecast can't play are converted. */
    val converts get() = converter != null

    /** Looks for devices and reconnects to the last one. Call again when the app comes back or the network changes. */
    fun start() {
        discovery.refresh()
        if (left || _device.value != null || _connecting.value || reconnecting?.isActive == true) return
        // By address: faster than waiting for discovery.
        settings.lastHost?.let { host ->
            reconnecting = scope.launch {
                CastDevice.probe(host, http)?.let { discovery.add(it); if (_device.value == null) attempt { connectTo(it) } }
            }
        }
    }

    fun close() {
        hangUp()
        discovery.close()
    }

    // ---- devices ----

    fun connect(device: CastDevice) = scope.launch { attempt { connectTo(device) } }

    /** For networks where discovery doesn't work. */
    fun connectByAddress(host: String) = scope.launch {
        attempt {
            val found = CastDevice.probe(host.trim(), http) ?: throw CastException("No Chromecast at ${host.trim()}")
            discovery.add(found)
            connectTo(found)
        }
    }

    private suspend fun connectTo(device: CastDevice) = connectLock.withLock {
        hangUp()
        left = false
        _connecting.value = true
        try {
            val client = CastClient(device, scope)
            client.open()
            _device.value = device
            val watcher = scope.launch {
                client.status.collect { status ->
                    _status.value = realTime(status)
                    onStatus(status)
                }
            }
            connection = Connection(client, MediaServer(client.localAddress), watcher)
            settings.lastHost = device.host
            if (waiting) playCurrent()
        } finally {
            _connecting.value = false
        }
    }

    /** Leaves the TV playing what the Chromecast can fetch by itself; relayed streams stop. */
    fun disconnect() {
        left = true
        scope.launch { connectLock.withLock { hangUp() } }
    }

    private fun hangUp() {
        playJob?.cancel()
        connection?.run { watcher.cancel(); client.close(); server.close() }
        connection = null
        _device.value = null
        _status.value = CastStatus()
    }

    /** Translates the position within a converted stream to the position in the film. */
    private fun realTime(status: CastStatus): CastStatus {
        val media = status.media ?: return status
        val c = converted?.takeIf { it.session == media.sessionId } ?: return status
        return status.copy(media = media.copy(position = media.position + c.offset, duration = c.duration))
    }

    private fun onStatus(status: CastStatus) {
        if (!status.connected) {
            status.error?.let { _error.value = it; hangUp() }
            return
        }
        val media = status.media ?: return
        if (media.state != PlayerState.IDLE || status.appId != CastClient.MEDIA_PLAYER || media.sessionId == endedSession) return
        when (media.idleReason) {
            "FINISHED" -> { endedSession = media.sessionId; if (_queue.value.hasNext) next() }
            "ERROR" -> {
                endedSession = media.sessionId
                _error.value = connection?.server?.lastError ?: "The Chromecast stopped playing this. The format may not be supported."
            }
        }
    }

    // ---- playing ----

    /** Plays whatever is behind [link], using the first source that recognises it. Returns what it was. */
    suspend fun playLink(link: String): MediaEntry? = playFound { sources.firstNotNullOfOrNull { it.open(link.trim()) } }

    /** Like [playLink], for callers that know better where to look. */
    suspend fun playFound(find: suspend () -> MediaEntry?): MediaEntry? {
        var entry: MediaEntry? = null
        attempt { entry = find() ?: throw CastException("Found nothing to play there") }
        entry?.let { play(listOf(it)) }
        return entry
    }

    fun play(entries: List<MediaEntry>, index: Int = 0) {
        _queue.value = Queue(entries, index)
        playCurrent()
    }

    fun enqueue(entry: MediaEntry) {
        val idle = _queue.value.current == null
        _queue.update { it.copy(entries = it.entries + entry) }
        if (idle) playCurrent()
    }

    fun next() = jump(_queue.value.index + 1)
    fun previous() = jump(_queue.value.index - 1)
    fun jump(index: Int) {
        if (index !in _queue.value.entries.indices) return
        _queue.update { it.copy(index = index) }
        playCurrent()
    }

    fun setQuality(quality: Quality) {
        if (quality == _quality.value) return
        _quality.value = quality
        settings.quality = quality
        // Reopen what's playing at the same spot; without a converter files have only the one quality.
        val entry = _queue.value.current ?: return
        val media = _status.value.media ?: return
        if ((converter != null || entry.sourceId != LocalFiles.ID) && entry.kind != MediaKind.IMAGE && media.state != PlayerState.IDLE) playCurrent(media.positionNow())
    }

    private fun playCurrent(startAt: Double = 0.0): Job? {
        val entry = _queue.value.current ?: return null
        val target = connection
        if (target == null) {
            waiting = true
            return scope.launch {
                if (settings.lastHost != null) delay(4_000) // probably still reconnecting
                if (waiting) _error.value = "Pick a Chromecast to play this on"
            }
        }
        waiting = false
        playJob?.cancel()
        return scope.launch(start = CoroutineStart.LAZY) {
            _loading.value = true
            try {
                attempt {
                    val media = prepare(target.server, entry, reuse = startAt > 0)
                    val conversion = media.conversion
                    val offset = if (conversion != null) startAt else 0.0
                    val chosen = media.subtitles.indexOfFirst { it.language == settings.subtitles }.takeIf { it >= 0 }
                    // The TV downloads every track it is told about, so mention only the likely ones.
                    val likely = setOf(settings.subtitles, Locale.getDefault().language, "en")
                    val offered = media.subtitles.indices.filter { media.subtitles[it].language in likely }
                    _subtitles.value = media.subtitles
                    _subtitle.value = chosen
                    loadedSubtitles = offered
                    target.client.load(
                        request(target.server, entry, conversion?.let { Playable.Single(it.from(offset)) } ?: media.playable, startAt - offset).copy(
                            subtitles = offered.map { i ->
                                val s = media.subtitles[i]
                                TextTrack(target.server.publish(VttResource(s.resource, offset)), s.label, s.language)
                            },
                            activeSubtitle = chosen?.let(offered::indexOf),
                        ),
                    )
                    val session = target.client.status.value.media?.sessionId
                    converted = if (conversion != null && session != null) Converted(session, offset, conversion.durationSec) else null
                    _status.value = realTime(target.client.status.value)
                }
            } finally {
                // A newer play() owns the flag once it has replaced this job.
                if (playJob === coroutineContext[Job]) _loading.value = false
            }
        }.also { playJob = it; it.start() }
    }

    private suspend fun prepare(server: MediaServer, entry: MediaEntry, reuse: Boolean): Prepared = coroutineScope {
        val quality = _quality.value
        val before = prepared?.takeIf { reuse && it.entry == entry }
        server.clear()
        if (before?.quality == quality) return@coroutineScope before
        val source = sources.first { it.id == entry.sourceId }
        val subtitles = async {
            before?.subtitles ?: withTimeoutOrNull(8_000) { runCatching { source.subtitles(entry) }.getOrNull() }.orEmpty()
                .map { it.copy(resource = CachedResource(it.resource)) }
        }
        val playable = source.resolve(entry, quality)
        val conversion = (playable as? Playable.Single)?.takeUnless { it.safe || entry.kind == MediaKind.IMAGE }
            ?.let { converter?.inspect(it.resource.origin ?: server.publish(it.resource), quality) }
        Prepared(entry, quality, playable, conversion, subtitles.await()).also {
            // Converting through our own server's address only works until that address is cleared.
            prepared = it.takeIf { conversion == null || playable.resource.origin != null }
        }
    }

    private fun request(server: MediaServer, entry: MediaEntry, playable: Playable, startAt: Double): LoadRequest {
        val (url, mime) = when (playable) {
            is Playable.Single -> server.publish(playable.resource) to playable.resource.mime
            is Playable.Split -> {
                val manifest = DashManifest.build(playable) { server.publish(it.resource) }
                server.publish(TextResource(manifest, DashManifest.MIME)) to DashManifest.MIME
            }
            is Playable.Hls -> playable.url to "application/x-mpegURL"
        }
        val segments = if ((playable as? Playable.Hls)?.fragmentedMp4 == true) "fmp4" else null
        val kind = if (mime.startsWith("audio/")) MediaKind.AUDIO else entry.kind
        return LoadRequest(url, mime, kind, entry.title, entry.subtitle, entry.thumbnail, startAt, segments)
    }

    // ---- remote control ----

    fun togglePlay() = command { if (_status.value.media?.state == PlayerState.PAUSED) it.play() else it.pause() }
    fun seek(seconds: Double): Job? {
        // A stream being converted can't jump; start converting from there instead.
        val restart = converted != null && converted?.session == _status.value.media?.sessionId
        return if (restart) playCurrent(seconds) else command { it.seek(seconds) }
    }

    /** Shows entry [index] of [subtitles], or none, and remembers the language for next time. */
    fun setSubtitle(index: Int?): Job {
        settings.subtitles = index?.let { _subtitles.value.getOrNull(it)?.language }
        _subtitle.value = index
        val track = index?.let(loadedSubtitles::indexOf)
        if (track == -1) playCurrent(_status.value.media?.positionNow() ?: 0.0)?.let { return it }
        return command { it.setSubtitle(track) }
    }
    fun setVolume(level: Double) = command { it.setVolume(level) }
    fun toggleMute() = command { it.setMuted(!_status.value.muted) }

    /** Clears the TV, whatever is on it. */
    fun stop(): Job {
        playJob?.cancel()
        waiting = false
        _loading.value = false
        _queue.value = Queue()
        _subtitles.value = emptyList()
        return command { it.stopApp() }
    }

    fun dismissError() { _error.value = null }

    private fun command(block: suspend (CastClient) -> Unit) = scope.launch {
        connection?.let { attempt { block(it.client) } }
    }

    private suspend fun attempt(block: suspend CoroutineScope.() -> Unit) {
        try {
            _error.value = null
            coroutineScope { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = connection?.server?.lastError ?: e.message ?: e.javaClass.simpleName
        }
    }
}
