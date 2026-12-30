package app.readyo.core.playback.cast

import kotlin.test.*

class CastQueueTest {
    @Test
    fun longQueueIsSentInWindowsUntilEveryItemWasSent() {
        val all = (0 until 500).toList()
        val queue = CastQueue<Int>()
        val (window, start) = queue.load(all, 100)
        assertEquals(100, window[start])
        assertTrue(window.size <= CastQueue.BEFORE + CastQueue.AFTER)
        val device = window.toMutableList()
        for (index in start until all.size) {
            if (index >= device.size) break
            assertEquals(all.indexOf(device[index]), queue.indexOf(index))
            device += queue.extend(device.size, index)
        }
        assertEquals(all.drop(90), device)
        assertEquals(all, queue.items)
    }

    @Test
    fun waitsForTheDeviceBeforeSendingMore() {
        val queue = CastQueue<Int>()
        val (window, _) = queue.load((0 until 100).toList(), 0)
        assertTrue(queue.extend(0, 0).isEmpty())
        assertTrue(queue.extend(window.size, 0).isEmpty())
        assertTrue(queue.extend(window.size, window.lastIndex).isNotEmpty())
        // Already sent, but the device still reports the old window.
        assertTrue(queue.extend(window.size, window.lastIndex).isEmpty())
    }

    @Test
    fun shortQueueStartsAtTheChosenItem() {
        val queue = CastQueue<Int>()
        assertEquals(listOf(1, 2, 3) to 2, queue.load(listOf(1, 2, 3), 2))
        assertTrue(queue.extend(3, 2).isEmpty())
        queue.clear()
        assertTrue(queue.items.isEmpty())
    }
}
