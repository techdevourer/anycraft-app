package com.techdevourer.anycraft.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Message types, sizes and numbers from USB_PROTOCOL.md, version 2. */
object Protocol {
    const val VERSION = 2
    const val CHANNELS = 12
    const val NAME_LENGTH = 8

    // controller -> app
    const val INFO = 0x01
    const val STATUS = 0x02
    const val VIDEO = 0x03
    const val AUDIO = 0x04
    const val CHANNEL_SETTINGS = 0x05
    const val CONTROLLER_SETTINGS = 0x06
    const val ACK = 0x07
    const val LOG = 0x08

    // app -> controller
    const val HELLO = 0x41
    const val INPUT = 0x42
    const val CMD = 0x43
    const val SET_CHANNELS = 0x44
    const val SET_CONTROLLER = 0x45
    const val GET = 0x46
}

object Cmd {
    const val REC = 1
    const val PHOTO = 2
    const val CAMERA_CENTER = 3
    const val ESC_CALIBRATION = 4
    const val JOYSTICK_CALIBRATION = 5
    const val DEFAULTS = 6
    const val PRESET = 7
    const val JOYSTICK_MODE = 8
    const val SWITCH = 9
    const val COMPASS = 10
}

/** What [Cmd.COMPASS] can do. The craft carries it out and stores the result. */
object Compass {
    const val CALIBRATE = 1
    const val SAVE = 2
    const val CANCEL = 3
    const val NOSE_IS_NORTH = 4
    const val FLIP = 5
    const val DECLINATION = 6
    const val MOUNT = 7
}

object AckResult {
    const val OK = 0
    const val CHANGED = 1
    const val BAD_LENGTH = 2
    const val BAD_VALUE = 3
    const val NOT_LINKED = 4
    const val UNKNOWN = 5
}

private fun reader(bytes: ByteArray, from: Int = 0): ByteBuffer =
    ByteBuffer.wrap(bytes, from, bytes.size - from).slice().order(ByteOrder.LITTLE_ENDIAN)

private fun writer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

private fun ByteBuffer.u8() = get().toInt() and 0xFF
private fun ByteBuffer.i8() = get().toInt()
private fun ByteBuffer.u16() = short.toInt() and 0xFFFF
private fun ByteBuffer.i16() = short.toInt()
private fun ByteBuffer.u32() = int.toLong() and 0xFFFFFFFFL
private fun ByteBuffer.skip(count: Int) { position(position() + count) }

private fun ByteBuffer.text(size: Int): String {
    val raw = ByteArray(size).also { get(it) }
    val length = raw.indexOf(0).let { if (it < 0) size else it }
    return String(raw, 0, length, Charsets.US_ASCII)
}

private fun ByteBuffer.putU8(value: Int) = put(value.toByte())
private fun ByteBuffer.putBool(value: Boolean) = put(if (value) 1.toByte() else 0.toByte())
private fun ByteBuffer.putU16(value: Int) = putShort(value.toShort())

/** Zero-padded text that always leaves at least one zero at the end. */
private fun ByteBuffer.putText(text: String, size: Int) {
    val raw = text.toByteArray(Charsets.US_ASCII)
    val length = minOf(raw.size, size - 1)
    put(raw, 0, length)
    repeat(size - length) { put(0) }
}

fun helloPayload(app: String): ByteArray = writer(21).apply {
    putU8(Protocol.VERSION)
    putText(app, 20)
}.array()

fun commandPayload(cmd: Int, a: Int = 0, b: Int = 0, c: Int = 0): ByteArray =
    byteArrayOf(cmd.toByte(), a.toByte(), b.toByte(), c.toByte())

/**
 * The 20-per-second message that also keeps the link alive.
 * [set] holds only the values the user is changing right now, by channel index.
 * The on-screen stick fields stay empty: driving is done with the real joystick.
 */
fun inputPayload(hold: Int, set: Map<Int, Int>): ByteArray = writer(9 + Protocol.CHANNELS * 2).apply {
    putU8(0)
    putU16(0)
    putU16(0)
    putU16(hold)
    putU16(set.keys.fold(0) { mask, channel -> mask or (1 shl channel) })
    for (channel in 0 until Protocol.CHANNELS) putU16(set[channel] ?: 0)
}.array()

data class Ack(val type: Int, val seq: Int, val result: Int, val cmd: Int) {
    companion object {
        fun parse(p: ByteArray): Ack? = if (p.size < 4) null else reader(p).run { Ack(u8(), u8(), u8(), u8()) }
    }
}

data class Info(
    val proto: Int,
    val channels: Int,
    val noEscMask: Int,
    val settingsSize: Int,
    val settingsVersion: Int,
    val controllerSettingsSize: Int,
    val controllerSettingsVersion: Int,
    val firmware: String,
) {
    fun canBeEsc(channel: Int) = noEscMask and (1 shl channel) == 0

    /** True when this app and the controller agree on every layout. */
    val compatible: Boolean
        get() = proto == Protocol.VERSION && channels == Protocol.CHANNELS &&
            settingsSize == ChannelSettings.SIZE && settingsVersion == ChannelSettings.VERSION &&
            controllerSettingsSize == ControllerSettings.SIZE &&
            controllerSettingsVersion == ControllerSettings.VERSION

    companion object {
        fun parse(p: ByteArray): Info? {
            if (p.isEmpty()) return null
            // A controller with another protocol version may use another layout, but the first byte stays.
            if (p.size < 40) return Info(p[0].toInt() and 0xFF, 0, 0, 0, 0, 0, 0, "")
            return reader(p).run {
                val proto = u8()
                val channels = u8()
                skip(2)
                val noEsc = u16()
                val size = u16()
                val version = u8()
                val ctlSize = u8()
                val ctlVersion = u8()
                skip(8)
                Info(proto, channels, noEsc, size, version, ctlSize, ctlVersion, text(21))
            }
        }
    }
}

/** What the craft last reported about itself. */
data class Telemetry(
    val hot: Boolean,
    val drive: Int,
    val camera: Int,
    val cameraFps: Int,
    val sentFps: Int,
    val chipC: Int,
    val cameraC: Int,
    val pictureSize: Int,
    val sd: Int,
    val recording: Boolean,
    val recordSeconds: Int,
    val sdFreeMb: Int,
    val photos: Int,
    val outputs: List<Int>,
    val rssi: Int,
    val controlRate: Int,
    val gps: Int,
    val satellites: Int,
    /** Rough accuracy of the position in metres, or null when the GPS does not say. */
    val accuracyM: Int?,
    /** The last fix. It is kept when the fix is lost, so look at [fixAgeMs] too. */
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Int,
    val speedKmh: Int,
    /** Age of the fix when the craft sent this, or null when there was none since it started. */
    val fixAgeMs: Long?,
    /** Where the nose points, 0..359, or null without a compass reading. */
    val heading: Int?,
    val compass: Int,
    val compassDirections: Int,
    val compassResult: Int,
    val compassCalibrated: Boolean,
    val compassFlipped: Boolean,
    val compassStrength: Int,
    /** Tenths of a degree, east positive. */
    val declination: Int,
    val compassMount: Int,
) {
    val hasFix: Boolean get() = gps >= GPS_2D

    companion object {
        const val SIZE = 91
        const val GPS_NONE = 0
        const val GPS_UNREADABLE = 1
        const val GPS_NO_FIX = 2
        const val GPS_2D = 3
        const val COMPASS_NONE = 0
        const val COMPASS_OK = 1
        const val COMPASS_CALIBRATING = 2
        const val COMPASS_SILENT = 3
        const val COMPASS_DIRECTIONS_NEEDED = 10
        const val SD_NONE = 0
        const val SD_OK = 1
        const val SD_FULL = 2
        const val SD_ERROR = 3
        const val CAMERA_WAITING = 0
        const val CAMERA_OK = 1
        const val CAMERA_FAILED = 2
        const val CAMERA_SILENT = 3

        fun parse(p: ByteArray, from: Int): Telemetry = reader(p, from).run {
            skip(4)
            val flags = u8()
            val drive = u8()
            val camera = u8()
            val cameraFps = u8()
            skip(1)
            val sentFps = u8()
            skip(1)
            val chipC = u8()
            val cameraC = u8()
            skip(1)
            val size = u8()
            val sd = u8()
            val rec = u8() != 0
            val recSec = u16()
            val free = u16() * 10
            val photos = u16()
            val outputs = List(Protocol.CHANNELS) { u16() }
            skip(4)
            val rssi = i8()
            val controlRate = u8()
            skip(4)
            val gps = u8()
            val satellites = u8()
            val hdop10 = u8()
            skip(1)
            val latitude = int / 1e7
            val longitude = int / 1e7
            val altitude = i16()
            val speedCms = u16()
            skip(2)
            val fixAge10 = u16()
            val heading = i16()
            val compass = u8()
            skip(1)
            val directions = u8()
            val result = u8()
            val compassFlags = u8()
            val strength = u8()
            val declination = i16()
            val mount = i16()
            Telemetry(
                hot = flags and 0x02 != 0, drive, camera, cameraFps, sentFps, chipC, cameraC, size,
                sd, rec, recSec, free, photos, outputs, rssi, controlRate,
                gps, satellites,
                accuracyM = if (hdop10 == 255) null else (hdop10 * 0.25).roundToInt(),
                latitude, longitude, altitude,
                speedKmh = (speedCms * 0.036).roundToInt(),
                fixAgeMs = if (fixAge10 == 65535) null else fixAge10 * 100L,
                heading = heading.takeIf { it in 0..359 },
                compass, directions, result,
                compassCalibrated = compassFlags and 0x01 != 0,
                compassFlipped = compassFlags and 0x02 != 0,
                strength, declination, mount,
            )
        }
    }
}

data class Status(
    val linked: Boolean,
    val synced: Boolean,
    val joystickCalibrating: Boolean,
    val joystickIgnored: Boolean,
    val on5GHz: Boolean,
    val radioChannel: Int,
    val aiming: Boolean,
    val escStep: Int,
    val rssi: Int,
    val telemetryRate: Int,
    val videoFps: Int,
    val videoLost: Int,
    val chipC: Int,
    val stickX: Int,
    val stickY: Int,
    val rawX: Int,
    val rawY: Int,
    val values: List<Int>,
    /** Age of [craft], or null when the craft was never heard. */
    val craftAgeMs: Long?,
    val craft: Telemetry,
) {
    /** The weaker of the two directions, or 0 when nothing is heard. */
    val signalDbm: Int get() = if (!linked) 0 else if (craft.rssi == 0) rssi else minOf(rssi, craft.rssi)

    companion object {
        const val SIZE = 46 + Telemetry.SIZE

        fun parse(p: ByteArray): Status? {
            if (p.size < SIZE) return null
            return reader(p).run {
                val flags = u8()
                val channel = u8()
                val mode = u8()
                val esc = u8()
                val rssi = i8()
                val rate = u8()
                val fps = u8()
                val lost = u8()
                val chip = u8()
                skip(1)
                val x = i16()
                val y = i16()
                val rawX = u16()
                val rawY = u16()
                val values = List(Protocol.CHANNELS) { i16() }
                skip(2)
                val craftAge = u16()
                Status(
                    linked = flags and 0x01 != 0,
                    synced = flags and 0x02 != 0,
                    joystickCalibrating = flags and 0x08 != 0,
                    joystickIgnored = flags and 0x10 != 0,
                    on5GHz = flags and 0x20 != 0,
                    channel, aiming = mode == 1, esc, rssi, rate, fps, lost, chip, x, y, rawX, rawY, values,
                    craftAgeMs = if (craftAge == 65535) null else craftAge.toLong(),
                    Telemetry.parse(p, SIZE - Telemetry.SIZE),
                )
            }
        }
    }
}

enum class Kind(val label: String) { OFF("OFF"), ESC("ESC"), SERVO("SERVO"), ON_OFF("ON / OFF") }

/** What moves a channel. The order is the number used on the wire. */
enum class Use(val label: String, val kind: Kind, val help: String) {
    OFF("OFF", Kind.OFF, "Not used"),
    LEFT("LEFT", Kind.ESC, "Left side motors of a tank or twin boat"),
    RIGHT("RIGHT", Kind.ESC, "Right side motors of a tank or twin boat"),
    THROTTLE("THROTTLE", Kind.ESC, "Stick forward and back"),
    STEER("STEER", Kind.SERVO, "Stick left and right"),
    REAR_STEER("REAR STEER", Kind.SERVO, "Stick left and right, reversed for rear wheels"),
    TILT("TILT", Kind.SERVO, "Camera up and down"),
    PAN("PAN", Kind.SERVO, "Camera left and right"),
    SLIDER("SLIDER", Kind.SERVO, "Its own slider on the drive screen"),
    SWITCH("SWITCH", Kind.ON_OFF, "Tap for on, tap again for off"),
    HOLD("HOLD", Kind.ON_OFF, "On only while the button is held");

    val aimed: Boolean get() = this == TILT || this == PAN || this == SLIDER

    companion object {
        fun of(number: Int) = entries.getOrElse(number) { OFF }
    }
}

enum class Preset(val label: String, val uses: List<Use>?) {
    TANK_2("TANK 2WD", tank(1)),
    TANK_4("TANK 4WD", tank(2)),
    TANK_6("TANK 6WD", tank(3)),
    TANK_8("TANK 8WD", tank(4)),
    CAR("CAR", drive(Use.STEER, Use.THROTTLE)),
    CAR_4WS("CAR 4WS", drive(Use.STEER, Use.THROTTLE, Use.REAR_STEER)),
    BOAT("BOAT", drive(Use.STEER, Use.THROTTLE)),
    TWIN_BOAT("TWIN BOAT", drive(Use.LEFT, Use.RIGHT, Use.STEER)),
    CUSTOM("CUSTOM", null);

    companion object {
        const val DRIVE_CHANNELS = 8
        fun of(number: Int) = entries.getOrElse(number) { CUSTOM }
    }
}

private fun drive(vararg uses: Use): List<Use> = List(8) { uses.getOrElse(it) { Use.OFF } }
private fun tank(pairs: Int): List<Use> =
    List(8) { if (it >= pairs * 2) Use.OFF else if (it % 2 == 0) Use.LEFT else Use.RIGHT }

data class Channel(
    val use: Use,
    val reverse: Boolean,
    val trimUs: Int,
    val travelUp: Int,
    val travelDown: Int,
    val failsafe: Int,
    val failsafeValue: Int,
    val speed: Int,
    val activeLow: Boolean,
    val forwardOnly: Boolean,
    val name: String,
) {
    companion object {
        const val SIZE = 20
        const val FAILSAFE_CENTER = 0
        const val FAILSAFE_HOLD = 1
        const val FAILSAFE_SET = 2
    }
}

data class ChannelSettings(
    val preset: Preset,
    val speedLimit: Int,
    val radioPower: Int,
    val turnMix: Int,
    val startUs: Int,
    val failsafeMs: Int,
    val micGain: Int,
    val channels: List<Channel>,
) {
    fun withChannel(index: Int, channel: Channel): ChannelSettings {
        val changed = copy(channels = channels.toMutableList().also { it[index] = channel })
        return changed.copy(preset = changed.matchingPreset())
    }

    /** The preset is only a label, so it becomes CUSTOM once the drive channels no longer match it. */
    private fun matchingPreset(): Preset {
        val uses = channels.take(Preset.DRIVE_CHANNELS).map { it.use }
        if (preset.uses == uses) return preset
        return Preset.entries.firstOrNull { it.uses == uses } ?: Preset.CUSTOM
    }

    fun encode(): ByteArray = writer(SIZE).apply {
        putU8(VERSION)
        putU8(preset.ordinal)
        putU8(speedLimit)
        putU8(radioPower)
        putU8(turnMix)
        putU8(startUs)
        putU16(failsafeMs)
        putU8(micGain)
        for (c in channels) {
            putU8(c.use.ordinal)
            putBool(c.reverse)
            putU16(c.trimUs)
            putU8(c.travelUp)
            putU8(c.travelDown)
            putU8(c.failsafe)
            putU8(c.failsafeValue)
            putU8(c.speed)
            putBool(c.activeLow)
            putBool(c.forwardOnly)
            putText(c.name, Protocol.NAME_LENGTH + 1)
        }
    }.array()

    companion object {
        const val VERSION = 12
        const val SIZE = 9 + Protocol.CHANNELS * Channel.SIZE

        /** Reads the CHANNELS message: one "synced" byte, then the settings. */
        fun parse(p: ByteArray): ChannelSettings? {
            if (p.size != SIZE + 1 || p[1].toInt() != VERSION) return null
            return reader(p, 2).run {
                ChannelSettings(
                    preset = Preset.of(u8()),
                    speedLimit = u8(),
                    radioPower = u8(),
                    turnMix = u8(),
                    startUs = u8(),
                    failsafeMs = u16(),
                    micGain = u8(),
                    channels = List(Protocol.CHANNELS) {
                        Channel(
                            use = Use.of(u8()),
                            reverse = u8() != 0,
                            trimUs = i16(),
                            travelUp = u8(),
                            travelDown = u8(),
                            failsafe = u8(),
                            failsafeValue = i8(),
                            speed = u8(),
                            activeLow = u8() != 0,
                            forwardOnly = u8() != 0,
                            name = text(Protocol.NAME_LENGTH + 1),
                        )
                    },
                )
            }
        }
    }
}

data class ControllerSettings(
    val band: Int,
    val channel5: Int,
    val videoOn: Boolean,
    val soundOn: Boolean,
    val videoSize: Int,
    val videoQuality: Int,
    val videoFps: Int,
    val recordSize: Int,
    val deadZone: Int,
    val expo: Int,
    val aimSpeed: Int,
    val swapAxes: Boolean,
    val reverseX: Boolean,
    val reverseY: Boolean,
    /** Joystick calibration: min, middle, max for X, then for Y. */
    val calibration: List<Int>,
) {
    fun encode(): ByteArray = writer(SIZE).apply {
        putU8(VERSION)
        putU8(band)
        putU8(channel5)
        putBool(videoOn)
        putBool(soundOn)
        putU8(videoSize)
        putU8(videoQuality)
        putU8(videoFps)
        putU8(recordSize)
        putU8(deadZone)
        putU8(expo)
        putU8(aimSpeed)
        putU8((if (swapAxes) 1 else 0) or (if (reverseX) 2 else 0) or (if (reverseY) 4 else 0))
        calibration.forEach(::putU16)
    }.array()

    companion object {
        const val VERSION = 1
        const val SIZE = 25
        const val BAND_2_4 = 0
        const val BAND_5 = 1
        const val BAND_AUTO = 2
        val CHANNELS_5GHZ = listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)

        fun parse(p: ByteArray): ControllerSettings? {
            if (p.size != SIZE || p[0].toInt() != VERSION) return null
            return reader(p, 1).run {
                val band = u8()
                val channel5 = u8()
                val video = u8() != 0
                val sound = u8() != 0
                val size = u8()
                val quality = u8()
                val fps = u8()
                val record = u8()
                val dead = u8()
                val expo = u8()
                val aim = u8()
                val flags = u8()
                ControllerSettings(
                    band, channel5, video, sound, size, quality, fps, record, dead, expo, aim,
                    swapAxes = flags and 1 != 0,
                    reverseX = flags and 2 != 0,
                    reverseY = flags and 4 != 0,
                    calibration = List(6) { u16() },
                )
            }
        }
    }
}
