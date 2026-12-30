package app.readyo.core.playback.cast

import android.content.Context
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import app.readyo.core.playback.AudioOutputController
import app.readyo.core.playback.AudioOutputDevice
import app.readyo.core.playback.AudioOutputKind
import app.readyo.core.playback.AudioOutputState
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why the Cast device stopped with a queue still loaded. Media3 does not report this itself. */
internal enum class CastPlaybackEnd {
    Finished,
    Failed,
}

/**
 * Finds and connects Cast devices. Audio itself moves inside PlaybackService when a session starts
 * or ends. Without Google Play services the feature reports itself unsupported and stays hidden.
 */
internal class CastOutputs(context: Context) : AudioOutputController {
    private val castContext: CastContext? = runCatching {
        @Suppress("DEPRECATION") CastContext.getSharedInstance(context.applicationContext)
    }
        .getOrNull()
    private val router = castContext?.let {
        MediaRouter.getInstance(context.applicationContext)
    }
    private val selector =
        MediaRouteSelector.Builder()
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(ReadyOCastOptions.RECEIVER_ID)
            )
            .build()
    private val mutableState = MutableStateFlow(AudioOutputState(isSupported = castContext != null))
    override val state = mutableState.asStateFlow()

    var playbackEnd: CastPlaybackEnd? = null
        private set

    private var mediaClient: RemoteMediaClient? = null
    private var connectingId: String? = null
    private var error: String? = null

    private val routeCallback =
        object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = publish()

            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) =
                publish()

            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) =
                publish()

            override fun onRouteVolumeChanged(router: MediaRouter, route: MediaRouter.RouteInfo) =
                publish()
        }

    private val mediaCallback =
        object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() {
                val client = mediaClient ?: return
                playbackEnd =
                    if (client.playerState != MediaStatus.PLAYER_STATE_IDLE) null
                    else
                        when (client.idleReason) {
                            MediaStatus.IDLE_REASON_FINISHED -> CastPlaybackEnd.Finished
                            MediaStatus.IDLE_REASON_ERROR -> CastPlaybackEnd.Failed
                            else -> playbackEnd
                        }
            }
        }

    private val sessionListener =
        object : SessionManagerListener<CastSession> {
            override fun onSessionStarting(session: CastSession) = publish()

            override fun onSessionStarted(session: CastSession, sessionId: String) =
                connected(session)

            override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) =
                connected(session)

            override fun onSessionStartFailed(session: CastSession, errorCode: Int) {
                val name = session.castDevice?.friendlyName ?: "that device"
                error = "Couldn't connect to $name. Check that it's on and using the same Wi-Fi."
                disconnected()
            }

            override fun onSessionEnding(session: CastSession) = Unit

            // Switching devices ends one session on the way to the next.
            override fun onSessionEnded(session: CastSession, errorCode: Int) =
                disconnected(connectingId)

            override fun onSessionResuming(session: CastSession, sessionId: String) = Unit

            override fun onSessionResumeFailed(session: CastSession, errorCode: Int) =
                disconnected()

            override fun onSessionSuspended(session: CastSession, reason: Int) = disconnected()
        }

    init {
        castContext?.sessionManager?.run {
            addSessionManagerListener(sessionListener, CastSession::class.java)
            currentCastSession?.takeIf { it.isConnected }?.let(::connected)
        }
        router?.addCallback(selector, routeCallback, 0)
        publish()
    }

    private fun connected(session: CastSession) {
        connectingId = null
        error = null
        watch(session.remoteMediaClient)
        publish()
    }

    private fun disconnected(connecting: String? = null) {
        connectingId = connecting
        watch(null)
        publish()
    }

    private fun watch(client: RemoteMediaClient?) {
        mediaClient?.unregisterCallback(mediaCallback)
        mediaClient = client
        playbackEnd = null
        client?.registerCallback(mediaCallback)
    }

    /** A new queue was requested, so how the previous one ended no longer applies. */
    fun onLoadRequested() {
        playbackEnd = null
    }

    private fun routes(): List<MediaRouter.RouteInfo> =
        router
            ?.routes
            ?.filter { !it.isDefaultOrBluetooth && it.isEnabled && it.matchesSelector(selector) }
            .orEmpty()

    private fun publish() {
        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected }
        val routes = routes()
        val selected = routes.firstOrNull { it.isSelected }
        val connected =
            session?.castDevice?.let { device ->
                val route = routes.firstOrNull {
                    CastDevice.getFromBundle(it.extras)?.deviceId == device.deviceId
                }
                AudioOutputDevice(
                    route?.id ?: selected?.id ?: device.deviceId,
                    device.friendlyName,
                    device.kind,
                )
            }
        val devices =
            routes
                .map {
                    val kind = CastDevice.getFromBundle(it.extras)?.kind ?: AudioOutputKind.Speaker
                    AudioOutputDevice(it.id, it.name, kind)
                }
                .sortedBy { it.name.lowercase() }
        mutableState.value =
            AudioOutputState(
                isSupported = castContext != null,
                devices =
                    if (connected == null || devices.any { it.id == connected.id }) devices
                    else listOf(connected) + devices,
                connected = connected,
                connectingId = connectingId.takeIf { it != connected?.id },
                volume =
                    selected
                        ?.takeIf {
                            connected != null &&
                                it.volumeMax > 0 &&
                                it.volumeHandling == MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE
                        }
                        ?.let { it.volume.toFloat() / it.volumeMax },
                error = error,
            )
    }

    override fun setDiscovering(active: Boolean) {
        val flags =
            if (active)
                MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or
                    MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
            else 0
        if (active) error = null
        router?.run {
            removeCallback(routeCallback)
            addCallback(selector, routeCallback, flags)
        }
        publish()
    }

    override fun select(deviceId: String?) {
        error = null
        if (deviceId == null) {
            connectingId = null
            castContext?.sessionManager?.endCurrentSession(true)
            router?.unselect(MediaRouter.UNSELECT_REASON_STOPPED)
        } else {
            val route = routes().firstOrNull { it.id == deviceId }
            if (route == null) error = "That device is no longer available."
            else {
                connectingId = deviceId
                router?.selectRoute(route)
            }
        }
        publish()
    }

    override fun setVolume(volume: Float) {
        val route = routes().firstOrNull { it.isSelected } ?: return
        route.requestSetVolume((volume * route.volumeMax).roundToInt())
    }

    fun close() {
        watch(null)
        router?.removeCallback(routeCallback)
        castContext
            ?.sessionManager
            ?.removeSessionManagerListener(sessionListener, CastSession::class.java)
    }
}

private val CastDevice.kind: AudioOutputKind
    get() =
        if (hasCapability(CastDevice.CAPABILITY_VIDEO_OUT)) AudioOutputKind.Tv
        else AudioOutputKind.Speaker
