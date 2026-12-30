package app.readyo.core.playback.cast

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.framework.CastContext
import java.io.FileInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Radio streams go to the device as they are; files on the phone go through [server]. */
@OptIn(UnstableApi::class)
internal class CastMediaItems(
    private val context: Context,
    private val server: LocalMediaServer,
    private val find: (mediaId: String) -> MediaItem?,
) : MediaItemConverter {
    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        val uri = checkNotNull(mediaItem.localConfiguration).uri
        val radio = mediaItem.mediaMetadata.extras?.getBoolean("radio") == true
        val type =
            if (radio) streamContentType(uri.toString())
            else castContentType(resolveType(uri), uri.lastPathSegment.orEmpty())
        val url =
            if (radio) uri.toString()
            else {
                val (port, path) = server.publish(uri.toString(), type)
                "http://${localAddress(castDeviceAddress())}:$port$path"
            }
        val metadata =
            MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                mediaItem.mediaMetadata.title?.let {
                    putString(MediaMetadata.KEY_TITLE, it.toString())
                }
                mediaItem.mediaMetadata.artist?.let {
                    putString(MediaMetadata.KEY_ARTIST, it.toString())
                }
            }
        return MediaQueueItem.Builder(
                MediaInfo.Builder(mediaItem.mediaId)
                    .setStreamType(
                        if (radio) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED
                    )
                    .setContentType(type)
                    .setContentUrl(url)
                    .setMetadata(metadata)
                    .build()
            )
            .build()
    }

    override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
        val media = mediaQueueItem.media ?: return MediaItem.EMPTY
        find(media.contentId)?.let {
            return it
        }
        // The app restarted during the session, so only what the device knows is left.
        return MediaItem.Builder()
            .setMediaId(media.contentId)
            .setUri(media.contentUrl)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(media.metadata?.getString(MediaMetadata.KEY_TITLE))
                    .setArtist(media.metadata?.getString(MediaMetadata.KEY_ARTIST))
                    .setExtras(
                        android.os.Bundle().apply {
                            putBoolean("radio", media.streamType == MediaInfo.STREAM_TYPE_LIVE)
                        }
                    )
                    .build()
            )
            .build()
    }

    private fun resolveType(uri: Uri): String? =
        if (uri.scheme == ContentResolver.SCHEME_CONTENT)
            runCatching { context.contentResolver.getType(uri) }.getOrNull()
        else
            MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(uri.lastPathSegment?.substringAfterLast('.', ""))

    private fun castDeviceAddress(): InetAddress? = runCatching {
        CastContext.getSharedInstance()?.sessionManager?.currentCastSession?.castDevice?.inetAddress
    }
        .getOrNull()

    companion object {
        fun open(context: Context, source: String): ServedFile? {
            val file =
                context.contentResolver.openAssetFileDescriptor(Uri.parse(source), "r")
                    ?: return null
            val stream = FileInputStream(file.fileDescriptor)
            val length =
                file.length.takeIf {
                    it >= 0 && runCatching { stream.channel.position() }.isSuccess
                }
            return ServedFile(
                length = length,
                openAt = { offset ->
                    if (length != null) stream.channel.position(file.startOffset + offset)
                    stream
                },
                onClose = {
                    stream.close()
                    file.close()
                },
            )
        }
    }
}

/** Android's names for some formats are not the ones Cast devices recognise. */
internal fun castContentType(type: String?, name: String): String =
    when (type?.lowercase()) {
        "audio/x-wav",
        "audio/wave",
        "audio/vnd.wave" -> "audio/wav"
        "audio/mp4a-latm",
        "audio/x-m4a",
        "audio/m4a",
        "video/mp4" -> "audio/mp4"
        "audio/x-flac" -> "audio/flac"
        "audio/aac-adts",
        "audio/x-aac" -> "audio/aac"
        "application/ogg",
        "audio/opus",
        "audio/x-ogg" -> "audio/ogg"
        "audio/mp3",
        "audio/x-mpeg" -> "audio/mpeg"
        null,
        "application/octet-stream",
        "audio/*" ->
            when (name.substringAfterLast('.', "").lowercase()) {
                "wav" -> "audio/wav"
                "m4a",
                "mp4" -> "audio/mp4"
                "flac" -> "audio/flac"
                "aac" -> "audio/aac"
                "ogg",
                "oga",
                "opus" -> "audio/ogg"
                "webm" -> "audio/webm"
                else -> "audio/mpeg"
            }
        else -> type
    }

/** Directory entries carry no reliable type; HLS is the one the receiver must be told about. */
internal fun streamContentType(url: String): String {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".m3u8") -> "application/x-mpegURL"
        path.endsWith(".aac") || path.endsWith(".aacp") -> "audio/aac"
        path.endsWith(".ogg") || path.endsWith(".opus") -> "audio/ogg"
        path.endsWith(".flac") -> "audio/flac"
        else -> "audio/mpeg"
    }
}

/** The phone's address on the network it shares with the Cast device. */
private fun localAddress(device: InetAddress?): String {
    val addresses = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
    }
        .getOrDefault(emptyList())
        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .flatMap { network ->
            network.interfaceAddresses
                .filter { it.address is Inet4Address }
                .map { Triple(network.name, it.address, it.networkPrefixLength.toInt()) }
        }
    val match =
        addresses.firstOrNull { (_, address, prefix) ->
            device != null && sameNetwork(address.address, device.address, prefix)
        }
            ?: addresses.firstOrNull { (name) -> name.startsWith("wlan") }
            ?: addresses.firstOrNull { (_, address) -> address.isSiteLocalAddress }
    return match?.second?.hostAddress ?: "127.0.0.1"
}

internal fun sameNetwork(first: ByteArray, second: ByteArray, prefix: Int): Boolean {
    if (first.size != second.size) return false
    return (0 until prefix.coerceIn(0, first.size * 8)).all { bit ->
        val mask = 0x80 shr (bit % 8)
        (first[bit / 8].toInt() and mask) == (second[bit / 8].toInt() and mask)
    }
}
