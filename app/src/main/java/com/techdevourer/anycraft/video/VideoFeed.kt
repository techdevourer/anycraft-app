package com.techdevourer.anycraft.video

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Hands the newest JPEG picture from the USB thread to the drawing thread.
 * An older picture that was not drawn yet is dropped, so the video never lags behind.
 */
class VideoFeed {
    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()
    private var next: ByteArray? = null

    fun offer(jpeg: ByteArray) = lock.withLock {
        next = jpeg
        arrived.signalAll()
    }

    /** Waits up to [timeoutMs] for a picture that has not been taken yet. */
    fun take(timeoutMs: Long): ByteArray? = lock.withLock {
        if (next == null) arrived.awaitNanos(timeoutMs * 1_000_000)
        next.also { next = null }
    }

    fun clear() = lock.withLock { next = null }
}
