package app.readyo.core.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlayerTransferState
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.readyo.MainActivity
import app.readyo.core.model.AudioItem
import app.readyo.core.playback.cast.CastLocks
import app.readyo.core.playback.cast.CastMediaItems
import app.readyo.core.playback.cast.CastQueue
import app.readyo.core.playback.cast.LocalMediaServer
import app.readyo.feature.radio.data.RecentStationStore
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var listeningTracker: ListeningTracker? = null
    private val castQueue = CastQueue<MediaItem>()
    private val mediaServer = LocalMediaServer { CastMediaItems.open(this, it) }
    private var castLocks: CastLocks? = null

    override fun onCreate() {
        super.onCreate()
        // Do not retain foreground-service status for a paused player.
        setForegroundServiceTimeoutMs(0)
        val player =
            ExoPlayer.Builder(this).build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                setHandleAudioBecomingNoisy(true)
            }
        val castItems =
            CastMediaItems(this, mediaServer) { id -> castQueue.items.find { it.mediaId == id } }
        val castPlayer =
            CastPlayer.Builder(this)
                .setLocalPlayer(player)
                .setRemotePlayer(
                    RemoteCastPlayer.Builder(this).setMediaItemConverter(castItems).build()
                )
                .setTransferCallback(::transferPlayback)
                .build()
        val sessionPlayer = SessionPlayer(castPlayer, castQueue, ::publishCastQueue)
        castLocks = CastLocks(this)
        listeningTracker = ListeningTracker(this, castPlayer)
        val history = RecentStationStore(this)
        sessionPlayer.addListener(
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    updateCasting(player)
                    if (
                        player.isPlaying &&
                            (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))
                    ) {
                        val item = player.currentMediaItem
                        val uri = item?.localConfiguration?.uri
                        if (
                            item != null &&
                                uri != null &&
                                item.mediaMetadata.extras?.getBoolean("radio") == true
                        ) {
                            history.record(
                                AudioItem(
                                    item.mediaId,
                                    item.mediaMetadata.title.toString(),
                                    item.mediaMetadata.artist?.toString().orEmpty(),
                                    uri.toString(),
                                    radio = true,
                                )
                            )
                        }
                    }
                    if (
                        player.mediaItemCount == 0 &&
                            player.playbackState == Player.STATE_IDLE &&
                            castQueue.items.isEmpty()
                    ) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        )
        val activity =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        session =
            MediaSession.Builder(this, sessionPlayer)
                .setSessionActivity(activity)
                .setCallback(
                    object : MediaSession.Callback {
                        override fun onConnect(
                            session: MediaSession,
                            controller: MediaSession.ControllerInfo,
                        ): MediaSession.ConnectionResult {
                            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                                .setAvailableSessionCommands(
                                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                                        .buildUpon()
                                        .add(STOP_SESSION)
                                        .build()
                                )
                                .build()
                        }

                        override fun onCustomCommand(
                            session: MediaSession,
                            controller: MediaSession.ControllerInfo,
                            customCommand: SessionCommand,
                            args: Bundle,
                        ): ListenableFuture<SessionResult> {
                            if (customCommand.customAction == STOP_SESSION.customAction) {
                                session.player.stop()
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                stopSelf()
                                return Futures.immediateFuture(
                                    SessionResult(SessionResult.RESULT_SUCCESS)
                                )
                            }
                            return super.onCustomCommand(session, controller, customCommand, args)
                        }
                    }
                )
                .build()
                .also { mediaSession ->
                    mediaSession.setMediaButtonPreferences(
                        listOf(
                            CommandButton.Builder(CommandButton.ICON_STOP)
                                .setDisplayName("Stop and dismiss")
                                .setSessionCommand(STOP_SESSION)
                                .build()
                        )
                    )
                }
    }

    /** Moves the whole queue, although the Cast device only ever holds part of it. */
    private fun transferPlayback(source: Player, target: Player) {
        val state = PlayerTransferState.fromPlayer(source)
        val radio = source.currentMediaItem?.mediaMetadata?.extras?.getBoolean("radio") == true
        val position = if (radio) C.TIME_UNSET else state.currentPosition
        val builder = state.buildUpon().setCurrentPosition(position)
        if (target is RemoteCastPlayer) {
            if (state.mediaItems.isNotEmpty()) {
                val (window, index) = castQueue.load(state.mediaItems, state.currentMediaItemIndex)
                builder.setMediaItems(window).setCurrentMediaItemIndex(index)
            }
        } else if (castQueue.items.isNotEmpty()) {
            val id = source.currentMediaItem?.mediaId
            val index =
                castQueue.items.indexOfFirst { it.mediaId == id }.takeIf { it >= 0 }
                    ?: castQueue.indexOf(state.currentMediaItemIndex)
            builder.setMediaItems(castQueue.items).setCurrentMediaItemIndex(index)
            castQueue.clear()
        }
        builder.build().setToPlayer(target)
        publishCastQueue()
    }

    /** Cast reports an empty playlist while it loads; this tells the app a queue is on its way. */
    private fun publishCastQueue() {
        session?.setSessionExtras(
            Bundle().apply { putBoolean(CAST_QUEUE_KEY, castQueue.items.isNotEmpty()) }
        )
    }

    private fun updateCasting(player: Player) {
        val casting = player.isCasting
        if (casting && player.mediaItemCount > 0) {
            castQueue
                .extend(player.mediaItemCount, player.currentMediaItemIndex)
                .takeIf { it.isNotEmpty() }
                ?.let(player::addMediaItems)
        }
        val servesFile =
            casting &&
                player.playWhenReady &&
                castQueue.items.firstOrNull()?.mediaMetadata?.extras?.getBoolean("radio") == false
        castLocks?.setHeld(servesFile)
        // Not tied to the player state: a transfer publishes its files before casting begins.
        if (castQueue.items.isEmpty()) mediaServer.close()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        if (
            intent?.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false) ==
                true
        ) {
            // Dismissal ends the session's content; closing the Activity does not.
            session?.player?.run {
                stop()
                clearMediaItems()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return result
    }

    override fun onDestroy() {
        listeningTracker?.close()
        listeningTracker = null
        session?.run {
            player.release()
            release()
        }
        session = null
        castLocks?.setHeld(false)
        castLocks = null
        mediaServer.close()
        super.onDestroy()
    }

    companion object {
        const val CAST_QUEUE_KEY = "app.readyo.CAST_QUEUE"
        private val STOP_SESSION = SessionCommand("app.readyo.STOP_AND_DISMISS", Bundle.EMPTY)
    }
}
