package app.readyo.core.playback.cast

import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.*

class LocalMediaServerTest {
    private val song = ByteArray(200_000) { (it % 251).toByte() }
    private var closed = 0
    private val server = LocalMediaServer { source ->
        if (source != "song") null
        else {
            val stream = song.inputStream()
            ServedFile(
                song.size.toLong(),
                openAt = { stream.also { s -> s.skip(it) } },
                onClose = { closed++ },
            )
        }
    }

    @AfterTest fun tearDown() = server.close()

    private fun request(url: String, method: String = "GET", range: String? = null) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            range?.let { setRequestProperty("Range", it) }
        }

    private fun url(source: String = "song"): String {
        val (port, path) = server.publish(source, "audio/mpeg")
        return "http://127.0.0.1:$port$path"
    }

    @Test
    fun servesWholeFileWithTypeAndCors() {
        val response = request(url())
        assertEquals(200, response.responseCode)
        assertEquals("audio/mpeg", response.contentType)
        assertEquals("*", response.getHeaderField("Access-Control-Allow-Origin"))
        assertContentEquals(song, response.inputStream.readBytes())
    }

    @Test
    fun seeksWithByteRanges() {
        val response = request(url(), range = "bytes=150000-150099")
        assertEquals(206, response.responseCode)
        assertEquals("bytes 150000-150099/200000", response.getHeaderField("Content-Range"))
        assertContentEquals(song.copyOfRange(150_000, 150_100), response.inputStream.readBytes())
        val rest = request(url(), range = "bytes=199000-")
        assertContentEquals(song.copyOfRange(199_000, 200_000), rest.inputStream.readBytes())
        assertEquals(416, request(url(), range = "bytes=200000-").responseCode)
    }

    @Test
    fun headDescribesTheFileWithoutSendingIt() {
        val response = request(url(), method = "HEAD")
        assertEquals(200, response.responseCode)
        assertEquals(200_000, response.contentLength)
    }

    @Test
    fun onlyPublishedPathsAreReachable() {
        val published = url()
        val root = published.substringBeforeLast('/')
        assertEquals(404, request("$root/").responseCode)
        assertEquals(404, request("$root/song").responseCode)
        assertEquals(404, request(url("missing")).responseCode)
        assertEquals(405, request(published, method = "DELETE").responseCode)
        assertEquals(published, url())
    }

    @Test
    fun closingStopsServingAndReopeningUsesNewPaths() {
        val old = url()
        server.close()
        assertFailsWith<ConnectException> { request(old).responseCode }
        val new = url()
        assertNotEquals(old.substringAfterLast('/'), new.substringAfterLast('/'))
        assertEquals(200, request(new).responseCode)
    }

    @Test
    fun parsesRanges() {
        assertEquals(RequestedRange.Whole, parseRange(null, 100))
        assertEquals(RequestedRange.Whole, parseRange("bytes=0-1,5-6", 100))
        assertEquals(RequestedRange.Part(90, 99), parseRange("bytes=-10", 100))
        assertEquals(RequestedRange.Part(5, 99), parseRange("bytes=5-500", 100))
        assertEquals(RequestedRange.Invalid, parseRange("bytes=9-5", 100))
        assertEquals(RequestedRange.Invalid, parseRange("bytes=0-", 0))
    }
}
