package com.example.weatherdiorama

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper

/**
 * Best-effort coarse location: return the freshest last-known fix instantly if
 * there is one, otherwise request a single fresh update. Shared by the Activity
 * and the live-wallpaper service. Callers must hold a location permission — this
 * is annotated [SuppressLint] because the permission is checked at the call site.
 */
@SuppressLint("MissingPermission")
internal fun requestLocationFix(ctx: Context, onResult: (Double, Double) -> Unit) {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
    val providers = listOf(
        LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER
    )
    var best: Location? = null
    for (p in providers) {
        if (runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)) {
            val l = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            if (l != null && (best == null || l.time > best!!.time)) best = l
        }
    }
    best?.let { onResult(it.latitude, it.longitude); return }

    val provider = when {
        runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
            LocationManager.NETWORK_PROVIDER
        runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
            LocationManager.GPS_PROVIDER
        else -> return
    }
    val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            onResult(loc.latitude, loc.longitude)
            runCatching { lm.removeUpdates(this) }
        }
        override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }
    runCatching { lm.requestSingleUpdate(provider, listener, Looper.getMainLooper()) }
}
