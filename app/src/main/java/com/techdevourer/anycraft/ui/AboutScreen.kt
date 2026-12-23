package com.techdevourer.anycraft.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techdevourer.anycraft.BuildConfig
import com.techdevourer.anycraft.map.TileSource
import com.techdevourer.anycraft.update.UpdateState
import com.techdevourer.anycraft.update.Updater

/** The version, updates and privacy note, for when no controller is plugged in. In SETUP it is the APP tab. */
@Composable
fun AboutScreen(update: UpdateState, map: TileSource, updater: Updater, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            AnyCraftTitle(28.sp)
            RainbowButton("DONE", onClick = onClose)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { About(update, map, updater) }
    }
}

@Composable
fun About(update: UpdateState, map: TileSource, updater: Updater) {
    val context = LocalContext.current
    Text(
        "Version ${BuildConfig.VERSION_NAME}" + if (BuildConfig.DEBUG) " test build" else "",
        Modifier.padding(top = 4.dp), color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
    )
    if (BuildConfig.DEBUG) Note("A test build does not update itself. Install the released AnyCraft app for that.")
    else UpdatePart(update, updater)

    SectionTitle("PRIVACY")
    Note("AnyCraft has no account, no ads and no tracking. Tech Devourer gets no data from this app.")
    Note(
        "This phone's location is used only while the map is open, to show how far away the craft is. The app " +
            "does not save it or send it. The craft's last position is saved on this phone, so you can find a lost craft.",
    )
    Note(
        "The map pictures come from a map server on the internet. Like any website, it sees this phone's internet " +
            "address, and which part of the map you look at. The GOOGLE MAPS button gives the craft's position to Google Maps.",
    )
    Note("To look for updates, the app asks GitHub for the newest version number.")

    SectionTitle("MAP")
    Note("${map.credit}. OpenStreetMap data is available under the Open Database License.")
    RainbowButton("OPENSTREETMAP LICENSE") { openLink(context, OSM_COPYRIGHT) }
}

@Composable
private fun UpdatePart(update: UpdateState, updater: Updater) {
    val context = LocalContext.current
    when (update) {
        UpdateState.NotChecked, UpdateState.UpToDate, UpdateState.CheckFailed -> {
            when (update) {
                UpdateState.UpToDate -> Note("This is the newest version.")
                UpdateState.CheckFailed -> Note("Could not look for updates. Is the phone's internet on?")
                else -> Unit
            }
            RainbowButton("CHECK FOR UPDATES", onClick = updater::check)
        }
        UpdateState.Checking -> Note("Looking for updates")
        is UpdateState.Available -> {
            Note(listOf("Version ${update.release.version} is available.", update.release.notes).joinToString(" ").trim())
            update.problem?.let { Text(it, Modifier.padding(vertical = 4.dp), color = Palette.warn, fontSize = 13.sp) }
            ButtonRow {
                RainbowButton("UPDATE TO ${update.release.version}", on = true) { updater.install(update.release) }
                if (update.problem != null) RainbowButton("DOWNLOAD IN THE BROWSER") { openLink(context, update.release.apk) }
            }
        }
        is UpdateState.Downloading -> Note("Downloading version ${update.release.version}: ${update.percent}%")
        is UpdateState.Confirming -> {
            Note("Android now asks whether to install version ${update.release.version}. The app restarts after that.")
            RainbowButton("ASK AGAIN") { updater.askAgain() }
        }
    }
}

const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"

fun openLink(context: Context, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
    } catch (_: ActivityNotFoundException) {
        // No browser or map app on this phone: nothing useful to do.
    }
}
