package dev.minusone.catcast.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.PowerManager
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dev.minusone.catcast.CastController
import dev.minusone.catcast.Queue
import dev.minusone.catcast.cast.CastStatus
import dev.minusone.catcast.cast.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the phone streaming to the TV with the screen off, and shows the TV as a media player in the
 * notifications and on the lock screen, volume keys included.
 */
class PlaybackService : Service() {
    private val cast: CastController get() = (application as CatcastApp).controller
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSession
    private lateinit var volume: VolumeProvider
    private var artwork: Pair<String, Bitmap>? = null

    private val cpu by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "catcast:playback") }
    @Suppress("DEPRECATION") // its replacement only counts while the app is on screen
    private val wifi by lazy { getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "catcast:playback") }

    private data class Now(val status: CastStatus, val queue: Queue, val loading: Boolean) {
        val state get() = when {
            loading -> PlayerState.BUFFERING
            status.connected -> status.media?.state ?: PlayerState.IDLE
            else -> PlayerState.IDLE
        }
        val title get() = (if (loading) queue.current?.title else status.media?.title) ?: queue.current?.title ?: status.appName ?: "catcast"
        val detail get() = (if (loading) queue.current?.subtitle else status.media?.subtitle).orEmpty()
        val image get() = if (loading) queue.current?.thumbnail else status.media?.image
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Playing on TV", NotificationManager.IMPORTANCE_LOW))
        volume = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, VOLUME_STEPS, (cast.status.value.volume * VOLUME_STEPS).roundToInt()) {
            override fun onSetVolumeTo(volume: Int) = set(volume)
            override fun onAdjustVolume(direction: Int) { if (direction != 0) set(currentVolume + direction) }
            private fun set(level: Int) {
                currentVolume = level.coerceIn(0, VOLUME_STEPS)
                cast.setVolume(currentVolume.toDouble() / VOLUME_STEPS)
            }
        }
        session = MediaSession(this, "catcast").apply {
            setPlaybackToRemote(volume)
            setSessionActivity(openApp())
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (paused()) cast.togglePlay() }
                override fun onPause() { if (!paused()) cast.togglePlay() }
                override fun onSeekTo(position: Long) { cast.seek(position / 1000.0) }
                override fun onSkipToNext() = cast.next()
                override fun onSkipToPrevious() = cast.previous()
                override fun onStop() { cast.stop() }
                override fun onCustomAction(action: String, extras: Bundle?) { if (action == ACTION_STOP) cast.stop() }
            })
            isActive = true
        }
        val now = combine(cast.status, cast.queue, cast.loading, ::Now)
        scope.launch { now.collectLatest(::show) }
        scope.launch {
            now.map { it.state }.distinctUntilChanged().collectLatest { state ->
                when (state) {
                    PlayerState.IDLE -> delay(15.seconds) // the next one in the queue may be on its way
                    PlayerState.PAUSED -> delay(30.minutes)
                    else -> return@collectLatest
                }
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION, notification(now()), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (intent?.action == ACTION_TOGGLE) cast.togglePlay()
        if (intent?.action == ACTION_STOP) cast.stop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        if (cpu.isHeld) cpu.release()
        if (wifi.isHeld) wifi.release()
        super.onDestroy()
    }

    private fun now() = Now(cast.status.value, cast.queue.value, cast.loading.value)
    private fun paused() = cast.status.value.media?.state == PlayerState.PAUSED

    private suspend fun show(now: Now) {
        // What other apps started doesn't pass through this phone.
        val relaying = now.queue.current != null && now.state != PlayerState.IDLE
        if (relaying && !cpu.isHeld) { cpu.acquire(); wifi.acquire() }
        if (!relaying && cpu.isHeld) { cpu.release(); wifi.release() }

        volume.currentVolume = (now.status.volume * VOLUME_STEPS).roundToInt()
        session.setPlaybackState(playbackState(now))
        publish(now)
        val image = now.image ?: return
        if (artwork?.first == image) return
        val result = SingletonImageLoader.get(this).execute(ImageRequest.Builder(this).data(image).size(512).allowHardware(false).build())
        artwork = image to (result.image ?: return).toBitmap()
        publish(now)
    }

    @SuppressLint("NotificationPermission") // a media session's notification needs no permission
    private fun publish(now: Now) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, now.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, now.detail)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, now.status.media?.duration?.takeUnless { now.loading }?.let { (it * 1000).toLong() } ?: -1)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork?.takeIf { it.first == now.image }?.second)
                .build(),
        )
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(now))
    }

    private fun playbackState(now: Now): PlaybackState {
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (now.status.media?.duration != null) actions = actions or PlaybackState.ACTION_SEEK_TO
        if (now.queue.hasNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (now.queue.hasPrevious) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        val state = when (now.state) {
            PlayerState.PLAYING -> PlaybackState.STATE_PLAYING
            PlayerState.PAUSED -> PlaybackState.STATE_PAUSED
            PlayerState.IDLE -> PlaybackState.STATE_STOPPED
            else -> PlaybackState.STATE_BUFFERING
        }
        val position = if (now.loading) 0L else ((now.status.media?.positionNow() ?: 0.0) * 1000).toLong()
        return PlaybackState.Builder().setActions(actions)
            .setState(state, position, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            // Android 13 and later draw the buttons from here instead of the notification's actions.
            .addCustomAction(PlaybackState.CustomAction.Builder(ACTION_STOP, "Stop", android.R.drawable.ic_menu_close_clear_cancel).build())
            .build()
    }

    private fun notification(now: Now): Notification {
        val paused = now.state == PlayerState.PAUSED
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_cat)
            .setContentTitle(now.title)
            .setContentText(now.detail)
            .setSubText(cast.device.value?.name)
            .setLargeIcon(artwork?.takeIf { it.first == now.image }?.second)
            .setContentIntent(openApp())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior()
            .addAction(action(if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause, if (paused) "Play" else "Pause", ACTION_TOGGLE))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Stop", ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    /** Android 12 and later otherwise wait ten seconds before showing it. */
    private fun Notification.Builder.setForegroundServiceBehavior() = apply {
        if (android.os.Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }

    private fun action(icon: Int, label: String, action: String) = Notification.Action.Builder(
        Icon.createWithResource(this, icon), label,
        PendingIntent.getForegroundService(this, 0, Intent(this, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private companion object {
        const val CHANNEL = "playback"
        const val NOTIFICATION = 1
        const val VOLUME_STEPS = 20
        const val ACTION_TOGGLE = "dev.minusone.catcast.TOGGLE"
        const val ACTION_STOP = "dev.minusone.catcast.STOP"
    }
}
