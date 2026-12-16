package com.lyne.adas.l1.sensors

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.lyne.adas.l1.logging.Log

/**
 * GPS speed via FusedLocationProvider with direct [LocationManager.GPS_PROVIDER] fallback
 * for Android head units without Google Play Services.
 */
class LocationProvider(private val context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context)
    private val sysLm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    @Volatile private var rawSpeedMps: Float = Float.NaN
    @Volatile private var lastFixMs = 0L

    val speedMps: Float
        get() = if (android.os.SystemClock.elapsedRealtime() - lastFixMs > 3000L) Float.NaN else rawSpeedMps

    val estimator = SpeedEstimator()

    val fusedSpeedMps: Float get() = estimator.speedMps(android.os.SystemClock.elapsedRealtime())

    val speedEstimated: Boolean get() = estimator.isEstimated(android.os.SystemClock.elapsedRealtime())

    @Volatile var longAccel: Float = Float.NaN
        private set
    val speedKph: Float get() = if (speedMps.isNaN()) Float.NaN else speedMps * 3.6f
    @Volatile var hasFix: Boolean = false
        private set
    @Volatile private var started = false
    @Volatile var latitude: Double = Double.NaN
        private set
    @Volatile var longitude: Double = Double.NaN
        private set

    private fun onNewLocation(loc: Location) {
        val now = android.os.SystemClock.elapsedRealtime()
        val sAcc = if (android.os.Build.VERSION.SDK_INT >= 26 && loc.hasSpeedAccuracy()) loc.speedAccuracyMetersPerSecond else Float.NaN
        val hAcc = if (loc.hasAccuracy()) loc.accuracy else Float.NaN
        if (loc.hasSpeed() && usable(sAcc, hAcc)) {
            val prev = rawSpeedMps
            val dt = (now - lastFixMs) / 1000f
            val v = plausible(prev, loc.speed, dt)
            longAccel = if (!prev.isNaN() && dt in 0.2f..3f) (v - prev) / dt else Float.NaN
            rawSpeedMps = v
            lastFixMs = now
            estimator.onGps(now, v)
        }
        latitude = loc.latitude
        longitude = loc.longitude
        hasFix = true
    }

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { onNewLocation(it) }
        }
    }

    private val lmListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onNewLocation(location)
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun gpsState(): com.lyne.adas.l1.perf.GpsState {
        if (!hasPermission()) return com.lyne.adas.l1.perf.GpsState.NO_PERMISSION
        val on = try { sysLm == null || androidx.core.location.LocationManagerCompat.isLocationEnabled(sysLm) } catch (_: Throwable) { true }
        if (!on) return com.lyne.adas.l1.perf.GpsState.OFF
        val fresh = !fusedSpeedMps.isNaN()
        return if (fresh) com.lyne.adas.l1.perf.GpsState.OK else com.lyne.adas.l1.perf.GpsState.NO_FIX
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (!hasPermission()) { Log.i(TAG, "location permission absent; speed disabled"); return }
        if (started) return
        started = true
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        try {
            client.requestLocationUpdates(req, callback, context.mainLooper)
        } catch (t: Throwable) {
            Log.w(TAG, "Fused requestLocationUpdates unavailable, relying on GPS_PROVIDER", t)
        }
        try {
            if (sysLm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                sysLm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, lmListener, context.mainLooper)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "GPS_PROVIDER requestLocationUpdates failed", t)
        }
    }

    fun stop() {
        try { client.removeLocationUpdates(callback) } catch (_: Throwable) {}
        try { sysLm?.removeUpdates(lmListener) } catch (_: Throwable) {}
        started = false
        hasFix = false
        estimator.reset()
    }

    companion object {
        private const val TAG = "LocationProvider"
        const val MAX_SPEED_ACC_MPS = 2.5f
        const val MAX_H_ACC_M = 35f
        const val MAX_ACCEL_MPS2 = 4.5f
        const val MAX_DECEL_MPS2 = 10f

        internal fun usable(speedAccMps: Float, hAccM: Float): Boolean =
            !(speedAccMps > MAX_SPEED_ACC_MPS) && !(hAccM > MAX_H_ACC_M)

        internal fun plausible(prev: Float, v: Float, dtS: Float): Float {
            if (prev.isNaN() || dtS !in 0.05f..3f) return v
            return v.coerceIn(prev - MAX_DECEL_MPS2 * dtS, prev + MAX_ACCEL_MPS2 * dtS).coerceAtLeast(0f)
        }
    }
}
