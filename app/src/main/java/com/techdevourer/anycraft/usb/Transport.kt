package com.techdevourer.anycraft.usb

/** A two-way byte pipe to the controller. */
interface Transport {
    /** Queues bytes for sending. Returns false when the link is closed or badly backed up. */
    fun send(bytes: ByteArray): Boolean
    fun close()
}
