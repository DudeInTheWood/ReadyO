package app.readyo.core.playback

/** What the connected USB DAC and this version of Android allow. */
enum class UsbSupport {
    NeedsNewerAndroid,
    Unsupported,
    RateMatching,
    BitPerfect,
}

/** How decoded audio currently reaches the hardware. */
enum class OutputPath {
    /** Android's shared mixer at whatever rate it chose. */
    System,
    /** Android's mixer, running at the track's own sample rate. */
    RateMatched,
    /** Unmixed, but the track holds more bits than the path can carry. */
    Direct,
    /** Unmixed, with every bit of the decoded track preserved. */
    BitPerfect,
}

data class UsbOutputState(
    val dacName: String,
    val support: UsbSupport,
    val enabled: Boolean = false,
    val path: OutputPath = OutputPath.System,
    val sampleRate: Int = 0,
    val bits: Int = 0,
)

/** One mixer configuration offered by a DAC. [index] points into the platform's own list. */
data class MixerOption(
    val index: Int,
    val sampleRate: Int,
    val channelMask: Int,
    val bits: Int,
    val isFloat: Boolean,
    val bitPerfect: Boolean,
)

/**
 * Prefers an unmixed output that holds every input bit, then any unmixed output, then a mixer
 * running at the track's rate. Returns null when the DAC offers nothing at that rate.
 */
fun chooseMixer(
    options: List<MixerOption>,
    sampleRate: Int,
    channelMask: Int,
    inputBits: Int,
): MixerOption? {
    val sameRate = options.filter { it.sampleRate == sampleRate }
    val unmixed = sameRate.filter { it.bitPerfect && !it.isFloat && it.channelMask == channelMask }
    return unmixed.filter { it.bits >= inputBits }.minByOrNull { it.bits }
        ?: unmixed.maxByOrNull { it.bits }
        ?: sameRate
            .filter { !it.bitPerfect }
            .maxWithOrNull(compareBy({ it.channelMask == channelMask }, { it.bits }))
}

/** [sourceBits] is null for lossy formats, which have no original bit depth to preserve. */
fun unmixedPath(sourceBits: Int?, inputBits: Int, outputBits: Int): OutputPath =
    if (sourceBits == null || sourceBits <= minOf(inputBits, outputBits)) OutputPath.BitPerfect
    else OutputPath.Direct

/**
 * Converts a normalized sample to a signed integer. Exact for 16-bit and 24-bit sources because a
 * 32-bit float has 24 significant bits.
 */
fun floatToPcm(sample: Float, bits: Int): Int {
    if (sample.isNaN()) return 0
    val scale = 1L shl (bits - 1)
    // Exact sources land on whole numbers; rounding only affects lossy ones.
    val scaled = kotlin.math.floor(sample.toDouble() * scale + 0.5)
    return scaled.coerceIn(-scale.toDouble(), (scale - 1).toDouble()).toInt()
}
