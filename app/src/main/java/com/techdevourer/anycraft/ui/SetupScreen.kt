package com.techdevourer.anycraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techdevourer.anycraft.CraftState
import com.techdevourer.anycraft.Session
import com.techdevourer.anycraft.map.compassName
import com.techdevourer.anycraft.proto.Channel
import com.techdevourer.anycraft.proto.ChannelSettings
import com.techdevourer.anycraft.proto.Compass
import com.techdevourer.anycraft.proto.ControllerSettings
import com.techdevourer.anycraft.proto.Kind
import com.techdevourer.anycraft.proto.Preset
import com.techdevourer.anycraft.proto.Protocol
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use

enum class SetupTab(val label: String) {
    CRAFT("CRAFT"), CHANNELS("CHANNELS"), RADIO("RADIO"), CAMERA("CAMERA"), JOYSTICK("JOYSTICK"), COMPASS("COMPASS"), ESC("ESC"), APP("APP")
}

@Composable
fun SetupScreen(
    state: CraftState,
    session: Session,
    onClose: () -> Unit,
    startTab: SetupTab = SetupTab.CRAFT,
    startChannel: Int = 0,
    app: @Composable () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var channel by rememberSaveable { mutableIntStateOf(startChannel) }
    val settings = state.settings ?: return
    val controller = state.controller ?: return

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ButtonRow(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                SetupTab.entries.forEach { RainbowButton(it.label, on = it == tab) { tab = it } }
            }
            RainbowButton("DONE", Modifier.padding(start = 12.dp), onClick = onClose)
        }
        Text(
            when {
                !state.linked -> "The craft is not connected. Changes are saved in the controller and sent when it is back."
                state.status?.synced == false -> "Sending the settings to the craft"
                else -> "The craft is using these settings"
            },
            Modifier.padding(vertical = 6.dp),
            color = if (state.linked) Palette.good else Palette.warn,
            fontSize = 12.sp,
        )
        when (tab) {
            SetupTab.CRAFT -> Page { CraftTab(settings, session) }
            SetupTab.CHANNELS -> ChannelsTab(state, settings, session, channel) { channel = it }
            SetupTab.RADIO -> Page { RadioTab(state, settings, controller, session) }
            SetupTab.CAMERA -> Page { CameraTab(settings, controller, session) }
            SetupTab.JOYSTICK -> Page { JoystickTab(state, controller, session) }
            SetupTab.COMPASS -> Page { CompassTab(state, session) }
            SetupTab.ESC -> Page { EscTab(state, session) }
            SetupTab.APP -> Page { app() }
        }
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).widthIn(max = 760.dp), content = content)
}

@Composable
fun Note(text: String) = Text(
    text, Modifier.padding(vertical = 4.dp), color = Palette.dim, fontSize = 13.sp, lineHeight = 18.sp,
)

private val percent: (Int) -> String = { "$it%" }

// ---- CRAFT ----

@Composable
private fun CraftTab(settings: ChannelSettings, session: Session) {
    ChoiceRow(
        "What is it?",
        Preset.entries.filter { it.uses != null || it == settings.preset }.map { it to it.label },
        settings.preset,
        "Sets what CH1 to CH8 do. Everything else stays as it is.",
    ) { if (it.uses != null) session.applyPreset(it) }
    ChoiceRow("Top speed", listOf(25, 50, 75, 100).map { it to "$it%" }, settings.speedLimit) { value ->
        session.editSettings { it.copy(speedLimit = value) }
    }
    SliderRow("Turning", settings.turnMix, 20..100, "How strongly a tank or twin boat turns.", percent) { value ->
        session.editSettings { it.copy(turnMix = value) }
    }
    SliderRow("ESC start", settings.startUs, 0..100, "Raise this if the motors only start with the stick far forward.", { "$it us" }) { value ->
        session.editSettings { it.copy(startUs = value) }
    }
    var sure by remember { mutableStateOf(false) }
    SectionTitle("START OVER")
    if (!sure) {
        RainbowButton("RESET ALL SETTINGS") { sure = true }
    } else {
        Note("This resets the channels, the radio and the camera. The joystick calibration stays.")
        ButtonRow {
            RainbowButton("YES, RESET") {
                sure = false
                session.restoreDefaults()
            }
            RainbowButton("CANCEL") { sure = false }
        }
    }
}

// ---- CHANNELS ----

@Composable
private fun ChannelsTab(
    state: CraftState,
    settings: ChannelSettings,
    session: Session,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            Modifier.width(196.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            settings.channels.forEachIndexed { index, channel ->
                ChannelItem(index, channel, output(state, index, channel), index == selected) { onSelect(index) }
            }
        }
        key(selected) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                ChannelEditor(selected, settings.channels[selected], state.info?.canBeEsc(selected) != false) { change ->
                    session.editSettings { it.withChannel(selected, change(it.channels[selected])) }
                }
            }
        }
    }
}

/** What the craft is putting out on this channel right now. */
private fun output(state: CraftState, index: Int, channel: Channel): String {
    val value = state.craft?.outputs?.get(index) ?: return ""
    return when (channel.use.kind) {
        Kind.OFF -> ""
        Kind.ON_OFF -> if (value != 0) "ON" else "OFF"
        else -> if (value == 0) "none" else "$value us"
    }
}

@Composable
private fun ChannelItem(index: Int, channel: Channel, output: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
            .background(if (selected) Palette.line else Palette.button)
            .then(if (selected) Modifier.border(2.dp, Palette.rainbowBrush, shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (channel.name == "CH${index + 1}") channel.name else "CH${index + 1} ${channel.name}",
                color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(channel.use.label, color = if (channel.use == Use.OFF) Palette.dim else Palette.cyan, fontSize = 12.sp)
        }
        Text(output, color = Palette.good, fontSize = 12.sp)
    }
}

@Composable
private fun ChannelEditor(index: Int, channel: Channel, canBeEsc: Boolean, edit: ((Channel) -> Channel) -> Unit) {
    val kind = channel.use.kind
    ChoiceRow(
        "Type",
        Kind.entries.filter { it != Kind.ESC || canBeEsc }.map { it to it.label },
        kind,
        if (canBeEsc) null else "This channel's pin is also read when the board starts, so it cannot drive an ESC. " +
            "A servo or a relay that switches on with LOW is fine.",
    ) { chosen -> if (chosen != kind) edit { it.withUse(firstUse(chosen)) } }
    if (kind == Kind.OFF) return

    val uses = Use.entries.filter { it.kind == kind }
    ChoiceRow("Use", uses.map { it to it.label }, channel.use, channel.use.help) { use -> edit { it.withUse(use) } }
    NameRow(index, channel.name) { name -> edit { it.copy(name = name) } }

    if (kind == Kind.ON_OFF) {
        ToggleRow("Switches on with", !channel.activeLow, "Most relay modules switch on with LOW.", yes = "HIGH", no = "LOW") { high ->
            edit { it.copy(activeLow = !high) }
        }
        ChoiceRow(
            "If the link is lost",
            listOf(Channel.FAILSAFE_CENTER to "OFF", Channel.FAILSAFE_HOLD to "STAY", Channel.FAILSAFE_SET to "ON"),
            channel.failsafe,
        ) { value -> edit { it.copy(failsafe = value) } }
        return
    }

    ToggleRow("Direction", channel.reverse, yes = "REVERSED", no = "NORMAL") { on -> edit { it.copy(reverse = on) } }
    if (kind == Kind.ESC) {
        ToggleRow("ESC type", channel.forwardOnly, "Most boat ESCs only go forward.", yes = "FORWARD ONLY", no = "FORWARD + REVERSE") { on ->
            edit { it.copy(forwardOnly = on) }
        }
    }
    if (channel.use.aimed) {
        ChoiceRow("Servo speed", listOf(0 to "FAST", 1 to "MEDIUM", 2 to "SLOW"), channel.speed) { value ->
            edit { it.copy(speed = value) }
        }
    }
    SliderRow("Middle", channel.trimUs, -300..300, show = { "$it us" }) { value -> edit { it.copy(trimUs = value) } }
    SliderRow("Travel up", channel.travelUp, 0..150, show = percent) { value -> edit { it.copy(travelUp = value) } }
    SliderRow("Travel down", channel.travelDown, 0..150, show = percent) { value -> edit { it.copy(travelDown = value) } }
    ChoiceRow(
        "If the link is lost",
        if (kind == Kind.ESC) listOf(Channel.FAILSAFE_CENTER to "STOP", Channel.FAILSAFE_SET to "SET SPEED")
        else listOf(Channel.FAILSAFE_CENTER to "MIDDLE", Channel.FAILSAFE_HOLD to "STAY", Channel.FAILSAFE_SET to "SET POSITION"),
        channel.failsafe,
    ) { value -> edit { it.copy(failsafe = value) } }
    if (channel.failsafe == Channel.FAILSAFE_SET) {
        val range = if (kind == Kind.ESC) -30..30 else -100..100
        SliderRow(
            if (kind == Kind.ESC) "Speed when lost" else "Position when lost", channel.failsafeValue, range,
            if (kind == Kind.ESC) "Anything but 0 keeps the craft moving without control." else null, percent,
        ) { value -> edit { it.copy(failsafeValue = value) } }
    }
}

private fun firstUse(kind: Kind) = when (kind) {
    Kind.OFF -> Use.OFF
    Kind.ESC -> Use.THROTTLE
    Kind.SERVO -> Use.SLIDER
    Kind.ON_OFF -> Use.SWITCH
}

/** Changes the use, and puts the failsafe back to its safe value when the type changes with it. */
private fun Channel.withUse(new: Use): Channel =
    if (new.kind == use.kind) copy(use = new)
    else copy(use = new, failsafe = Channel.FAILSAFE_CENTER, failsafeValue = 0)

@Composable
private fun NameRow(index: Int, name: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(name) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Name", Modifier.width(132.dp), color = Palette.text, fontSize = 14.sp)
        OutlinedTextField(
            value = if (editing) text else name,
            onValueChange = { typed ->
                text = typed.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == ' ' || it == '-' }
                    .take(Protocol.NAME_LENGTH)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.width(180.dp).onFocusChanged {
                if (it.isFocused && !editing) text = name
                if (!it.isFocused && editing) onChange(text.trim().ifEmpty { "CH${index + 1}" })
                editing = it.isFocused
            },
        )
    }
}

// ---- RADIO ----

@Composable
private fun RadioTab(state: CraftState, settings: ChannelSettings, controller: ControllerSettings, session: Session) {
    ChoiceRow(
        "Band",
        listOf(
            ControllerSettings.BAND_2_4 to "2.4 GHz",
            ControllerSettings.BAND_5 to "5 GHz",
            ControllerSettings.BAND_AUTO to "AUTO",
        ),
        controller.band,
        when (controller.band) {
            ControllerSettings.BAND_2_4 -> "Longest range."
            ControllerSettings.BAND_5 -> "Smoother video up close. REC and PHOTO wait until the radio is back on 2.4 GHz."
            else -> "5 GHz while the signal is strong, 2.4 GHz when it gets weak."
        } + (state.status?.let { " Now on channel ${it.radioChannel}." } ?: ""),
    ) { value -> session.editController { it.copy(band = value) } }
    if (controller.band != ControllerSettings.BAND_2_4) {
        ChoiceRow("5 GHz channel", ControllerSettings.CHANNELS_5GHZ.map { it to "$it" }, controller.channel5) { value ->
            session.editController { it.copy(channel5 = value) }
        }
    }
    ChoiceRow(
        "Radio power", listOf(0 to "LOW", 1 to "MEDIUM", 2 to "MAX"), settings.radioPower,
        "For both boards. MAX reaches furthest and gets warmest.",
    ) { value -> session.editSettings { it.copy(radioPower = value) } }
    SliderRow(
        "Link lost after", settings.failsafeMs / 100, 3..20,
        "The craft goes to its \"link is lost\" positions after this long without the controller.",
        { "${it / 10}.${it % 10} s" },
    ) { value -> session.editSettings { it.copy(failsafeMs = value * 100) } }
}

// ---- CAMERA ----

private val pictureSizes = listOf(0 to "320 x 240", 1 to "640 x 480", 2 to "1280 x 720")

@Composable
private fun CameraTab(settings: ChannelSettings, controller: ControllerSettings, session: Session) {
    ToggleRow("Live video", controller.videoOn) { on -> session.editController { it.copy(videoOn = on) } }
    ChoiceRow("Live size", pictureSizes, controller.videoSize, "The craft goes smaller by itself when the signal is weak.") { value ->
        session.editController { it.copy(videoSize = value) }
    }
    SliderRow("Compression", controller.videoQuality, 4..63, "Lower is sharper, but needs a stronger signal.") { value ->
        session.editController { it.copy(videoQuality = value) }
    }
    SliderRow("Pictures a second", controller.videoFps, 1..25, show = { "up to $it" }) { value ->
        session.editController { it.copy(videoFps = value) }
    }
    ChoiceRow("SD card size", pictureSizes, controller.recordSize, "Size of the video that REC saves on the craft's SD card.") { value ->
        session.editController { it.copy(recordSize = value) }
    }
    ToggleRow("Live sound", controller.soundOn) { on -> session.editController { it.copy(soundOn = on) } }
    ChoiceRow("Microphone", listOf(0 to "x1", 1 to "x2", 2 to "x4", 3 to "x8", 4 to "x16"), settings.micGain) { value ->
        session.editSettings { it.copy(micGain = value) }
    }
}

// ---- JOYSTICK ----

@Composable
private fun JoystickTab(state: CraftState, controller: ControllerSettings, session: Session) {
    val status = state.status
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StickView(status?.stickX ?: 0, status?.stickY ?: 0, status?.joystickIgnored == true, Modifier.padding(vertical = 8.dp).size(96.dp))
        Column {
            Text(
                "X ${status?.stickX ?: 0}   Y ${status?.stickY ?: 0}",
                color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
            Note("Sensor ${status?.rawX ?: 0} / ${status?.rawY ?: 0}")
        }
    }
    ToggleRow("Swap X and Y", controller.swapAxes) { on -> session.editController { it.copy(swapAxes = on) } }
    ToggleRow("Left / right", controller.reverseX, yes = "REVERSED", no = "NORMAL") { on ->
        session.editController { it.copy(reverseX = on) }
    }
    ToggleRow("Forward / back", controller.reverseY, yes = "REVERSED", no = "NORMAL") { on ->
        session.editController { it.copy(reverseY = on) }
    }
    SliderRow("Dead zone", controller.deadZone, 0..25, "How far the stick moves before anything happens.", percent) { value ->
        session.editController { it.copy(deadZone = value) }
    }
    SliderRow("Softness", controller.expo, 0..100, "Finer control around the middle.", percent) { value ->
        session.editController { it.copy(expo = value) }
    }
    ChoiceRow(
        "Camera speed", listOf(1 to "SLOW", 2 to "MEDIUM", 3 to "FAST"), controller.aimSpeed,
        "When the joystick aims the camera. Press the stick in to change between driving and aiming.",
    ) { value -> session.editController { it.copy(aimSpeed = value) } }

    SectionTitle("CALIBRATE THE JOYSTICK")
    Note("Keep the craft off the ground while you do this.")
    if (status?.joystickCalibrating == true) {
        Note("Move the stick around its whole edge a few times, then save.")
        ButtonRow {
            RainbowButton("SAVE", on = true) { session.joystickCalibration(3) }
            RainbowButton("CANCEL") { session.joystickCalibration(0) }
        }
    } else {
        Note("1. Let go of the stick and press SET MIDDLE.  2. Press SET RANGE.")
        ButtonRow {
            RainbowButton("SET MIDDLE") { session.joystickCalibration(1) }
            RainbowButton("SET RANGE") { session.joystickCalibration(2) }
        }
    }
}

// ---- COMPASS ----

@Composable
private fun CompassTab(state: CraftState, session: Session) {
    val craft = state.craft
    if (craft == null) {
        Note("The craft has to be connected.")
        return
    }
    Text(
        craft.heading?.let { "${compassName(it.toDouble())} $it°" } ?: "No direction",
        color = Palette.text, fontSize = 28.sp, fontWeight = FontWeight.Bold,
    )
    Note(
        when (craft.compass) {
            Telemetry.COMPASS_NONE -> "No compass found. Check its wires on the craft."
            Telemetry.COMPASS_SILENT -> "The compass stopped answering. Check its wires on the craft."
            Telemetry.COMPASS_CALIBRATING -> "Calibrating"
            else -> when {
                !craft.compassCalibrated -> "Not calibrated yet, so the direction can be far off."
                craft.compassStrength !in 60..150 -> "Iron or a magnet is close to the compass. Move it away from motors and wires."
                else -> "Working"
            }
        },
    )
    Note(gpsText(craft) + (craft.accuracyM?.takeIf { craft.hasFix }?.let { ", position good to about $it m" } ?: ""))
    if (craft.compass == Telemetry.COMPASS_NONE || craft.compass == Telemetry.COMPASS_SILENT) return

    SectionTitle("CALIBRATE THE COMPASS")
    if (craft.compass == Telemetry.COMPASS_CALIBRATING) {
        val seen = craft.compassDirections
        val enough = seen >= Telemetry.COMPASS_DIRECTIONS_NEEDED
        Note("Turn the whole craft slowly through two full circles. $seen of ${Telemetry.COMPASS_DIRECTIONS_NEEDED} directions seen.")
        ButtonRow {
            RainbowButton("SAVE", on = enough, enabled = enough) { session.compass(Compass.SAVE) }
            RainbowButton("CANCEL") { session.compass(Compass.CANCEL) }
        }
        return
    }
    Note("Do this once, outside and away from cars and metal, with everything mounted on the craft.")
    RainbowButton("START") { session.compass(Compass.CALIBRATE) }

    SectionTitle("HOW IT IS MOUNTED")
    Note("Easiest: point the craft's nose north, then press this.")
    RainbowButton("NOSE IS NORTH NOW") { session.compass(Compass.NOSE_IS_NORTH) }
    ChoiceRow(
        "Or turned by", listOf(0, 90, 180, -90).map { it to "$it°" }, craft.compassMount, "Now ${craft.compassMount}°.",
    ) { session.compass(Compass.MOUNT, it) }
    ToggleRow("Upside down", craft.compassFlipped, yes = "YES", no = "NO") { wanted ->
        if (wanted != craft.compassFlipped) session.compass(Compass.FLIP)
    }
}

// ---- ESC ----

@Composable
private fun EscTab(state: CraftState, session: Session) {
    var safe by remember { mutableStateOf(false) }
    val step = state.status?.escStep ?: 0
    DisposableEffect(Unit) {
        onDispose { session.stopEscCalibration() }
    }
    SectionTitle("TEACH THE ESCS FULL AND STOP")
    Note(
        "Every ESC channel gets the same signal, so the motors can start at full speed. Take the wheels off the " +
            "ground and take propellers off. Do this once for a new ESC, or when the motors do not stop in the middle.",
    )
    if (!safe) {
        RainbowButton("MOTORS CANNOT MOVE ANYTHING", enabled = state.linked) { safe = true }
        if (!state.linked) Note("The craft has to be connected.")
        return
    }
    Note(
        "1. Unplug the ESC battery and press FULL.\n" +
            "2. Plug the ESC battery in and wait for the beeps.\n" +
            "3. Press REVERSE (a forward-only ESC gets STOP) and wait for the beeps.\n" +
            "4. Press NEUTRAL and wait for the last beep.\n" +
            "5. Press FINISH.",
    )
    ButtonRow(Modifier.padding(top = 6.dp)) {
        RainbowButton("FULL", on = step == 1, enabled = state.linked) { session.escCalibration(1) }
        RainbowButton("REVERSE", on = step == 2, enabled = state.linked) { session.escCalibration(2) }
        RainbowButton("NEUTRAL", on = step == 3, enabled = state.linked) { session.escCalibration(3) }
        RainbowButton("FINISH") {
            session.stopEscCalibration()
            safe = false
        }
    }
}
