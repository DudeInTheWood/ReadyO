package app.readyo.core.playback.cast

import kotlin.test.*

class CastMediaItemsTest {
    @Test
    fun usesTypeNamesCastDevicesRecognise() {
        assertEquals("audio/wav", castContentType("audio/x-wav", "a.wav"))
        assertEquals("audio/mp4", castContentType("audio/mp4a-latm", "a.m4a"))
        assertEquals("audio/flac", castContentType(null, "Song.FLAC"))
        assertEquals("audio/mpeg", castContentType("audio/mpeg", "a"))
        assertEquals("audio/mpeg", castContentType(null, "no extension"))
    }

    @Test
    fun recognisesHlsStreams() {
        assertEquals("application/x-mpegURL", streamContentType("https://a.b/live.m3u8?x=1"))
        assertEquals("audio/aac", streamContentType("http://a.b/live.aac"))
        assertEquals("audio/mpeg", streamContentType("http://a.b:8000/stream"))
    }

    @Test
    fun matchesAddressesOnTheSameNetwork() {
        fun ip(vararg parts: Int) = ByteArray(4) { parts[it].toByte() }
        assertTrue(sameNetwork(ip(192, 168, 1, 20), ip(192, 168, 1, 200), 24))
        assertFalse(sameNetwork(ip(192, 168, 1, 20), ip(192, 168, 2, 20), 24))
        assertTrue(sameNetwork(ip(192, 168, 1, 20), ip(192, 168, 2, 20), 22))
    }
}
