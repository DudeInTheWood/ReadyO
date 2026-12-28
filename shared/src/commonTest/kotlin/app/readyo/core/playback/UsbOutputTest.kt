package app.readyo.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val STEREO = 12

class UsbOutputTest {
    private fun option(index: Int, rate: Int, bits: Int, bitPerfect: Boolean, mask: Int = STEREO) =
        MixerOption(index, rate, mask, bits, isFloat = false, bitPerfect)

    @Test
    fun picksSmallestUnmixedFormatThatHoldsTheTrack() {
        val options =
            listOf(
                option(0, 96_000, 32, true),
                option(1, 96_000, 24, true),
                option(2, 96_000, 16, true),
                option(3, 48_000, 24, true),
            )
        assertEquals(1, chooseMixer(options, 96_000, STEREO, 24)?.index)
        assertEquals(2, chooseMixer(options, 96_000, STEREO, 16)?.index)
        assertNull(chooseMixer(options, 192_000, STEREO, 24))
    }

    @Test
    fun fallsBackToMatchedRateWhenUnmixedOutputIsMissing() {
        val options = listOf(option(0, 44_100, 16, false), option(1, 44_100, 24, false))
        assertEquals(1, chooseMixer(options, 44_100, STEREO, 16)?.index)
        val wrongChannels = listOf(option(0, 44_100, 24, true), option(1, 44_100, 24, false))
        assertEquals(1, chooseMixer(wrongChannels, 44_100, 4, 16)?.index)
    }

    @Test
    fun reportsBitPerfectOnlyWhenEveryBitSurvives() {
        assertEquals(OutputPath.BitPerfect, unmixedPath(24, 24, 32))
        assertEquals(OutputPath.BitPerfect, unmixedPath(16, 16, 24))
        assertEquals(OutputPath.BitPerfect, unmixedPath(null, 24, 24))
        assertEquals(OutputPath.Direct, unmixedPath(24, 16, 24)) // decoder ignored hi-res request
        assertEquals(OutputPath.Direct, unmixedPath(24, 24, 16))
        assertEquals(OutputPath.Direct, unmixedPath(32, 24, 32))
    }

    @Test
    fun floatConversionRestoresEvery24BitSample() {
        for (sample in -8_388_608..8_388_607) {
            // Same scaling as Media3's integer-to-float processor.
            val float = ((1.0 / 0x7FFFFFFF) * (sample shl 8)).toFloat()
            if (floatToPcm(float, 24) != sample) assertEquals(sample, floatToPcm(float, 24))
        }
        assertEquals(8_388_607, floatToPcm(1.5f, 24))
        assertEquals(-32_768, floatToPcm(-2f, 16))
        assertEquals(Int.MAX_VALUE, floatToPcm(1f, 32))
        assertEquals(0, floatToPcm(Float.NaN, 24))
    }
}
