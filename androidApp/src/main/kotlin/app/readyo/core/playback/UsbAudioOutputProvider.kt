package app.readyo.core.playback

import android.content.Context
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer

/** Renderers whose audio output can bypass Android's mixer on a USB DAC. */
@OptIn(UnstableApi::class)
internal class UsbRenderersFactory(context: Context, private val monitor: UsbDacMonitor) :
    DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink =
        DefaultAudioSink.Builder(context)
            // Media3 otherwise reduces 24-bit audio to 16-bit before it reaches the output.
            .setEnableFloatOutput(true)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioOutputProvider(
                UsbAudioOutputProvider(
                    AudioTrackAudioOutputProvider.Builder(context).build(),
                    monitor,
                )
            )
            .build()
}

/**
 * Opens tracks on the DAC in its own format when the listener has enabled it, and uses Android's
 * normal output for everything else.
 *
 * Media3 keeps handling float samples. Conversion to the DAC's integer format happens in
 * [UsbAudioOutput], after all of Media3's own processing and frame accounting.
 */
@OptIn(UnstableApi::class)
internal class UsbAudioOutputProvider(
    delegate: AudioOutputProvider,
    private val monitor: UsbDacMonitor,
) : ForwardingAudioOutputProvider(delegate) {

    override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport {
        val format = formatConfig.format
        val asksForFloat =
            format.sampleMimeType == MimeTypes.AUDIO_RAW &&
                format.pcmEncoding == C.ENCODING_PCM_FLOAT
        // Decoders are asked for float only when a DAC will receive the extra bits.
        return super.getFormatSupport(
            if (asksForFloat && monitor.dac.value.activeDeviceId == null)
                formatConfig.buildUpon().setEnableHighResolutionPcmOutput(false).build()
            else formatConfig
        )
    }

    override fun getAudioOutput(config: OutputConfig): AudioOutput {
        if (Build.VERSION.SDK_INT >= 34)
            openOnDac(config)?.let {
                return it
            }
        monitor.route.value = null
        return super.getAudioOutput(config)
    }

    @RequiresApi(34)
    private fun openOnDac(config: OutputConfig): AudioOutput? {
        val dac = monitor.dac.value
        val device = dac.device
        if (dac.activeDeviceId == null || device == null) return null
        val inputBits =
            when (config.encoding) {
                C.ENCODING_PCM_16BIT -> 16
                C.ENCODING_PCM_FLOAT -> 24
                else -> return null
            }
        val options = runCatching { monitor.mixerOptions(device) }.getOrDefault(emptyList())
        val choice =
            chooseMixer(
                options.map { it.first },
                config.sampleRate,
                config.channelMask,
                inputBits,
            )
        val mixer = options.firstOrNull { it.first == choice }?.second
        if (choice == null || mixer == null || !monitor.applyMixer(device, mixer)) {
            monitor.clearMixer()
            return null
        }
        return try {
            val encoding =
                when {
                    !choice.bitPerfect -> config.encoding
                    choice.bits == 16 -> C.ENCODING_PCM_16BIT
                    choice.bits == 24 -> C.ENCODING_PCM_24BIT
                    else -> C.ENCODING_PCM_32BIT
                }
            val output = super.getAudioOutput(config.withEncoding(encoding))
            UsbAudioOutput(
                output,
                (output as? AudioTrackAudioOutput)?.audioTrack,
                device.id,
                UsbRoute(config.sampleRate, inputBits, choice.bits, unmixed = choice.bitPerfect),
                inputIsFloat = config.encoding == C.ENCODING_PCM_FLOAT,
                outputBits = if (encoding == config.encoding) null else choice.bits,
                channels = Integer.bitCount(config.channelMask),
                monitor,
            )
        } catch (_: AudioOutputProvider.InitializationException) {
            // The phone advertised a format it could not open. Keep the music playing.
            monitor.clearMixer()
            null
        }
    }

    private fun OutputConfig.withEncoding(target: Int): OutputConfig {
        if (target == encoding) return this
        val channels = Integer.bitCount(channelMask)
        val frames = bufferSize / Util.getPcmFrameSize(encoding, channels)
        val size =
            maxOf(
                frames * Util.getPcmFrameSize(target, channels),
                AudioTrack.getMinBufferSize(sampleRate, channelMask, target),
            )
        return buildUpon().setEncoding(target).setBufferSize(size).build()
    }
}

/** Converts samples to the DAC's integer format and reports where Android really routed them. */
@OptIn(UnstableApi::class)
private class UsbAudioOutput(
    private val output: AudioOutput,
    private val audioTrack: AudioTrack?,
    private val deviceId: Int,
    private val route: UsbRoute,
    private val inputIsFloat: Boolean,
    /** Null when samples already have the output's format. */
    private val outputBits: Int?,
    private val channels: Int,
    private val monitor: UsbDacMonitor,
) : AudioOutput by output {
    private var converted: ByteBuffer = ByteBuffer.allocateDirect(0)
    private var inputStart = 0
    private var routeKnown = false
    private val routingListener = AudioRouting.OnRoutingChangedListener { updateRoute() }

    init {
        monitor.route.value = route
        audioTrack?.addOnRoutingChangedListener(
            routingListener,
            Handler(Looper.getMainLooper()),
        )
    }

    // Kotlin delegation skips Java default methods.
    override fun setPlayerId(playerId: PlayerId) = output.setPlayerId(playerId)

    override fun write(
        buffer: ByteBuffer,
        encodedAccessUnitCount: Int,
        presentationTimeUs: Long,
    ): Boolean {
        if (!routeKnown) updateRoute()
        val bits =
            outputBits ?: return output.write(buffer, encodedAccessUnitCount, presentationTimeUs)
        // The same input buffer comes back until it is fully written, so convert it only once.
        if (!converted.hasRemaining()) {
            inputStart = buffer.position()
            converted = convertPcm(buffer, inputIsFloat, bits, converted)
        }
        val handled = output.write(converted, encodedAccessUnitCount, presentationTimeUs)
        val frames = converted.position() / (channels * bits / 8)
        buffer.position(inputStart + frames * channels * (if (inputIsFloat) 4 else 2))
        return handled
    }

    override fun flush() {
        converted.position(converted.limit())
        output.flush()
    }

    override fun release() {
        audioTrack?.removeOnRoutingChangedListener(routingListener)
        output.release()
    }

    private fun updateRoute() {
        val routed = audioTrack?.routedDevice ?: return
        routeKnown = true
        monitor.route.value = route.copy(confirmed = routed.id == deviceId)
    }
}

/**
 * Returns [input] as little-endian integer PCM without consuming it. Reuses [scratch] when it is
 * large enough.
 */
internal fun convertPcm(
    input: ByteBuffer,
    inputIsFloat: Boolean,
    outputBits: Int,
    scratch: ByteBuffer,
): ByteBuffer {
    val inputBytes = if (inputIsFloat) 4 else 2
    val size = input.remaining() / inputBytes * (outputBits / 8)
    val result = if (scratch.capacity() >= size) scratch else ByteBuffer.allocateDirect(size)
    result.clear()
    val source = input.duplicate().order(input.order())
    while (source.remaining() >= inputBytes) {
        val sample =
            if (inputIsFloat) floatToPcm(source.getFloat(), outputBits)
            else source.getShort().toInt() shl (outputBits - 16)
        for (shift in 0 until outputBits step 8) result.put((sample shr shift).toByte())
    }
    result.flip()
    return result
}
