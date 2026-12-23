package com.techdevourer.anycraft

import com.techdevourer.anycraft.proto.AckResult
import com.techdevourer.anycraft.proto.Channel
import com.techdevourer.anycraft.proto.ChannelSettings
import com.techdevourer.anycraft.proto.Checksums
import com.techdevourer.anycraft.proto.Cmd
import com.techdevourer.anycraft.proto.Compass
import com.techdevourer.anycraft.proto.ControllerSettings
import com.techdevourer.anycraft.proto.Frame
import com.techdevourer.anycraft.proto.FrameParser
import com.techdevourer.anycraft.proto.Frames
import com.techdevourer.anycraft.proto.Preset
import com.techdevourer.anycraft.proto.Protocol
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use
import com.techdevourer.anycraft.usb.Transport
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Plays the controller's part of USB_PROTOCOL.md, so the app can be tested without hardware. */
class FakeController : Transport {
    var proto = 2
    var mute = false
    var linked = true
    var recording = false
    var sd = 1
    var photos = 0
    var on5GHz = false
    var craftAgeMs = 40

    var gps = 4
    var latitude = 0.0
    var longitude = 0.0
    var fixAge10 = 65535
    var heading = -1
    var compass = Telemetry.COMPASS_NONE
    var directions = 0
    var compassResult = 0
    var calibrated = false
    var flipped = false
    var declination = 0
    var mount = 0

    val values = IntArray(12)
    var settings = defaults()
    var controller = ControllerSettings(0, 36, true, false, 1, 12, 20, 2, 5, 30, 2, false, false, false,
        listOf(100, 2048, 4000, 120, 2050, 3990))

    val received = ArrayList<Frame>()
    val inputs get() = received.filter { it.type == Protocol.INPUT }
    fun commands(cmd: Int) = received.filter { it.type == Protocol.CMD && it.payload[0].toInt() == cmd }

    private var seq = 0
    private val parser = FrameParser { frame ->
        received += frame
        if (!mute) answer(frame)
    }

    override fun send(bytes: ByteArray): Boolean {
        parser.feed(bytes)
        return true
    }

    override fun close() = Unit

    fun frame(type: Int, payload: ByteArray) = Frames.encode(type, seq++ and 0xFF, payload)

    private val outbox = ArrayDeque<ByteArray>()

    /** Queues a message; like on the real cable, it arrives later. */
    fun push(type: Int, payload: ByteArray) {
        outbox += frame(type, payload)
    }

    fun deliver(session: Session) {
        while (outbox.isNotEmpty()) outbox.removeFirst().let { session.onBytes(it, it.size) }
    }

    private fun ack(to: Frame, result: Int, cmd: Int = 0) =
        push(Protocol.ACK, byteArrayOf(to.type.toByte(), to.seq.toByte(), result.toByte(), cmd.toByte()))

    private fun answer(frame: Frame) {
        val p = frame.payload
        when (frame.type) {
            Protocol.HELLO -> {
                sendInfo()
                sendChannels()
                push(Protocol.CONTROLLER_SETTINGS, controller.encode())
                sendStatus()
                ack(frame, if (p[0].toInt() == proto) AckResult.OK else AckResult.BAD_VALUE)
            }
            Protocol.INPUT -> {
                val b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
                val mask = b.getShort(7).toInt()
                for (c in 0 until 12) if (mask and (1 shl c) != 0) values[c] = b.getShort(9 + 2 * c).toInt()
            }
            Protocol.SET_CHANNELS -> {
                settings = ChannelSettings.parse(byteArrayOf(0) + p)!!
                ack(frame, AckResult.OK)
                sendChannels()
            }
            Protocol.SET_CONTROLLER -> {
                controller = ControllerSettings.parse(p)!!
                ack(frame, AckResult.OK)
                push(Protocol.CONTROLLER_SETTINGS, controller.encode())
            }
            Protocol.CMD -> command(frame, p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt())
        }
    }

    private fun command(frame: Frame, cmd: Int, a: Int, b: Int, c: Int) {
        if (cmd in listOf(Cmd.REC, Cmd.PHOTO, Cmd.COMPASS) && !linked) return ack(frame, AckResult.NOT_LINKED, cmd)
        when (cmd) {
            Cmd.REC -> recording = a == 1
            Cmd.PHOTO -> photos++
            Cmd.SWITCH -> values[a] = b
            Cmd.COMPASS -> compass(a, (b and 0xFF) or (c shl 8))
            Cmd.PRESET -> {
                val uses = Preset.of(a).uses!!
                settings = settings.copy(preset = Preset.of(a), channels = settings.channels.mapIndexed { i, c ->
                    if (i < 8) c.copy(use = uses[i]) else c
                })
            }
        }
        ack(frame, AckResult.OK, cmd)
        if (cmd == Cmd.PRESET) sendChannels()
    }

    private fun compass(action: Int, value: Int) {
        when (action) {
            Compass.CALIBRATE -> { compass = Telemetry.COMPASS_CALIBRATING; directions = 0; compassResult = 0 }
            Compass.SAVE -> {
                compassResult = if (directions >= 10) 1 else 2
                if (compassResult == 1) calibrated = true
                compass = Telemetry.COMPASS_OK
            }
            Compass.CANCEL -> { compassResult = 3; compass = Telemetry.COMPASS_OK }
            Compass.NOSE_IS_NORTH -> { mount -= heading; heading = 0 }
            Compass.FLIP -> flipped = !flipped
            Compass.DECLINATION -> declination = value
            Compass.MOUNT -> mount = value
        }
    }

    fun sendChannels() = push(Protocol.CHANNEL_SETTINGS, byteArrayOf(1) + settings.encode())

    fun sendInfo() = push(Protocol.INFO, little(40) {
        put(proto.toByte()); put(12); put(11); put(9)
        putShort((1 shl 10).toShort())
        putShort(249); put(12); put(25); put(1)
        position(19)
        put("AnyCraftTX 2.0".toByteArray())
    })

    fun sendStatus() = push(Protocol.STATUS, statusPayload())

    fun statusPayload() = little(137) {
        put(((if (linked) 1 else 0) or 2 or (if (on5GHz) 0x20 else 0)).toByte())
        put(6); put(0); put(0); put(-58); put(10); put(19); put(1); put(51); put(0)
        putShort(250); putShort(-400); putShort(2300); putShort(1500)
        values.forEach { putShort(it.toShort()) }
        putShort(77); putShort(craftAgeMs.toShort())
        // craft telemetry
        put(0x20); put(1); putShort(9); put(0); put(1); put(1); put(20); put(12); put(20); put(0)
        put(49); put(55); put(6); put(1); put(sd.toByte()); put(if (recording) 1 else 0)
        putShort(83); putShort(2944); putShort(photos.toShort())
        repeat(12) { putShort((1500 + it).toShort()) }
        putInt(0); put(-63); put(50); put(12); put(1); putShort(76)
        put(gps.toByte()); put(9); put(12); put(5)
        putInt((latitude * 1e7).roundToInt()); putInt((longitude * 1e7).roundToInt())
        putShort(-12); putShort(250); putShort(900); putShort(fixAge10.toShort())
        putShort(heading.toShort()); put(compass.toByte()); put(2); put(directions.toByte()); put(compassResult.toByte())
        put(((if (calibrated) 1 else 0) or (if (flipped) 2 else 0)).toByte()); put(98)
        putShort(declination.toShort()); putShort(mount.toShort()); put(0); put(0)
    }

    /** The VIDEO messages of one picture. */
    fun pictureFrames(number: Int, jpeg: ByteArray): List<ByteArray> {
        val pieces = jpeg.toList().chunked(1400).map { it.toByteArray() }
        return pieces.mapIndexed { index, piece ->
            frame(Protocol.VIDEO, little(16 + piece.size) {
                putShort(number.toShort()); put(index.toByte()); put(pieces.size.toByte())
                putInt(jpeg.size); putInt(Checksums.crc32(jpeg).toInt()); putInt(index * 1400)
                put(piece)
            })
        }
    }

    companion object {
        fun little(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
            ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

        /** The controller's factory settings. */
        fun defaults(): ChannelSettings {
            val channels = List(12) { i ->
                val use = when (i) {
                    0 -> Use.LEFT
                    1 -> Use.RIGHT
                    in 2..7 -> Use.OFF
                    8 -> Use.TILT
                    9 -> Use.PAN
                    11 -> Use.HOLD
                    else -> Use.SWITCH
                }
                val name = when (i) {
                    8 -> "TILT"
                    9 -> "PAN"
                    10 -> "LIGHTS"
                    11 -> "HORN"
                    else -> "CH${i + 1}"
                }
                Channel(use, false, 0, 100, 100, if (i in 8..10) 1 else 0, 0, if (i in 8..9) 2 else 0, i >= 10, false, name)
            }
            return ChannelSettings(Preset.TANK_2, 100, 2, 60, 0, 700, 2, channels)
        }
    }
}
