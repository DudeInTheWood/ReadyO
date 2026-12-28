package app.readyo.core.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.readyo.MainActivity
import app.readyo.core.model.AudioItem
import app.readyo.feature.radio.data.RecentStationStore
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var listeningTracker: ListeningTracker? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var usbDac: UsbDacMonitor

    override fun onCreate() {
        super.onCreate()
        // Do not retain foreground-service status for a paused player.
        setForegroundServiceTimeoutMs(0)
        usbDac = UsbDacMonitor.get(this)
        val player =
            ExoPlayer.Builder(this, UsbRenderersFactory(this, usbDac)).build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                setHandleAudioBecomingNoisy(true)
            }
        followUsbDac(player)
        val sessionPlayer = SessionPlayer(player)
        listeningTracker = ListeningTracker(this, player)
        val history = RecentStationStore(this)
        sessionPlayer.addListener(
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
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
                    if (player.mediaItemCount == 0 && player.playbackState == Player.STATE_IDLE) {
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

    /** Reopens the audio output when a DAC arrives, leaves, or direct output is switched. */
    private fun followUsbDac(player: ExoPlayer) {
        player.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onAudioInputFormatChanged(
                    eventTime: AnalyticsListener.EventTime,
                    format: Format,
                    decoderReuseEvaluation: DecoderReuseEvaluation?,
                ) {
                    usbDac.sourceBits =
                        when (format.pcmEncoding) {
                            C.ENCODING_PCM_8BIT -> 8
                            C.ENCODING_PCM_16BIT,
                            C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
                            C.ENCODING_PCM_24BIT,
                            C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                            C.ENCODING_PCM_32BIT,
                            C.ENCODING_PCM_32BIT_BIG_ENDIAN,
                            C.ENCODING_PCM_FLOAT -> 32
                            else -> null
                        }
                }
            }
        )
        scope.launch {
            var previous = usbDac.dac.value.activeDeviceId
            usbDac.dac
                .map { it.activeDeviceId to it.device }
                .distinctUntilChanged()
                .drop(1)
                .collect { (active, device) ->
                    if (active == previous) return@collect
                    // An unplugged DAC must not continue out loud on the phone's speaker.
                    if (previous != null && device == null) player.pause()
                    previous = active
                    if (player.playbackState != Player.STATE_IDLE) {
                        // Keeps the queue and position while the decoder and output are rebuilt.
                        player.stop()
                        player.prepare()
                    }
                }
        }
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
        scope.cancel()
        usbDac.clearMixer()
        super.onDestroy()
    }

    companion object {
        private val STOP_SESSION = SessionCommand("app.readyo.STOP_AND_DISMISS", Bundle.EMPTY)
    }
}
