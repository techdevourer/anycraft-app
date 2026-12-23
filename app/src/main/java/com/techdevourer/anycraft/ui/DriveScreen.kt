package com.techdevourer.anycraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techdevourer.anycraft.CraftState
import com.techdevourer.anycraft.Session
import com.techdevourer.anycraft.map.compassName
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use
import java.util.Locale
import kotlin.math.roundToInt

/** The main screen: the picture, what the craft reports, and everything the joystick does not do. */
@Composable
fun DriveScreen(
    state: CraftState,
    session: Session,
    onSetup: () -> Unit,
    onMap: () -> Unit,
    video: @Composable (Modifier) -> Unit,
) {
    val channels = state.settings?.channels.orEmpty()
    val tilt = channels.indexOfFirst { it.use == Use.TILT }
    val pan = channels.indexOfFirst { it.use == Use.PAN }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        video(Modifier.fillMaxSize())
        AimArea(
            tilt = state.values.getOrElse(tilt) { 0 },
            pan = state.values.getOrElse(pan) { 0 },
            onAim = { newTilt, newPan ->
                if (tilt >= 0) session.aim(Use.TILT, newTilt)
                if (pan >= 0) session.aim(Use.PAN, newPan)
            },
            onCenter = session::centerCamera,
        )
        problem(state)?.let { Plate(it, Modifier.align(Alignment.Center).widthIn(max = 420.dp), big = true) }

        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp),
        ) {
            TopBar(state, session, onSetup, onMap)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StickAndMode(state, session)
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (pan >= 0) SliderWithLabel(
                        "PAN", state.values[pan], vertical = false, onChange = { session.aim(Use.PAN, it) },
                    )
                    Switches(state, session, Modifier.fillMaxWidth())
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    channels.forEachIndexed { index, channel ->
                        if (channel.use == Use.SLIDER) SliderWithLabel(
                            channel.name, state.values[index], vertical = true, onChange = { session.slide(index, it) },
                        )
                    }
                    if (tilt >= 0) SliderWithLabel(
                        "TILT", state.values[tilt], vertical = true, onChange = { session.aim(Use.TILT, it) },
                    )
                }
            }
        }
    }
}

/** Dragging anywhere on the picture aims the camera; a double tap puts it back to the middle. */
@Composable
private fun AimArea(tilt: Int, pan: Int, onAim: (Int, Int) -> Unit, onCenter: () -> Unit) {
    val currentTilt by rememberUpdatedState(tilt)
    val currentPan by rememberUpdatedState(pan)
    val aim by rememberUpdatedState(onAim)
    val center by rememberUpdatedState(onCenter)
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { center() }) }
            .pointerInput(Unit) {
                var tiltNow = 0f
                var panNow = 0f
                detectDragGestures(
                    onDragStart = {
                        tiltNow = currentTilt.toFloat()
                        panNow = currentPan.toFloat()
                    },
                ) { change, move ->
                    change.consume()
                    // A drag across the whole screen is a little less than the full servo travel.
                    tiltNow = (tiltNow - move.y / size.height * 1600).coerceIn(-1000f, 1000f)
                    panNow = (panNow + move.x / size.width * 1600).coerceIn(-1000f, 1000f)
                    aim(tiltNow.roundToInt(), panNow.roundToInt())
                }
            },
    )
}

@Composable
private fun TopBar(state: CraftState, session: Session, onSetup: () -> Unit, onMap: () -> Unit) {
    val craft = state.craft
    val controller = state.controller
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        AnyCraftTitle(
            24.sp,
            Modifier.background(Color(0x99000000), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ButtonRow {
                val recording = craft?.recording == true
                RainbowButton(
                    if (recording) "REC " + clock(craft.recordSeconds) else "REC",
                    on = recording, enabled = state.linked, onClick = session::toggleRecording,
                )
                RainbowButton("PHOTO", enabled = state.linked, onClick = session::takePhoto)
                RainbowButton("SOUND", on = controller?.soundOn == true, enabled = controller != null) {
                    session.editController { it.copy(soundOn = !it.soundOn) }
                }
                RainbowButton("MAP", onClick = onMap)
                RainbowButton("SETUP", enabled = state.settings != null && controller != null, onClick = onSetup)
            }
            StatusLine(state)
            state.craft?.let { PlaceLine(it) }
        }
    }
}

@Composable
private fun StatusLine(state: CraftState) {
    val status = state.status ?: return
    val craft = state.craft
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (craft == null) {
            Plate("NO CRAFT", color = Palette.bad)
        } else {
            val signal = status.signalDbm
            Plate(
                "$signal dBm",
                color = when {
                    signal >= -70 -> Palette.good
                    signal >= -85 -> Palette.warn
                    else -> Palette.bad
                },
            )
            // 50 control messages a second are sent to the craft.
            val heard = (craft.controlRate * 2).coerceAtMost(100)
            Plate("LINK $heard%", color = if (heard >= 80) Palette.good else if (heard >= 40) Palette.warn else Palette.bad)
            Plate("${status.videoFps} fps", color = if (status.videoLost > status.videoFps) Palette.warn else Palette.text)
            Plate(sdText(craft), color = if (craft.sd == Telemetry.SD_OK) Palette.text else Palette.warn)
            if (craft.hot) Plate("HOT ${craft.chipC}°C", color = Palette.bad)
        }
        Plate(if (status.on5GHz) "5 GHz" else "2.4 GHz")
    }
}

/** Where the craft points, how fast it goes, and how the GPS is doing. */
@Composable
private fun PlaceLine(craft: Telemetry) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        craft.heading?.let { Plate("${compassName(it.toDouble())} $it°", color = Palette.cyan) }
        if (craft.hasFix) Plate("${craft.speedKmh} km/h")
        Plate(gpsText(craft), color = if (craft.hasFix) Palette.text else Palette.warn)
    }
}

/** Short text for the GPS, also used on the map and in SETUP. */
fun gpsText(craft: Telemetry): String = when (craft.gps) {
    Telemetry.GPS_NONE -> "No GPS module"
    Telemetry.GPS_UNREADABLE -> "GPS starting"
    Telemetry.GPS_NO_FIX -> "GPS looking for satellites"
    else -> "GPS ${craft.satellites} satellites"
}

private fun sdText(craft: Telemetry) = when (craft.sd) {
    Telemetry.SD_OK -> if (craft.sdFreeMb >= 1000) {
        String.format(Locale.US, "SD %.1f GB free", craft.sdFreeMb / 1000f)
    } else {
        "SD ${craft.sdFreeMb} MB free"
    }
    Telemetry.SD_FULL -> "SD full"
    Telemetry.SD_ERROR -> "SD error"
    else -> "No SD card"
}

private fun clock(seconds: Int) = String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)

@Composable
private fun StickAndMode(state: CraftState, session: Session) {
    val status = state.status
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StickView(status?.stickX ?: 0, status?.stickY ?: 0, status?.joystickIgnored == true, Modifier.size(72.dp))
        val aiming = status?.aiming == true
        RainbowButton(if (aiming) "STICK: CAMERA" else "STICK: DRIVE", on = aiming) { session.setAiming(!aiming) }
    }
}

@Composable
private fun Switches(state: CraftState, session: Session, modifier: Modifier) {
    ButtonRow(modifier.horizontalScroll(rememberScrollState())) {
        state.settings?.channels.orEmpty().forEachIndexed { index, channel ->
            when (channel.use) {
                Use.SWITCH -> {
                    val on = state.values[index] != 0
                    RainbowButton(channel.name, on = on) { session.setSwitch(index, !on) }
                }
                Use.HOLD -> HoldButton(channel.name, on = state.hold and (1 shl index) != 0) { session.setHeld(index, it) }
                else -> Unit
            }
        }
    }
}

/** The width stays the same whatever the value is, so nothing moves under the finger. */
@Composable
private fun SliderWithLabel(label: String, value: Int, vertical: Boolean, onChange: (Int) -> Unit) {
    val percent = value / 10
    val amount = if (percent > 0) "+$percent%" else "$percent%"
    Column(
        Modifier.width(if (vertical) 80.dp else 168.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AimSlider(
            label, value, vertical,
            if (vertical) Modifier.width(48.dp).height(156.dp) else Modifier.fillMaxWidth().height(48.dp),
            onChange,
        )
        Plate(if (vertical) "$label\n$amount" else "$label $amount")
    }
}

/** The one thing the user should know when something is not working, or null. */
private fun problem(state: CraftState): String? {
    val status = state.status ?: return null
    val craft = state.craft
    return when {
        craft == null -> "Looking for the craft. Is it switched on?"
        status.joystickIgnored -> "Joystick is off until it is in the middle. Let go of the stick, and check its wires if this stays."
        craft.drive == 2 -> "ESC calibration is running"
        state.controller?.videoOn == false -> "Video is off. Turn it on in SETUP, CAMERA."
        state.videoLive -> null
        craft.camera == Telemetry.CAMERA_FAILED -> "The camera did not start. Check its ribbon cable."
        craft.camera == Telemetry.CAMERA_SILENT -> "Nothing from the camera board. Check its wire and power."
        else -> "Waiting for the picture"
    }
}
