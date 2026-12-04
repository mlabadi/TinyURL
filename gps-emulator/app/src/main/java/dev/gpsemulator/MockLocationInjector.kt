package dev.gpsemulator

import android.annotation.SuppressLint
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.LocationServices

/**
 * Pushes fake fixes to the platform test providers (GPS, network and, on Android 12+, fused)
 * and to Google Play services' fused provider.
 *
 * [start] throws SecurityException if this app is not selected as the mock location app.
 */
class MockLocationInjector(context: Context) {
    private val lm = context.getSystemService(LocationManager::class.java)
    private val fused = LocationServices.getFusedLocationProviderClient(context)

    private val providers = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    }
    private val active = mutableListOf<String>()
    private var fusedMock = false

    @SuppressLint("MissingPermission")
    fun start() {
        for (p in providers) {
            runCatching { lm.removeTestProvider(p) } // clear a provider left over from a crash
            try {
                addTestProvider(p)
                lm.setTestProviderEnabled(p, true)
                active += p
            } catch (e: SecurityException) {
                stop()
                throw e // not the selected mock location app
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Provider $p not available on this device", e)
            }
        }
        try {
            fused.setMockMode(true)
                .addOnSuccessListener { fusedMock = true }
                .addOnFailureListener { Log.w(TAG, "Fused mock mode unavailable", it) }
        } catch (e: Exception) {
            Log.w(TAG, "Play services fused provider unavailable", e) // e.g. no Play services
        }
    }

    @SuppressLint("MissingPermission")
    fun push(fix: Fix, accuracyM: Float) {
        for (p in active) {
            runCatching { lm.setTestProviderLocation(p, toLocation(p, fix, accuracyM)) }
                .onFailure { Log.w(TAG, "setTestProviderLocation($p) failed", it) }
        }
        if (fusedMock) {
            runCatching { fused.setMockLocation(toLocation("fused", fix, accuracyM)) }
                .onFailure { Log.w(TAG, "Fused setMockLocation failed", it) }
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        for (p in active) {
            runCatching { lm.setTestProviderEnabled(p, false) }
            runCatching { lm.removeTestProvider(p) }
        }
        active.clear()
        if (fusedMock) runCatching { fused.setMockMode(false) }
        fusedMock = false
    }

    private fun addTestProvider(p: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val props = ProviderProperties.Builder()
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setHasSatelliteRequirement(p == LocationManager.GPS_PROVIDER)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build()
            lm.addTestProvider(p, props)
        } else {
            @Suppress("DEPRECATION")
            lm.addTestProvider(
                p, false, p == LocationManager.GPS_PROVIDER, false, false,
                true, true, true, Criteria.POWER_LOW, Criteria.ACCURACY_FINE,
            )
        }
    }

    private fun toLocation(provider: String, fix: Fix, accuracyM: Float) = Location(provider).apply {
        latitude = fix.point.lat
        longitude = fix.point.lon
        altitude = fix.point.alt
        accuracy = accuracyM
        speed = fix.speedMps
        bearing = fix.bearingDeg
        time = System.currentTimeMillis()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        verticalAccuracyMeters = accuracyM * 1.5f
        speedAccuracyMetersPerSecond = 0.5f
        bearingAccuracyDegrees = 5f
    }

    private companion object {
        const val TAG = "MockLocationInjector"
    }
}
