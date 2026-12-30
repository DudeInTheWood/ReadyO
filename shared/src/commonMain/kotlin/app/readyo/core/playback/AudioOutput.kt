package app.readyo.core.playback

import kotlinx.coroutines.flow.StateFlow

enum class AudioOutputKind {
    Tv,
    Speaker,
}

data class AudioOutputDevice(val id: String, val name: String, val kind: AudioOutputKind)

/** Remote playback targets. The phone itself is the output whenever nothing is connected. */
data class AudioOutputState(
    val isSupported: Boolean = false,
    val devices: List<AudioOutputDevice> = emptyList(),
    val connected: AudioOutputDevice? = null,
    val connectingId: String? = null,
    val volume: Float? = null,
    val error: String? = null,
)

interface AudioOutputController {
    val state: StateFlow<AudioOutputState>

    /** Active discovery costs battery, so it only runs while the device list is open. */
    fun setDiscovering(active: Boolean)

    /** Null returns playback to this phone. */
    fun select(deviceId: String?)

    fun setVolume(volume: Float)
}
