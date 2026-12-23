package com.techdevourer.anycraft

import com.techdevourer.anycraft.proto.Ack
import com.techdevourer.anycraft.proto.AckResult
import com.techdevourer.anycraft.proto.ChannelSettings
import com.techdevourer.anycraft.proto.Cmd
import com.techdevourer.anycraft.proto.Compass
import com.techdevourer.anycraft.proto.ControllerSettings
import com.techdevourer.anycraft.proto.Frame
import com.techdevourer.anycraft.proto.FrameParser
import com.techdevourer.anycraft.proto.Frames
import com.techdevourer.anycraft.proto.Info
import com.techdevourer.anycraft.proto.MuLaw
import com.techdevourer.anycraft.proto.Preset
import com.techdevourer.anycraft.proto.Protocol
import com.techdevourer.anycraft.proto.Status
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use
import com.techdevourer.anycraft.proto.VideoAssembler
import com.techdevourer.anycraft.proto.commandPayload
import com.techdevourer.anycraft.proto.helloPayload
import com.techdevourer.anycraft.proto.inputPayload
import com.techdevourer.anycraft.usb.Transport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** Everything the screens show. */
data class CraftState(
    /** The USB port is open. */
    val plugged: Boolean = false,
    /** The controller answered and speaks this app's protocol. */
    val ready: Boolean = false,
    /** Set when the controller's firmware does not fit this app. */
    val wrongFirmware: String? = null,
    val info: Info? = null,
    val status: Status? = null,
    val settings: ChannelSettings? = null,
    val controller: ControllerSettings? = null,
    /** Channel values to show, including one the user is moving right now. */
    val values: List<Int> = List(Protocol.CHANNELS) { 0 },
    val hold: Int = 0,
    /** Pictures are arriving. */
    val videoLive: Boolean = false,
) {
    val linked: Boolean get() = ready && status?.linked == true
    val craft: Telemetry? get() = if (linked) status?.craft else null
}

data class Notice(val id: Long, val text: String)

/**
 * The conversation with the controller. It has no Android code in it, so it can be tested on a PC.
 * Every public function may be called from any thread.
 */
class Session(
    private val onPicture: (ByteArray) -> Unit,
    private val onSound: (ShortArray) -> Unit,
    /** Difference between true and magnetic north at a place, in degrees, east positive. */
    private val declination: (latitude: Double, longitude: Double, altitudeM: Int) -> Double,
    private val clock: () -> Long,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(CraftState())
    val state: StateFlow<CraftState> = _state.asStateFlow()
    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice.asStateFlow()

    private var transport: Transport? = null
    private var active = true
    private var seq = 0
    private var lastHelloAt = NEVER
    private var lastHeardAt = NEVER
    private var lastPictureAt = NEVER
    private var hold = 0
    private var escStep = 0
    private var lastDeclinationAt = NEVER

    private class Touched(val value: Int, val until: Long)
    private val touched = HashMap<Int, Touched>()

    private class Request(val type: Int, val payload: ByteArray, var retries: Int, var sentAt: Long)
    private val requests = HashMap<Int, Request>()

    private val parser = FrameParser(::handle)
    private val assembler = VideoAssembler { picture ->
        lastPictureAt = clock()
        onPicture(picture)
    }

    private val channelSync = SettingSync<ChannelSettings>(Protocol.SET_CHANNELS, { it.encode() }) { value ->
        _state.value = _state.value.copy(settings = value)
    }
    private val controllerSync = SettingSync<ControllerSettings>(Protocol.SET_CONTROLLER, { it.encode() }) { value ->
        _state.value = _state.value.copy(controller = value)
    }

    // ---- USB side ----

    fun attach(link: Transport) = synchronized(lock) {
        forget()
        transport = link
        _state.value = CraftState(plugged = true)
        hello()
    }

    /** Returns true when [link] was the one in use. */
    fun detach(link: Transport?): Boolean = synchronized(lock) {
        if (link != null && link !== transport) return@synchronized false
        forget()
        _state.value = CraftState()
        true
    }

    private fun forget() {
        transport = null
        parser.reset()
        assembler.reset()
        requests.clear()
        touched.clear()
        channelSync.reset()
        controllerSync.reset()
        hold = 0
        escStep = 0
        lastHeardAt = NEVER
        lastPictureAt = NEVER
    }

    /** Off while the app is in the background. The controller then stops the video by itself. */
    fun setActive(on: Boolean) = synchronized(lock) {
        if (active == on) return@synchronized
        if (!on) {
            stopEscCalibration()
            hold = 0
            _state.value = _state.value.copy(hold = 0)
        }
        active = on
        if (on && transport != null) {
            lastHeardAt = clock()
            hello()
        }
    }

    fun onBytes(bytes: ByteArray, count: Int) = synchronized(lock) {
        if (transport != null) parser.feed(bytes, count)
    }

    /** Call every [TICK_MS]. */
    fun tick() = synchronized(lock) {
        if (transport == null || !active) return@synchronized
        val now = clock()
        val current = _state.value

        if (current.wrongFirmware == null && now - lastHeardAt > SILENCE_MS) {
            if (current.ready) _state.value = current.copy(ready = false, videoLive = false)
            if (now - lastHelloAt >= HELLO_EVERY_MS) hello()
        }
        if (!_state.value.ready) return@synchronized

        touched.values.removeAll { it.until <= now }
        send(Protocol.INPUT, inputPayload(hold, touched.mapValues { it.value.value }))
        channelSync.tick(now)
        controllerSync.tick(now)
        retryRequests(now)
        val live = now - lastPictureAt < PICTURE_TIMEOUT_MS
        if (live != _state.value.videoLive) _state.value = _state.value.copy(videoLive = live)
    }

    private fun send(type: Int, payload: ByteArray): Int? {
        val link = transport ?: return null
        val number = seq
        seq = (seq + 1) and 0xFF
        return if (link.send(Frames.encode(type, number, payload))) number else null
    }

    private fun hello() {
        lastHelloAt = clock()
        send(Protocol.HELLO, helloPayload(APP_NAME))
    }

    private fun request(type: Int, payload: ByteArray, retries: Int = 2) {
        val number = send(type, payload) ?: return
        requests[number] = Request(type, payload, retries, clock())
    }

    private fun retryRequests(now: Long) {
        val late = requests.filterValues { now - it.sentAt > ACK_TIMEOUT_MS }
        for ((number, request) in late) {
            requests.remove(number)
            if (request.retries > 0) request(request.type, request.payload, request.retries - 1)
            else say("The controller did not answer. Try again.")
        }
    }

    // ---- Messages from the controller ----

    private fun handle(frame: Frame) {
        lastHeardAt = clock()
        when (frame.type) {
            Protocol.INFO -> Info.parse(frame.payload)?.let(::onInfo)
            Protocol.STATUS -> Status.parse(frame.payload)?.let(::onStatus)
            Protocol.CHANNEL_SETTINGS -> ChannelSettings.parse(frame.payload)?.let(channelSync::onReceived)
            Protocol.CONTROLLER_SETTINGS -> ControllerSettings.parse(frame.payload)?.let(controllerSync::onReceived)
            Protocol.VIDEO -> assembler.feed(frame.payload)
            Protocol.AUDIO -> MuLaw.decode(frame.payload)?.let(onSound)
            Protocol.ACK -> Ack.parse(frame.payload)?.let(::onAck)
        }
    }

    private fun onInfo(info: Info) {
        val wrong = when {
            info.compatible -> null
            info.proto > Protocol.VERSION -> "This app is older than the controller. Install the newest AnyCraft app."
            else -> "The controller's firmware does not match this app. Flash the newest AnyCraftTX sketch."
        }
        _state.value = _state.value.copy(info = info, wrongFirmware = wrong, ready = wrong == null)
    }

    private fun onStatus(status: Status) {
        val before = _state.value
        if (before.info == null || before.wrongFirmware != null) return
        _state.value = before.copy(ready = true, status = status, values = shownValues(status))
        val old = before.craft ?: return
        if (!status.linked) return
        val new = status.craft
        if (new.photos > old.photos) say("Photo saved on the craft's SD card")
        if (new.sd != old.sd) when (new.sd) {
            Telemetry.SD_FULL -> say("The craft's SD card is full")
            Telemetry.SD_ERROR -> say("The craft's SD card has an error")
        }
        val calibrationEnded = old.compass == Telemetry.COMPASS_CALIBRATING && new.compass != Telemetry.COMPASS_CALIBRATING
        if (calibrationEnded || new.compassResult != old.compassResult) when (new.compassResult) {
            1 -> say("The compass calibration is saved")
            2 -> say("Not enough turning, so nothing was saved. Try again.")
            3 -> say("The compass calibration was stopped")
        }
        teachTrueNorth(new)
    }

    /** The compass shows magnetic north. Once the position is known, the craft gets the local difference. */
    private fun teachTrueNorth(craft: Telemetry) {
        val now = clock()
        if (!craft.hasFix || craft.compass != Telemetry.COMPASS_OK || now - lastDeclinationAt < DECLINATION_EVERY_MS) return
        lastDeclinationAt = now
        val wanted = (declination(craft.latitude, craft.longitude, craft.altitudeM) * 10).roundToInt().coerceIn(-300, 300)
        if (abs(wanted - craft.declination) >= 5) compass(Compass.DECLINATION, wanted)
    }

    private fun onAck(ack: Ack) {
        if (channelSync.onAck(ack) || controllerSync.onAck(ack)) return
        if (requests[ack.seq]?.type != ack.type) return
        requests.remove(ack.seq)
        when (ack.result) {
            AckResult.OK, AckResult.CHANGED -> Unit
            AckResult.NOT_LINKED -> {
                if (ack.cmd == Cmd.ESC_CALIBRATION) escStep = 0
                say("The craft is not connected")
            }
            else -> say("The controller refused that (code ${ack.result})")
        }
    }

    private fun shownValues(status: Status): List<Int> =
        status.values.mapIndexed { channel, value -> touched[channel]?.value ?: value }

    /** Shows a short message on the screen. */
    fun say(text: String) = synchronized(lock) {
        _notice.value = Notice((_notice.value?.id ?: 0) + 1, text)
    }

    fun clearNotice(id: Long) = synchronized(lock) {
        if (_notice.value?.id == id) _notice.value = null
    }

    // ---- What the user does ----

    fun editSettings(change: (ChannelSettings) -> ChannelSettings) = synchronized(lock) {
        channelSync.edit(change)
    }

    fun editController(change: (ControllerSettings) -> ControllerSettings) = synchronized(lock) {
        controllerSync.edit(change)
    }

    /** Moves every channel with this use, for example both TILT servos if there are two. */
    fun aim(use: Use, value: Int) = synchronized(lock) {
        channelsWith(use).forEach { move(it, value) }
    }

    fun slide(channel: Int, value: Int) = synchronized(lock) { move(channel, value) }

    private fun move(channel: Int, value: Int) {
        touched[channel] = Touched(value.coerceIn(-1000, 1000), clock() + TOUCH_HOLD_MS)
        _state.value.status?.let { _state.value = _state.value.copy(values = shownValues(it)) }
    }

    private fun channelsWith(use: Use): List<Int> =
        _state.value.settings?.channels.orEmpty().indices.filter { _state.value.settings!!.channels[it].use == use }

    fun setHeld(channel: Int, down: Boolean) = synchronized(lock) {
        val bit = 1 shl channel
        hold = if (down) hold or bit else hold and bit.inv()
        _state.value = _state.value.copy(hold = hold)
    }

    fun setSwitch(channel: Int, on: Boolean) = command(Cmd.SWITCH, channel, if (on) 1 else 0)

    fun toggleRecording() = synchronized(lock) {
        val craft = _state.value.craft ?: return@synchronized say("The craft is not connected")
        if (!craft.recording && !cardReady(craft)) return@synchronized
        command(Cmd.REC, if (craft.recording) 0 else 1)
        warnIfOn5GHz()
    }

    fun takePhoto() = synchronized(lock) {
        val craft = _state.value.craft ?: return@synchronized say("The craft is not connected")
        if (!cardReady(craft)) return@synchronized
        // Never repeated by itself: a lost answer would then give two photos.
        request(Protocol.CMD, commandPayload(Cmd.PHOTO), retries = 0)
        warnIfOn5GHz()
    }

    private fun cardReady(craft: Telemetry): Boolean {
        when (craft.sd) {
            Telemetry.SD_NONE -> say("Put an SD card in the craft's camera board")
            Telemetry.SD_FULL -> say("The craft's SD card is full")
            Telemetry.SD_ERROR -> say("The craft's SD card has an error")
            else -> return true
        }
        return false
    }

    private fun warnIfOn5GHz() {
        if (_state.value.status?.on5GHz == true) say("On 5 GHz this waits until the radio is back on 2.4 GHz")
    }

    fun centerCamera() = synchronized(lock) {
        touched.clear()
        command(Cmd.CAMERA_CENTER)
    }

    fun setAiming(on: Boolean) = command(Cmd.JOYSTICK_MODE, if (on) 1 else 0)

    fun applyPreset(preset: Preset) = synchronized(lock) {
        channelSync.flush(clock())
        command(Cmd.PRESET, preset.ordinal)
    }

    fun restoreDefaults() = synchronized(lock) {
        channelSync.dropEdits()
        controllerSync.dropEdits()
        command(Cmd.DEFAULTS, 3)
    }

    fun escCalibration(step: Int) = synchronized(lock) {
        escStep = step
        command(Cmd.ESC_CALIBRATION, step)
    }

    fun stopEscCalibration() = synchronized(lock) {
        if (escStep != 0) escCalibration(0)
    }

    fun joystickCalibration(step: Int) = synchronized(lock) {
        controllerSync.flush(clock())
        command(Cmd.JOYSTICK_CALIBRATION, step)
    }

    fun compass(action: Int, value: Int = 0) = synchronized(lock) {
        // FLIP turns the setting over each time, so it must not be repeated by itself.
        val retries = if (action == Compass.FLIP) 0 else 2
        request(Protocol.CMD, commandPayload(Cmd.COMPASS, action, value, value shr 8), retries)
    }

    private fun command(cmd: Int, a: Int = 0, b: Int = 0) = synchronized(lock) {
        request(Protocol.CMD, commandPayload(cmd, a, b))
    }

    /**
     * Keeps one block of settings the same here and in the controller. Edits show at once, go out at most
     * every [SEND_EVERY_MS], and are replaced by the controller's own copy once it has answered.
     */
    private inner class SettingSync<T : Any>(
        private val type: Int,
        private val encode: (T) -> ByteArray,
        private val show: (T?) -> Unit,
    ) {
        private var confirmed: T? = null
        private var draft: T? = null
        private var unsent = false
        private var waitingFor: Int? = null
        private var sentAt = NEVER
        private var tries = 0

        fun reset() {
            confirmed = null
            draft = null
            unsent = false
            waitingFor = null
            sentAt = NEVER
            tries = 0
        }

        fun edit(change: (T) -> T) {
            val base = draft ?: confirmed ?: return
            val changed = change(base)
            if (changed == base) return
            draft = changed
            unsent = true
            tries = 0
            show(changed)
        }

        fun tick(now: Long) {
            if (waitingFor != null) {
                if (now - sentAt < ACK_TIMEOUT_MS) return
                waitingFor = null
                unsent = true
                if (++tries >= MAX_TRIES) {
                    dropEdits()
                    say("The controller did not save the change. Try again.")
                    return
                }
            }
            if (unsent && now - sentAt >= SEND_EVERY_MS) flush(now)
        }

        fun flush(now: Long) {
            val value = draft ?: return
            if (!unsent) return
            unsent = false
            sentAt = now
            waitingFor = send(type, encode(value))
            if (waitingFor == null) unsent = true
        }

        fun dropEdits() {
            draft = null
            unsent = false
            waitingFor = null
            tries = 0
            show(confirmed)
        }

        fun onAck(ack: Ack): Boolean {
            if (ack.type != type) return false
            if (ack.seq != waitingFor) return true
            waitingFor = null
            tries = 0
            if (ack.result > AckResult.CHANGED) {
                dropEdits()
                say("The controller refused that setting (code ${ack.result})")
            }
            return true
        }

        fun onReceived(value: T) {
            confirmed = value
            if (unsent || waitingFor != null) return // the user's newer edit is still on its way
            draft = null
            show(value)
        }
    }

    companion object {
        const val TICK_MS = 50L
        const val APP_NAME = "AnyCraft App ${BuildConfig.VERSION_NAME}"
        private const val NEVER = -1_000_000L
        private const val SILENCE_MS = 1500L
        private const val HELLO_EVERY_MS = 1000L
        private const val PICTURE_TIMEOUT_MS = 1500L
        private const val ACK_TIMEOUT_MS = 600L
        private const val SEND_EVERY_MS = 200L
        private const val TOUCH_HOLD_MS = 300L
        private const val MAX_TRIES = 4
        private const val DECLINATION_EVERY_MS = 60_000L
    }
}
