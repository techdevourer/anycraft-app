package com.techdevourer.anycraft.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the phone is. It only listens while the map is open. */
class PhoneLocation(private val context: Context) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _location = MutableStateFlow<Location?>(null)
    val location: StateFlow<Location?> = _location.asStateFlow()

    // LocationListenerCompat supplies the callbacks that Android 8 to 10 would otherwise crash without.
    private val listener: LocationListener = LocationListenerCompat { new ->
        val old = _location.value
        val better = old == null || new.accuracy <= old.accuracy ||
            new.elapsedRealtimeNanos - old.elapsedRealtimeNanos > KEEP_BETTER_NS
        if (better) _location.value = new
    }

    val allowed: Boolean
        get() = PERMISSIONS.any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    @SuppressLint("MissingPermission") // checked by "allowed"
    fun start() {
        if (!allowed) return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            // With only the approximate permission, or on a phone without that sensor, one of them can refuse.
            runCatching {
                manager.getLastKnownLocation(provider)?.let(listener::onLocationChanged)
                manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
        }
    }

    fun stop() = manager.removeUpdates(listener)

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        private const val KEEP_BETTER_NS = 8_000_000_000L
    }
}
