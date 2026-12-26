package dev.minusone.catcast.cast

import dev.minusone.catcast.media.MediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CastException(message: String, cause: Throwable? = null) : IOException(message, cause)

enum class PlayerState { IDLE, BUFFERING, PLAYING, PAUSED }

/** What is on the TV, whoever started it. */
data class CastMedia(
    val sessionId: Int,
    val state: PlayerState,
    val idleReason: String?,
    val title: String?,
    val subtitle: String?,
    val image: String?,
    val duration: Double?,
    /** Lines of the picture actually being decoded, once known. */
    val height: Int?,
    /** Position in seconds when [updatedAt] (System.nanoTime) was taken. */
    val position: Double,
    val updatedAt: Long,
) {
    fun positionNow(): Double {
        val elapsed = if (state == PlayerState.PLAYING) (System.nanoTime() - updatedAt) / 1e9 else 0.0
        return (position + elapsed).coerceAtMost(duration ?: Double.MAX_VALUE)
    }
}

data class CastStatus(
    val connected: Boolean = false,
    val volume: Double = 0.0,
    val muted: Boolean = false,
    /** Running app, null when the Chromecast shows its idle screen. */
    val appId: String? = null,
    val appName: String? = null,
    val media: CastMedia? = null,
    /** Why the connection dropped, if it did. */
    val error: String? = null,
)

/** What to put on the TV. URLs must be reachable from the Chromecast. */
data class LoadRequest(
    val url: String,
    val mime: String,
    val kind: MediaKind,
    val title: String,
    val subtitle: String = "",
    val image: String? = null,
    val startAt: Double = 0.0,
    /** For HLS only: the player assumes MPEG-TS segments unless told. */
    val hlsSegments: String? = null,
    /** WebVTT tracks to choose from, and which one to start with. */
    val subtitles: List<TextTrack> = emptyList(),
    val activeSubtitle: Int? = null,
)

data class TextTrack(val url: String, val label: String, val language: String)

/** One connection to one Chromecast: speaks Cast v2 and mirrors the device's state in [status]. */
class CastClient(val device: CastDevice, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow(CastStatus())
    val status: StateFlow<CastStatus> = _status.asStateFlow()

    private lateinit var channel: CastChannel
    private var heartbeat: Job? = null
    private val requestIds = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()

    /** The running app as the protocol addresses it. */
    private data class App(val id: String, val sessionId: String, val transportId: String, val hasMedia: Boolean)
    private val app = MutableStateFlow<App?>(null)

    val localAddress: InetAddress get() = channel.localAddress

    suspend fun open() = withContext(Dispatchers.IO) {
        try {
            channel = CastChannel(device.host, device.port, ::onMessage, ::onClosed)
        } catch (e: IOException) {
            throw CastException("Can't reach ${device.name} at ${device.host}", e)
        }
        send(PLATFORM, NS_CONNECTION) { put("type", "CONNECT") }
        _status.update { it.copy(connected = true, error = null) }
        heartbeat = scope.launch(Dispatchers.IO) {
            while (true) {
                delay(5_000)
                runCatching { send(PLATFORM, NS_HEARTBEAT) { put("type", "PING") } }.onFailure { channel.close() }
            }
        }
        request(PLATFORM, NS_RECEIVER) { put("type", "GET_STATUS") }
        Unit
    }

    fun close() {
        heartbeat?.cancel()
        if (::channel.isInitialized) channel.close()
    }

    /** Opens the default media player on the TV (unless it is already open) and plays [media]. */
    suspend fun load(media: LoadRequest) = withContext(Dispatchers.IO) {
        val player = app.value?.takeIf { it.id == MEDIA_PLAYER } ?: launchPlayer()
        request(player.transportId, NS_MEDIA, LOAD_TIMEOUT) {
            put("type", "LOAD")
            put("sessionId", player.sessionId)
            put("autoplay", true)
            put("currentTime", media.startAt)
            putJsonArray("activeTrackIds") { media.activeSubtitle?.let { add(FIRST_TEXT_TRACK + it) } }
            putJsonObject("media") {
                put("contentId", media.url)
                put("contentType", media.mime)
                put("streamType", if (media.kind == MediaKind.IMAGE) "NONE" else "BUFFERED")
                media.hlsSegments?.let { put("hlsSegmentFormat", it) }
                if (media.subtitles.isNotEmpty()) putJsonArray("tracks") {
                    media.subtitles.forEachIndexed { i, t ->
                        addJsonObject {
                            put("trackId", FIRST_TEXT_TRACK + i)
                            put("type", "TEXT"); put("subtype", "SUBTITLES")
                            put("trackContentId", t.url); put("trackContentType", "text/vtt")
                            put("name", t.label); put("language", t.language)
                        }
                    }
                }
                putJsonObject("metadata") {
                    put("metadataType", when (media.kind) { MediaKind.AUDIO -> 3; MediaKind.IMAGE -> 4; MediaKind.VIDEO -> 0 })
                    put("title", media.title)
                    put(if (media.kind == MediaKind.VIDEO) "subtitle" else "artist", media.subtitle)
                    media.image?.let { putJsonArray("images") { addJsonObject { put("url", it) } } }
                }
            }
        }
        Unit
    }

    private suspend fun launchPlayer(): App {
        request(PLATFORM, NS_RECEIVER, LAUNCH_TIMEOUT) { put("type", "LAUNCH"); put("appId", MEDIA_PLAYER) }
        // The reply can precede the app being ready to talk; wait until it announces the media channel.
        return withTimeoutOr("${device.name} did not open its player", LAUNCH_TIMEOUT) {
            app.first { it?.id == MEDIA_PLAYER && it.hasMedia }!!
        }
    }

    suspend fun play() = mediaCommand("PLAY")
    suspend fun pause() = mediaCommand("PAUSE")
    suspend fun seek(seconds: Double) = mediaCommand("SEEK") { put("currentTime", seconds.coerceAtLeast(0.0)) }

    /** Switches to a track of the last [LoadRequest], or null for none. */
    suspend fun setSubtitle(index: Int?) = mediaCommand("EDIT_TRACKS_INFO") {
        putJsonArray("activeTrackIds") { index?.let { add(FIRST_TEXT_TRACK + it) } }
    }

    suspend fun setVolume(level: Double) = receiverVolume { put("level", level.coerceIn(0.0, 1.0)) }
    suspend fun setMuted(muted: Boolean) = receiverVolume { put("muted", muted) }

    /** Closes whatever app is running, ours or not, and returns the TV to the idle screen. */
    suspend fun stopApp() = withContext(Dispatchers.IO) {
        val running = app.value ?: return@withContext
        request(PLATFORM, NS_RECEIVER) { put("type", "STOP"); put("sessionId", running.sessionId) }
        Unit
    }

    private suspend fun receiverVolume(volume: JsonObjectBuilder.() -> Unit) = withContext(Dispatchers.IO) {
        request(PLATFORM, NS_RECEIVER) { put("type", "SET_VOLUME"); putJsonObject("volume", volume) }
        Unit
    }

    private suspend fun mediaCommand(type: String, extra: JsonObjectBuilder.() -> Unit = {}) = withContext(Dispatchers.IO) {
        val target = app.value ?: throw CastException("Nothing is playing")
        val media = _status.value.media ?: throw CastException("Nothing is playing")
        request(target.transportId, NS_MEDIA) { put("type", type); put("mediaSessionId", media.sessionId); extra() }
        Unit
    }

    // ---- wire ----

    private fun send(to: String, namespace: String, body: JsonObjectBuilder.() -> Unit) =
        channel.send(CastMessage(SENDER, to, namespace, buildJsonObject(body).toString()))

    private suspend fun request(to: String, namespace: String, timeout: Long = REPLY_TIMEOUT, body: JsonObjectBuilder.() -> Unit): JsonObject {
        val id = requestIds.incrementAndGet()
        val reply = CompletableDeferred<JsonObject>()
        pending[id] = reply
        try {
            try {
                send(to, namespace) { body(); put("requestId", id) }
            } catch (e: IOException) {
                throw CastException("Lost connection to ${device.name}", e)
            }
            val message = withTimeoutOr("${device.name} did not answer", timeout) { reply.await() }
            when (val type = message.text("type")) {
                "LOAD_FAILED" -> throw CastException("The Chromecast can't play this. The format is probably not supported.")
                "LOAD_CANCELLED" -> throw CastException("Something else started playing")
                "LAUNCH_ERROR", "INVALID_REQUEST", "INVALID_PLAYER_STATE" ->
                    throw CastException("The Chromecast refused (${message.text("reason") ?: type})")
            }
            return message
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun <T> withTimeoutOr(message: String, ms: Long, block: suspend () -> T): T =
        try { withTimeout(ms) { block() } } catch (e: TimeoutCancellationException) { throw CastException(message, e) }

    private fun onMessage(m: CastMessage) {
        val json = runCatching { Json.parseToJsonElement(m.payload) as JsonObject }.getOrNull() ?: return
        when (json.text("type")) {
            "PING" -> send(m.source, NS_HEARTBEAT) { put("type", "PONG") }
            "RECEIVER_STATUS" -> json.obj("status")?.let(::onReceiverStatus)
            "MEDIA_STATUS" -> if (m.source == app.value?.transportId) onMediaStatus(json["status"] as? JsonArray)
            "CLOSE" -> if (m.source == app.value?.transportId) { app.value = null; _status.update { it.copy(media = null) } }
        }
        json.number("requestId")?.toInt()?.let { pending[it]?.complete(json) }
    }

    private fun onReceiverStatus(status: JsonObject) {
        val running = (status["applications"] as? JsonArray)?.firstOrNull() as? JsonObject
        val next = running?.takeUnless { it["isIdleScreen"].bool() == true || it.text("appId") == IDLE_SCREEN }?.let { a ->
            App(
                id = a.text("appId").orEmpty(),
                sessionId = a.text("sessionId").orEmpty(),
                transportId = a.text("transportId").orEmpty(),
                hasMedia = (a["namespaces"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.text("name") == NS_MEDIA },
            )
        }
        val previous = app.value
        val volume = status.obj("volume")
        _status.update {
            it.copy(
                volume = volume?.number("level") ?: it.volume,
                muted = volume?.get("muted").bool() ?: it.muted,
                appId = next?.id,
                appName = if (next == null) null else running.text("displayName"),
                media = if (next?.transportId == previous?.transportId) it.media else null,
            )
        }
        if (next != null && next.transportId != previous?.transportId) {
            send(next.transportId, NS_CONNECTION) { put("type", "CONNECT") }
        }
        // Also pick up media started by a phone or another app, so it can be controlled from here.
        if (next?.hasMedia == true && (next.transportId != previous?.transportId || !previous.hasMedia)) {
            send(next.transportId, NS_MEDIA) { put("type", "GET_STATUS"); put("requestId", requestIds.incrementAndGet()) }
        }
        app.value = next
    }

    private fun onMediaStatus(list: JsonArray?) {
        val s = list?.firstOrNull() as? JsonObject
        _status.update { current ->
            if (s == null) return@update current.copy(media = null)
            val id = s.number("mediaSessionId")?.toInt() ?: return@update current
            // Updates leave out the media description when it hasn't changed.
            val old = current.media?.takeIf { it.sessionId == id }
            val info = s.obj("media")
            val meta = info?.obj("metadata")
            current.copy(media = CastMedia(
                sessionId = id,
                state = when (s.text("playerState")) {
                    "PLAYING" -> PlayerState.PLAYING
                    "PAUSED" -> PlayerState.PAUSED
                    "BUFFERING", "LOADING" -> PlayerState.BUFFERING
                    else -> PlayerState.IDLE
                },
                idleReason = s.text("idleReason"),
                title = meta?.text("title") ?: old?.title,
                subtitle = meta?.let { it.text("subtitle") ?: it.text("artist") } ?: old?.subtitle,
                image = ((meta?.get("images") as? JsonArray)?.firstOrNull() as? JsonObject)?.text("url") ?: old?.image,
                duration = info?.number("duration")?.takeIf { it > 0 } ?: old?.duration,
                height = s.obj("videoInfo")?.number("height")?.toInt()?.takeIf { it > 0 } ?: old?.height,
                position = s.number("currentTime") ?: old?.position ?: 0.0,
                updatedAt = System.nanoTime(),
            ))
        }
    }

    private fun onClosed(cause: Throwable?) {
        heartbeat?.cancel()
        app.value = null
        val message = cause?.let { "Lost connection to ${device.name}" }
        pending.values.forEach { it.completeExceptionally(CastException(message ?: "Disconnected")) }
        _status.update { CastStatus(error = message) }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.obj(key: String) = get(key) as? JsonObject
    private fun JsonElement?.bool() = (this as? JsonPrimitive)?.booleanOrNull

    companion object {
        /** Google's Default Media Receiver: plays any URL, needs no registration. */
        const val MEDIA_PLAYER = "CC1AD845"
        private const val IDLE_SCREEN = "E8C28D3C"

        /** Clear of the numbers the player gives to tracks inside the media. */
        private const val FIRST_TEXT_TRACK = 100

        private const val SENDER = "sender-catcast"
        private const val PLATFORM = "receiver-0"
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"

        private const val REPLY_TIMEOUT = 10_000L
        // First-generation Chromecasts are slow to open apps and start streams.
        private const val LAUNCH_TIMEOUT = 30_000L
        private const val LOAD_TIMEOUT = 45_000L
    }
}
