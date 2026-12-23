package com.techdevourer.anycraft

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.GeomagneticField
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.techdevourer.anycraft.audio.SoundPlayer
import com.techdevourer.anycraft.map.GeoPoint
import com.techdevourer.anycraft.map.PhoneLocation
import com.techdevourer.anycraft.map.TileStore
import com.techdevourer.anycraft.proto.Status
import com.techdevourer.anycraft.update.UpdateState
import com.techdevourer.anycraft.update.Updater
import com.techdevourer.anycraft.usb.UsbTransport
import com.techdevourer.anycraft.video.VideoFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Why there is no USB link yet, for the start screen. */
sealed interface UsbState {
    data object Unplugged : UsbState
    data object NeedsPermission : UsbState
    data object Open : UsbState
    data class Failed(val reason: String) : UsbState
}

/** The craft's last known position and when it was there (System.currentTimeMillis). */
data class CraftPlace(val point: GeoPoint, val at: Long)

class CraftViewModel(app: Application) : AndroidViewModel(app) {
    private val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
    private val sound = SoundPlayer()
    val video = VideoFeed()
    val session = Session(video::offer, sound::play, ::magneticDeclination, SystemClock::elapsedRealtime)
    val tiles = TileStore(app)
    val phoneLocation = PhoneLocation(app)
    val updater = Updater(app, viewModelScope)

    private val saved = app.getSharedPreferences("craft", Context.MODE_PRIVATE)
    private val _place = MutableStateFlow(loadPlace())
    val place: StateFlow<CraftPlace?> = _place.asStateFlow()
    private var savedAt = 0L

    private val _usbState = MutableStateFlow<UsbState>(UsbState.Unplugged)
    val usbState: StateFlow<UsbState> = _usbState.asStateFlow()

    private var transport: UsbTransport? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            when (intent.action) {
                ACTION_PERMISSION -> lookForController(ask = false)
                UsbManager.ACTION_USB_DEVICE_DETACHED ->
                    if (device == null || UsbTransport.isController(device)) unplugged()
            }
        }
    }

    init {
        val filter = IntentFilter(ACTION_PERMISSION).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                session.tick()
                delay(Session.TICK_MS)
            }
        }
        viewModelScope.launch { updater.map.collect(tiles::use) }
        viewModelScope.launch {
            // Said once, on the driving screen. The start screen has a button for it.
            combine(updater.state, session.state) { update, now ->
                (update as? UpdateState.Available)?.release?.version?.takeIf { now.ready }
            }.filterNotNull().distinctUntilChanged().collect { session.say("AnyCraft $it is available. Open SETUP, then APP.") }
        }
        viewModelScope.launch { session.state.collect { it.status?.let(::rememberPlace) } }
    }

    /** Connects when the controller is plugged in. With [ask], Android may show its permission question. */
    fun lookForController(ask: Boolean) {
        if (transport != null) return
        val device = UsbTransport.find(usb)
        when {
            device == null -> _usbState.value = UsbState.Unplugged
            usb.hasPermission(device) -> open(device)
            else -> {
                _usbState.value = UsbState.NeedsPermission
                if (ask) requestPermission(device)
            }
        }
    }

    private fun requestPermission(device: UsbDevice) {
        // Android fills in the answer, so this intent has to be changeable; naming the package keeps it private.
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(ACTION_PERMISSION).setPackage(getApplication<Application>().packageName)
        usb.requestPermission(device, PendingIntent.getBroadcast(getApplication(), 0, intent, flags))
    }

    private fun open(device: UsbDevice) {
        try {
            var opened: UsbTransport? = null
            opened = UsbTransport.open(
                usb, device,
                onBytes = session::onBytes,
                onClosed = { reason -> viewModelScope.launch { closed(opened, reason) } },
            )
            transport = opened
            _usbState.value = UsbState.Open
            session.attach(opened)
        } catch (e: Exception) {
            _usbState.value = UsbState.Failed(e.message ?: "The USB port did not open")
        }
    }

    /** The port failed by itself, for example because the controller restarted. */
    private fun closed(which: UsbTransport?, reason: String?) {
        if (which == null || which !== transport) return
        transport = null
        session.detach(which)
        _usbState.value = UsbState.Failed(reason ?: "The USB port closed")
        viewModelScope.launch {
            delay(REOPEN_AFTER_MS)
            lookForController(ask = false)
        }
    }

    private fun unplugged() {
        val old = transport
        transport = null
        old?.close()
        session.detach(null)
        video.clear()
        _usbState.value = UsbState.Unplugged
    }

    /** Keeps the newest position on the phone, so a lost craft can still be found after a restart. */
    private fun rememberPlace(status: Status) {
        val craft = status.craft
        val fixAge = craft.fixAgeMs ?: return
        val craftAge = status.craftAgeMs ?: return
        if (fixAge >= LONGEST_FIX_AGE_MS || craftAge >= LONGEST_CRAFT_AGE_MS) return // the counters stop there
        val now = System.currentTimeMillis()
        val at = now - fixAge - craftAge
        val old = _place.value
        // A stored time in the future means the phone's clock was changed.
        if (old != null && old.at <= now && at < old.at + NEWER_BY_MS) return
        val new = CraftPlace(GeoPoint(craft.latitude, craft.longitude), at)
        _place.value = new
        if (new.at - savedAt >= SAVE_EVERY_MS) savePlace()
    }

    private fun savePlace() {
        val place = _place.value ?: return
        savedAt = place.at
        saved.edit()
            .putString("latitude", place.point.latitude.toString())
            .putString("longitude", place.point.longitude.toString())
            .putLong("at", place.at)
            .apply()
    }

    private fun loadPlace(): CraftPlace? {
        val latitude = saved.getString("latitude", null)?.toDoubleOrNull() ?: return null
        val longitude = saved.getString("longitude", null)?.toDoubleOrNull() ?: return null
        return CraftPlace(GeoPoint(latitude, longitude), saved.getLong("at", 0))
    }

    fun onVisible() {
        sound.start()
        session.setActive(true)
        lookForController(ask = true)
        if (!BuildConfig.DEBUG) updater.checkSometimes()
    }

    fun onHidden() {
        session.setActive(false)
        sound.stop()
        savePlace()
    }

    override fun onCleared() {
        getApplication<Application>().unregisterReceiver(receiver)
        updater.close()
        unplugged()
    }

    private companion object {
        const val ACTION_PERMISSION = "com.techdevourer.anycraft.USB_PERMISSION"
        const val REOPEN_AFTER_MS = 1000L
        const val LONGEST_FIX_AGE_MS = 6_500_000L
        const val LONGEST_CRAFT_AGE_MS = 65_000L
        const val NEWER_BY_MS = 150L
        const val SAVE_EVERY_MS = 5000L

        fun magneticDeclination(latitude: Double, longitude: Double, altitudeM: Int): Double = GeomagneticField(
            latitude.toFloat(), longitude.toFloat(), altitudeM.toFloat(), System.currentTimeMillis(),
        ).declination.toDouble()
    }
}
