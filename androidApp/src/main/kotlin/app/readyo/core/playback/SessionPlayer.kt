package app.readyo.core.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.readyo.core.playback.cast.CastQueue

/**
 * System Stop ends listening; Pause remains resumable. While casting, queues are sent to the device
 * in windows and [castQueue] keeps the rest.
 */
@OptIn(UnstableApi::class)
internal class SessionPlayer(
    player: Player,
    private val castQueue: CastQueue<MediaItem>,
    private val onQueueChanged: () -> Unit,
) : ForwardingPlayer(player) {
    override fun stop() {
        super.stop()
        super.clearMediaItems()
        castQueue.clear()
        onQueueChanged()
    }

    override fun clearMediaItems() {
        super.clearMediaItems()
        castQueue.clear()
        onQueueChanged()
    }

    override fun setMediaItems(mediaItems: List<MediaItem>) = setMediaItems(mediaItems, true)

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
        if (isCasting && resetPosition) setMediaItems(mediaItems, 0, C.TIME_UNSET)
        else super.setMediaItems(mediaItems, resetPosition)
    }

    override fun setMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ) {
        if (isCasting) {
            val (window, index) = castQueue.load(mediaItems, startIndex)
            super.setMediaItems(window, index, startPositionMs)
            onQueueChanged()
        } else super.setMediaItems(mediaItems, startIndex, startPositionMs)
    }
}

internal val Player.isCasting: Boolean
    get() = deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
