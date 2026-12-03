package org.evdemon.texttunes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import java.util.concurrent.Executors

/** One playable item, kept as plain text plus its YouTube URL. */
data class Track(val url: String, val title: String, val artist: String, val durationSec: Long)

/**
 * Owns the player and the queue so music keeps going with the phone closed or the app
 * in the background. The activity binds to it for controls and status.
 */
class PlayerService : Service() {

    inner class LocalBinder : Binder() {
        val service: PlayerService get() = this@PlayerService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var loadToken = 0

    lateinit var player: ExoPlayer
        private set

    val queue = mutableListOf<Track>()
    var index = -1
        private set

    /** Short message for the now-playing line ("Loading…", errors). Empty when fine. */
    var status = ""
        private set

    /** Called on the main thread whenever anything visible changes. */
    var onChange: (() -> Unit)? = null

    val current: Track? get() = queue.getOrNull(index)

    override fun onCreate() {
        super.onCreate()
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) next() else changed()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateNotification()
                changed()
            }

            override fun onPlayerError(error: PlaybackException) {
                status = "Playback error: ${error.errorCodeName}"
                changed()
            }
        })
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        loadToken++
        worker.shutdownNow()
        player.release()
        super.onDestroy()
    }

    // ---- controls ----

    fun playQueue(tracks: List<Track>, start: Int) {
        queue.clear()
        queue.addAll(tracks)
        playIndex(start)
    }

    fun playIndex(i: Int) {
        if (i !in queue.indices) return
        index = i
        val token = ++loadToken
        val track = queue[i]
        player.stop()
        status = "Loading…"
        startForeground(NOTIFICATION_ID, buildNotification())
        changed()

        worker.execute {
            try {
                val source = AudioSource.build(track.url)
                main.post {
                    if (token != loadToken) return@post
                    status = ""
                    player.setMediaSource(source)
                    player.prepare()
                    player.play()
                    changed()
                }
            } catch (e: Exception) {
                main.post {
                    if (token != loadToken) return@post
                    status = "Couldn't load: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                    changed()
                }
            }
        }
    }

    fun togglePause() {
        if (current == null) return
        if (player.isPlaying) player.pause() else player.play()
    }

    fun next() {
        if (index + 1 in queue.indices) {
            playIndex(index + 1)
        } else {
            changed()
        }
    }

    fun previous() {
        // Like most players: restart the song unless we're near its start
        if (player.currentPosition > 5000 || index <= 0) {
            player.seekTo(0)
        } else {
            playIndex(index - 1)
        }
    }

    fun stopAll() {
        loadToken++
        player.stop()
        queue.clear()
        index = -1
        status = ""
        stopForeground(true)
        changed()
        stopSelf()
    }

    // ---- notification (text only) ----

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val t = current
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(t?.title ?: getString(R.string.app_name))
            .setContentText(t?.artist ?: "")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
    }

    private fun updateNotification() {
        if (current == null) return
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private fun changed() {
        onChange?.invoke()
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1
    }
}
