package com.techdevourer.anycraft.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.techdevourer.anycraft.CraftPlace
import com.techdevourer.anycraft.CraftState
import com.techdevourer.anycraft.CraftViewModel
import com.techdevourer.anycraft.UsbState
import com.techdevourer.anycraft.map.GeoPoint
import com.techdevourer.anycraft.update.UpdateState
import com.techdevourer.anycraft.video.VideoSurface
import kotlinx.coroutines.delay

private enum class Screen { DRIVE, SETUP, MAP, ABOUT }

@Composable
fun AnyCraftApp(model: CraftViewModel) {
    val usb by model.usbState.collectAsStateWithLifecycle()
    val state by model.session.state.collectAsStateWithLifecycle()
    val notice by model.session.notice.collectAsStateWithLifecycle()
    val place by model.place.collectAsStateWithLifecycle()
    val update by model.updater.state.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(Screen.DRIVE) }

    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        delay(3500)
        model.session.clearNotice(shown.id)
    }
    BackHandler(screen != Screen.DRIVE) { screen = Screen.DRIVE }

    Box(Modifier.fillMaxSize().background(Palette.background)) {
        when {
            // The map also works without the controller, to walk to a lost craft.
            screen == Screen.MAP -> CraftMap(model, state, place, onClose = { screen = Screen.DRIVE })
            screen == Screen.ABOUT -> AboutScreen(update, model.tiles.source, model.updater, onClose = { screen = Screen.DRIVE })
            !state.ready -> ConnectScreen(
                usb, state.wrongFirmware,
                onRetry = { model.lookForController(ask = true) },
                onMap = if (place == null) null else ({ screen = Screen.MAP }),
                newVersion = (update as? UpdateState.Available)?.release?.version,
                onAbout = { screen = Screen.ABOUT },
            )
            screen == Screen.SETUP && state.settings != null && state.controller != null ->
                SetupScreen(state, model.session, onClose = { screen = Screen.DRIVE }) { About(update, model.tiles.source, model.updater) }
            else -> DriveScreen(
                state, model.session,
                onSetup = { screen = Screen.SETUP },
                onMap = { screen = Screen.MAP },
            ) { modifier -> AndroidView({ VideoSurface(it, model.video) }, modifier) }
        }
        notice?.let {
            Plate(it.text, Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp).widthIn(max = 460.dp), big = true)
        }
    }
}

/** Collects what the map needs: the craft's position from the radio, and the phone's own. */
@Composable
private fun CraftMap(model: CraftViewModel, state: CraftState, place: CraftPlace?, onClose: () -> Unit) {
    val here by model.phoneLocation.location.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(model.phoneLocation.allowed) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    LifecycleStartEffect(allowed) {
        model.phoneLocation.start()
        onStopOrDispose { model.phoneLocation.stop() }
    }
    val craft = state.craft
    MapScreen(
        craft = place?.let {
            val age = ((now - it.at) / 1000).coerceAtLeast(0)
            val live = craft?.hasFix == true && age < 5
            CraftOnMap(it.point, age, live, craft?.heading, craft?.speedKmh.takeIf { live })
        },
        phone = here?.let { PhoneOnMap(GeoPoint(it.latitude, it.longitude), it.accuracy) },
        locationAllowed = allowed,
        craftProblem = if (craft == null) "The craft is not connected" else gpsText(craft),
        tiles = model.tiles,
        onPermission = { allowed = model.phoneLocation.allowed },
        onClose = onClose,
    )
}

@Composable
fun ConnectScreen(
    usb: UsbState,
    wrongFirmware: String?,
    onRetry: () -> Unit,
    onMap: (() -> Unit)?,
    newVersion: String?,
    onAbout: () -> Unit,
) {
    val (heading, detail, button) = when {
        wrongFirmware != null -> Triple("The controller needs an update", wrongFirmware, null)
        usb is UsbState.Unplugged -> Triple(
            "Plug in the AnyCraft controller",
            "Use a USB-C OTG cable, in the controller's port marked USB. The app connects by itself. " +
                "If nothing happens, turn on OTG in the phone's settings.",
            "SEARCH AGAIN",
        )
        usb is UsbState.NeedsPermission -> Triple(
            "Allow the USB connection",
            "Tick \"always\" when Android asks, so the app opens by itself the next time.",
            "ALLOW USB",
        )
        usb is UsbState.Failed -> Triple("The USB connection stopped", usb.reason, "TRY AGAIN")
        else -> Triple("Connecting to the controller", "If this stays here, unplug the cable and plug it in again.", null)
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        AnyCraftTitle(56.sp, Modifier.padding(bottom = 16.dp))
        Text(heading, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            detail, Modifier.widthIn(max = 460.dp), color = Palette.dim, fontSize = 14.sp, lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        ButtonRow(Modifier.padding(top = 8.dp)) {
            if (button != null) RainbowButton(button, onClick = onRetry)
            if (onMap != null) RainbowButton("FIND THE CRAFT ON THE MAP", onClick = onMap)
            RainbowButton(if (newVersion == null) "ABOUT" else "UPDATE TO $newVersion", on = newVersion != null, onClick = onAbout)
        }
    }
}
