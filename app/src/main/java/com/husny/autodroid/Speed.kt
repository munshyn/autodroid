package com.husny.autodroid

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper

/** Tells by the phone's GPS whether the car drives: Android Auto gives a car's own speed only to apps from the Play Store. */
internal class Speed(private val ctx: Context, private val changed: () -> Unit) {
    private val gps = ctx.getSystemService(LocationManager::class.java)
    private var last: Location? = null
    private var on = false
    var driving = false
        private set

    private val listener = LocationListener { here ->
        val before = last
        last = here
        speed(here, before)?.let { now -> drives(driving, now).let { if (it != driving) { driving = it; changed() } } }
    }

    // Not every GPS chip tells the speed: then by the way since the last time.
    private fun speed(here: Location, before: Location?): Float? {
        if (here.hasSpeed()) return here.speed
        val seconds = (here.elapsedRealtimeNanos - (before ?: return null).elapsedRealtimeNanos) / 1e9f
        return if (seconds > 0) here.distanceTo(before) / seconds else null
    }

    /** Without the permission, which only the phone can ask for, it never drives. */
    fun watch(wanted: Boolean) {
        val may = wanted && ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (may == on) return
        on = may
        if (may) runCatching { gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, listener, Looper.getMainLooper()) }
        else {
            gps.removeUpdates(listener)
            last = null
            driving = false
        }
    }

    companion object {
        /** Off at 7 km/h, standing again under 2: a queue of cars doesn't make it flicker. In metres per second. */
        fun drives(before: Boolean, speed: Float) = speed > 2 || before && speed >= 0.5f
    }
}
