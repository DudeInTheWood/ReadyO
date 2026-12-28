package app.readyo.core.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The connected DAC and the listener's choice to use it directly. */
internal data class UsbDac(
    val device: AudioDeviceInfo?,
    val support: UsbSupport,
    val enabled: Boolean,
) {
    /** Identifies the output setup; playback restarts its audio output when this changes. */
    val activeDeviceId: Int?
        get() =
            device?.id?.takeIf {
                enabled && (support == UsbSupport.BitPerfect || support == UsbSupport.RateMatching)
            }
}

/** An output opened on the DAC. [confirmed] once Android reports audio is routed there. */
internal data class UsbRoute(
    val sampleRate: Int,
    val inputBits: Int,
    val outputBits: Int,
    val unmixed: Boolean,
    val confirmed: Boolean = false,
)

/**
 * Process-wide USB DAC state, shared by the playback service (which opens the output) and the
 * player adapter (which reports it).
 */
internal class UsbDacMonitor private constructor(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val preferences = context.getSharedPreferences("usb_output", Context.MODE_PRIVATE)
    private val mutableDac = MutableStateFlow(readDac())
    val dac = mutableDac.asStateFlow()

    /** Null while audio uses Android's normal output. */
    val route = MutableStateFlow<UsbRoute?>(null)

    /** Bit depth declared by the current track, or null when unknown or lossy. */
    @Volatile var sourceBits: Int? = null

    init {
        audioManager.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) =
                    refresh()

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) =
                    refresh()
            },
            Handler(Looper.getMainLooper()),
        )
    }

    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(ENABLED_KEY, enabled).apply()
        if (!enabled) clearMixer()
        refresh()
    }

    fun outputState(): UsbOutputState? {
        val current = dac.value
        val device = current.device ?: return null
        val active = route.value?.takeIf { it.confirmed }
        return UsbOutputState(
            dacName = device.productName?.toString().orEmpty().ifBlank { "USB DAC" },
            support = current.support,
            enabled = current.enabled,
            path =
                when {
                    active == null -> OutputPath.System
                    active.unmixed -> unmixedPath(sourceBits, active.inputBits, active.outputBits)
                    else -> OutputPath.RateMatched
                },
            sampleRate = active?.sampleRate ?: 0,
            bits = active?.outputBits ?: 0,
        )
    }

    @RequiresApi(34)
    fun mixerOptions(device: AudioDeviceInfo): List<Pair<MixerOption, AudioMixerAttributes>> =
        audioManager.getSupportedMixerAttributes(device).mapIndexedNotNull { index, mixer ->
            val bits =
                when (mixer.format.encoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> 16
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                    AudioFormat.ENCODING_PCM_32BIT,
                    AudioFormat.ENCODING_PCM_FLOAT -> 32
                    else -> return@mapIndexedNotNull null
                }
            MixerOption(
                index,
                mixer.format.sampleRate,
                mixer.format.channelMask,
                bits,
                isFloat = mixer.format.encoding == AudioFormat.ENCODING_PCM_FLOAT,
                bitPerfect = mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT,
            ) to mixer
        }

    @RequiresApi(34)
    fun applyMixer(device: AudioDeviceInfo, mixer: AudioMixerAttributes): Boolean = runCatching {
        audioManager.setPreferredMixerAttributes(mediaAttributes, device, mixer)
    }.getOrDefault(false)

    /** Hands the DAC back to Android so other apps can use it normally. */
    fun clearMixer() {
        route.value = null
        val device = dac.value.device ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { audioManager.clearPreferredMixerAttributes(mediaAttributes, device) }
        }
    }

    private fun refresh() {
        mutableDac.value = readDac()
    }

    private fun readDac(): UsbDac {
        val device =
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
        val support =
            when {
                Build.VERSION.SDK_INT < 34 -> UsbSupport.NeedsNewerAndroid
                device == null -> UsbSupport.Unsupported
                else -> {
                    val options = runCatching { mixerOptions(device) }.getOrDefault(emptyList())
                    when {
                        options.any { it.first.bitPerfect } -> UsbSupport.BitPerfect
                        options.isNotEmpty() -> UsbSupport.RateMatching
                        else -> UsbSupport.Unsupported
                    }
                }
            }
        return UsbDac(device, support, preferences.getBoolean(ENABLED_KEY, false))
    }

    companion object {
        private const val ENABLED_KEY = "direct_output"

        /** Must match the attributes PlaybackService gives ExoPlayer. */
        private val mediaAttributes: AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

        @Volatile private var instance: UsbDacMonitor? = null

        fun get(context: Context): UsbDacMonitor =
            instance
                ?: synchronized(this) {
                    instance ?: UsbDacMonitor(context.applicationContext).also { instance = it }
                }
    }
}
