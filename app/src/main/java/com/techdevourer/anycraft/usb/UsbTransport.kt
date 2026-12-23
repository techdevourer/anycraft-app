package com.techdevourer.anycraft.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * USB link to the ESP32-C5's built-in USB Serial/JTAG port, which is a CDC-ACM serial device.
 *
 * DTR and RTS are never touched: on this chip those two lines are wired to reset and download mode,
 * so changing them could restart the controller while the craft is moving.
 */
class UsbTransport private constructor(
    private val connection: UsbDeviceConnection,
    private val claimed: List<UsbInterface>,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    private val onBytes: (ByteArray, Int) -> Unit,
    private val onClosed: (String?) -> Unit,
) : Transport {

    private val outbox = ArrayBlockingQueue<ByteArray>(OUTBOX_SIZE)

    @Volatile private var running = true
    private val closeLock = Any()
    private var closedReported = false

    private val reader = thread(start = false, name = "usb-read") { readLoop() }
    private val writer = thread(start = false, name = "usb-write") { writeLoop() }

    private fun start() {
        reader.priority = Thread.MAX_PRIORITY
        reader.start()
        writer.start()
    }

    override fun send(bytes: ByteArray): Boolean = running && outbox.offer(bytes)

    override fun close() = shutdown(null)

    /** Several reads stay queued so the phone keeps draining the port while a picture is handled. */
    private fun readLoop() {
        val requests = ArrayList<UsbRequest>(READ_REQUESTS)
        try {
            repeat(READ_REQUESTS) {
                val request = UsbRequest()
                if (!request.initialize(connection, epIn)) throw IOException("USB read setup failed")
                val buffer = ByteBuffer.allocateDirect(READ_SIZE)
                request.clientData = buffer
                requests += request
                enqueue(request, buffer)
            }
            val scratch = ByteArray(READ_SIZE)
            while (running) {
                val done = try {
                    connection.requestWait(WAIT_MS)
                } catch (_: TimeoutException) {
                    continue // nothing arrived; check whether we should stop
                } ?: throw IOException("USB read failed")
                val buffer = done.clientData as ByteBuffer
                val count = buffer.position()
                if (count > 0) {
                    buffer.flip()
                    buffer.get(scratch, 0, count)
                }
                buffer.clear()
                enqueue(done, buffer)
                if (count > 0) onBytes(scratch, count)
            }
        } catch (e: Exception) {
            if (running) shutdown(e.message ?: "USB read failed")
        } finally {
            // Only this thread closes the port, and only once the writer is out of it.
            running = false
            runCatching { writer.join(WRITE_TIMEOUT_MS * 2L) }
            requests.forEach { runCatching { it.cancel() } }
            requests.forEach { runCatching { it.close() } }
            runCatching { claimed.forEach(connection::releaseInterface) }
            runCatching { connection.close() }
        }
    }

    private fun enqueue(request: UsbRequest, buffer: ByteBuffer) {
        if (!request.queue(buffer)) throw IOException("USB read could not be queued")
    }

    private fun writeLoop() {
        var failures = 0
        while (running) {
            val bytes = outbox.poll(WAIT_MS, TimeUnit.MILLISECONDS) ?: continue
            var offset = 0
            while (running && offset < bytes.size) {
                val length = minOf(bytes.size - offset, WRITE_SIZE)
                val sent = connection.bulkTransfer(epOut, bytes, offset, length, WRITE_TIMEOUT_MS)
                if (sent > 0) {
                    offset += sent
                    failures = 0
                } else if (++failures >= MAX_WRITE_FAILURES) {
                    shutdown("The controller stopped answering")
                    return
                }
            }
        }
    }

    private fun shutdown(reason: String?) {
        synchronized(closeLock) {
            running = false
            if (closedReported) return
            closedReported = true
        }
        onClosed(reason)
    }

    companion object {
        const val VENDOR_ID = 0x303A
        const val PRODUCT_ID = 0x1001

        private const val READ_REQUESTS = 4
        private const val READ_SIZE = 16 * 1024
        private const val WAIT_MS = 200L
        private const val WRITE_SIZE = 4 * 1024
        private const val WRITE_TIMEOUT_MS = 500
        private const val MAX_WRITE_FAILURES = 6
        private const val OUTBOX_SIZE = 64

        fun isController(device: UsbDevice): Boolean =
            device.vendorId == VENDOR_ID && device.productId == PRODUCT_ID

        fun find(manager: UsbManager): UsbDevice? = manager.deviceList.values.firstOrNull(::isController)

        /** Opens the port. The caller must already hold USB permission for [device]. */
        fun open(
            manager: UsbManager,
            device: UsbDevice,
            onBytes: (ByteArray, Int) -> Unit,
            onClosed: (String?) -> Unit,
        ): UsbTransport {
            val interfaces = (0 until device.interfaceCount).map(device::getInterface)
            val data = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
                ?: throw IOException("This USB device has no serial port")
            val control = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM }
            val endpoints = (0 until data.endpointCount).map(data::getEndpoint)
                .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val epIn = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
            val epOut = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
            if (epIn == null || epOut == null) throw IOException("The serial port is incomplete")

            val connection = manager.openDevice(device) ?: throw IOException("Android refused the USB device")
            val claimed = listOfNotNull(control, data)
            if (!claimed.all { connection.claimInterface(it, true) }) {
                connection.close()
                throw IOException("Another app is using the controller")
            }
            return UsbTransport(connection, claimed, epIn, epOut, onBytes, onClosed).also { it.start() }
        }
    }
}
