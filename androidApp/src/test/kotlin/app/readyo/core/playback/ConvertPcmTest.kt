package app.readyo.core.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ConvertPcmTest {
    private fun ByteBuffer.bytes() = ByteArray(remaining()).also { duplicate().get(it) }

    @Test
    fun packsFloatAs24BitLittleEndianWithoutConsumingInput() {
        val input = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder())
        input.putFloat(0x123456 / 8_388_608f).putFloat(-1f).putFloat(1f).flip()
        val output = convertPcm(input, true, 24, ByteBuffer.allocateDirect(0))
        assertArrayEquals(
            byteArrayOf(0x56, 0x34, 0x12, 0, 0, 0x80.toByte(), -1, -1, 0x7F),
            output.bytes(),
        )
        assertEquals(0, input.position())
    }

    @Test
    fun pads16BitInputAndReusesScratch() {
        val input = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        input.putShort(0x1234).putShort(-2).flip()
        val scratch = ByteBuffer.allocateDirect(64)
        val output = convertPcm(input, false, 24, scratch)
        assertSame(scratch, output)
        assertArrayEquals(byteArrayOf(0, 0x34, 0x12, 0, -2, -1), output.bytes())
    }
}
