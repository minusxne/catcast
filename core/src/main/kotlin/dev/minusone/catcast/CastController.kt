package dev.minusone.catcast

import dev.minusone.catcast.cast.CastClient
import dev.minusone.catcast.cast.CastDevice
import dev.minusone.catcast.cast.CastException
import dev.minusone.catcast.cast.CastStatus
import dev.minusone.catcast.cast.Discovery
import dev.minusone.catcast.cast.LoadRequest
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.DashManifest
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.server.MediaServer
import dev.minusone.catcast.server.TextResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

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
    private val settings: Settings,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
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

    private class Connection(val client: CastClient, val server: MediaServer, val watcher: Job)
    private var connection: Connection? = null
    private val connectLock = Mutex()
    private var playJob: Job? = null
    /** Media session whose end was already acted on, so one ending can't skip two entries. */
    private var endedSession: Int? = null

    fun start() {
        discovery.start()
        // Reconnect to the last device by address: faster than waiting for discovery.
        settings.lastHost?.let { host ->
            scope.launch {
                CastDevice.probe(host, http)?.let { discovery.add(it); if (_device.value == null) attempt { connectTo(it) } }
            }
        }
    }

    fun close() {
        disconnect()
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
        disconnect()
        _connecting.value = true
        try {
            val client = CastClient(device, scope)
            client.open()
            _device.value = device
            val watcher = scope.launch {
                client.status.collect { status ->
                    _status.value = status
                    onStatus(status)
                }
            }
            connection = Connection(client, MediaServer(client.localAddress), watcher)
            settings.lastHost = device.host
        } finally {
            _connecting.value = false
        }
    }

    /** Leaves the TV playing what the Chromecast can fetch by itself; relayed streams stop. */
    fun disconnect() {
        playJob?.cancel()
        connection?.run { watcher.cancel(); client.close(); server.close() }
        connection = null
        _device.value = null
        _status.value = CastStatus()
    }

    private fun onStatus(status: CastStatus) {
        if (!status.connected) {
            status.error?.let { _error.value = it; disconnect() }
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

    /** Plays whatever is behind [link], using the first source that recognises it. */
    suspend fun playLink(link: String) = attempt {
        val entry = sources.firstNotNullOfOrNull { it.open(link.trim()) } ?: throw CastException("Nothing playable behind that link")
        play(listOf(entry))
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
        // Reopen what's playing at the same spot; files have only the one quality.
        val entry = _queue.value.current ?: return
        val media = _status.value.media ?: return
        if (entry.sourceId != LocalFiles.ID && media.state != PlayerState.IDLE) playCurrent(media.positionNow())
    }

    private fun playCurrent(startAt: Double = 0.0) {
        val entry = _queue.value.current ?: return
        val target = connection
        if (target == null) {
            _error.value = "Pick a Chromecast first"
            return
        }
        playJob?.cancel()
        playJob = scope.launch {
            _loading.value = true
            try {
                attempt {
                    val source = sources.first { it.id == entry.sourceId }
                    val playable = source.resolve(entry, _quality.value)
                    target.server.clear()
                    target.client.load(request(target.server, entry, playable, startAt))
                }
            } finally {
                // A newer play() owns the flag once it has replaced this job.
                if (playJob === coroutineContext[Job]) _loading.value = false
            }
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
    fun seek(seconds: Double) = command { it.seek(seconds) }
    fun setVolume(level: Double) = command { it.setVolume(level) }
    fun toggleMute() = command { it.setMuted(!_status.value.muted) }

    /** Clears the TV, whatever is on it. */
    fun stop(): Job {
        playJob?.cancel()
        _loading.value = false
        _queue.value = Queue()
        return command { it.stopApp() }
    }

    fun dismissError() { _error.value = null }

    private fun command(block: suspend (CastClient) -> Unit) = scope.launch {
        connection?.let { attempt { block(it.client) } }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            _error.value = null
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = connection?.server?.lastError ?: e.message ?: e.javaClass.simpleName
        }
    }
}
