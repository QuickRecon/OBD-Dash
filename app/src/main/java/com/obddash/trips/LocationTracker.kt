package com.obddash.trips

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

/** A GPS position for the trip log. */
data class Fix(val lat: Double, val lon: Double)

/**
 * Follows the phone's GPS while a trip records, so the trip can be drawn on a map.
 * Uses the platform [LocationManager] directly (no Play Services needed). Does nothing
 * without location permission.
 */
class LocationTracker(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var last: Location? = null
    private var running = false

    private val listener = LocationListener { loc ->
        // Ignore wild fixes (e.g. cell-tower only) that would zig-zag the route.
        if (!loc.hasAccuracy() || loc.accuracy <= MAX_ACCURACY_M) last = loc
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running || manager == null || !hasPermission()) return
        try {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (manager.allProviders.contains(provider)) {
                    manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                }
            }
            running = true
        } catch (e: Exception) {
            Log.w("LocationTracker", "Couldn't start location updates", e)
        }
    }

    fun stop() {
        if (!running) return
        runCatching { manager?.removeUpdates(listener) }
        running = false
        last = null
    }

    /** The latest position if it's fresh (under 5 s old); null otherwise. */
    fun current(): Fix? {
        val l = last ?: return null
        val ageMs = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        return if (ageMs <= MAX_AGE_MS) Fix(l.latitude, l.longitude) else null
    }

    private companion object {
        const val MAX_ACCURACY_M = 50f
        const val MAX_AGE_MS = 5000L
    }
}
