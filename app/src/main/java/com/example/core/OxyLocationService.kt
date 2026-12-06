package com.example.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private const val TAG = "OxyLocationService"
private const val RECENT_FIX_MAX_AGE_MS = 90_000L

data class UserLocationFix(
    val latitude: Double,
    val longitude: Double,
    val label: String = "",
    val isApproximate: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun isFresh(maxAgeMs: Long = 5 * 60 * 1000L): Boolean {
        return (System.currentTimeMillis() - timestampMs) <= maxAgeMs
    }
}

object OxyLocationService {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasPreciseLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isLocationEnabled(context: Context): Boolean {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { manager.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        }
    }

    fun openLocationSettings(context: Context): Boolean {
        return runCatching {
            val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(context: Context): UserLocationFix? = withContext(Dispatchers.IO) {
        if (!hasLocationPermission(context)) return@withContext null

        val appCtx = context.applicationContext
        val isApprox = !hasPreciseLocationPermission(appCtx)
        val priority = if (isApprox) {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        } else {
            Priority.PRIORITY_HIGH_ACCURACY
        }

        // 0. Instant check: reuse very fresh fused lastLocation (<= 90s old & accurate) for zero-wait UX
        val lastFused: Location? = try {
            val client = LocationServices.getFusedLocationProviderClient(appCtx)
            withTimeoutOrNull(1_500L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    client.lastLocation
                        .addOnSuccessListener { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(null)
                        }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Fused lastLocation unavailable: ${t.message}")
            null
        }

        if (lastFused != null && isValidCoord(lastFused)) {
            val ageMs = (System.currentTimeMillis() - lastFused.time).coerceAtLeast(0L)
            val accurateEnough = !lastFused.hasAccuracy() || lastFused.accuracy <= 350f
            if (ageMs <= RECENT_FIX_MAX_AGE_MS && accurateEnough) {
                return@withContext UserLocationFix(
                    latitude = lastFused.latitude,
                    longitude = lastFused.longitude,
                    isApproximate = isApprox
                )
            }
        }

        // 1. Fresh fix from Google Play Services FusedLocationProviderClient
        val currentFix: Location? = try {
            val client = LocationServices.getFusedLocationProviderClient(appCtx)
            withTimeoutOrNull(6_500L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val tokenSource = CancellationTokenSource()
                    cont.invokeOnCancellation { runCatching { tokenSource.cancel() } }
                    client.getCurrentLocation(priority, tokenSource.token)
                        .addOnSuccessListener { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                        .addOnFailureListener { err ->
                            Log.w(TAG, "Fused getCurrentLocation failed: ${err.message}")
                            if (cont.isActive) cont.resume(null)
                        }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "FusedLocationProvider unavailable: ${t.message}")
            null
        }

        if (currentFix != null && isValidCoord(currentFix)) {
            return@withContext UserLocationFix(
                latitude = currentFix.latitude,
                longitude = currentFix.longitude,
                isApproximate = isApprox
            )
        }

        // 2. Fallback to Android LocationManager active single fix (API 30+) — works indoors & without GMS
        val manager = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProviders = buildList {
                if (runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.NETWORK_PROVIDER)
                }
                if (!isApprox && runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.GPS_PROVIDER)
                }
            }
            for (provider in activeProviders) {
                val activeLoc = try {
                    withTimeoutOrNull(4_000L) {
                        suspendCancellableCoroutine<Location?> { cont ->
                            val cancelSignal = CancellationSignal()
                            cont.invokeOnCancellation { runCatching { cancelSignal.cancel() } }
                            manager.getCurrentLocation(
                                provider,
                                cancelSignal,
                                appCtx.mainExecutor
                            ) { loc ->
                                if (cont.isActive) cont.resume(loc)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "LocationManager.getCurrentLocation($provider) failed: ${t.message}")
                    null
                }
                if (activeLoc != null && isValidCoord(activeLoc)) {
                    return@withContext UserLocationFix(
                        latitude = activeLoc.latitude,
                        longitude = activeLoc.longitude,
                        isApproximate = isApprox || provider == LocationManager.NETWORK_PROVIDER
                    )
                }
            }
        }

        // 3. Fallback to older fused lastLocation if valid
        if (lastFused != null && isValidCoord(lastFused)) {
            return@withContext UserLocationFix(
                latitude = lastFused.latitude,
                longitude = lastFused.longitude,
                isApproximate = isApprox
            )
        }

        // 4. Final fallback to Android LocationManager lastKnownLocation (GPS / Network / Passive)
        if (manager == null) return@withContext null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        val bestFallback = providers
            .mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (_: Throwable) {
                    null
                }
            }
            .filter { isValidCoord(it) }
            .maxByOrNull { it.time }

        bestFallback?.let { loc ->
            UserLocationFix(
                latitude = loc.latitude,
                longitude = loc.longitude,
                isApproximate = isApprox
            )
        }
    }

    /**
     * Device-native Android Geocoder fallback when Nominatim reverse-geocoding is unreachable or rate-limited.
     */
    @Suppress("DEPRECATION")
    suspend fun reverseGeocodeWithDeviceGeocoder(
        context: Context,
        lat: Double,
        lon: Double
    ): String = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext ""
        try {
            val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
            val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(3_000L) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocation(lat, lon, 1) { list ->
                            if (cont.isActive) cont.resume(list.firstOrNull())
                        }
                    }
                }
            } else {
                geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
            } ?: return@withContext ""

            val primary = address.subLocality?.takeIf { it.isNotBlank() }
                ?: address.thoroughfare?.takeIf { it.isNotBlank() }
                ?: address.featureName?.takeIf { it.isNotBlank() && !it.all { c -> c.isDigit() } }
                ?: ""
            val city = address.locality?.takeIf { it.isNotBlank() }
                ?: address.subAdminArea?.takeIf { it.isNotBlank() }
                ?: address.adminArea?.takeIf { it.isNotBlank() }
                ?: ""
            listOf(primary, city)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
        } catch (t: Throwable) {
            Log.w(TAG, "Device Geocoder fallback failed: ${t.message}")
            ""
        }
    }

    internal fun isValidCoord(location: Location): Boolean {
        return isValidLatLon(location.latitude, location.longitude)
    }

    internal fun isValidLatLon(lat: Double, lon: Double): Boolean {
        if (lat.isNaN() || lon.isNaN() || !lat.isFinite() || !lon.isFinite()) return false
        if (lat == 0.0 && lon == 0.0) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }
}
