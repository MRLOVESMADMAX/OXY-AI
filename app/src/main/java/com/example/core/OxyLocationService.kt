package com.example.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "OxyLocationService"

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

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(context: Context): UserLocationFix? = withContext(Dispatchers.IO) {
        if (!hasLocationPermission(context)) return@withContext null

        val isApprox = !hasPreciseLocationPermission(context)
        val priority = if (isApprox) {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        } else {
            Priority.PRIORITY_HIGH_ACCURACY
        }

        // 1. Fresh fix from Google Play Services FusedLocationProviderClient
        val currentFix: Location? = runCatching {
            val client = LocationServices.getFusedLocationProviderClient(context)
            withTimeoutOrNull(5_500L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val tokenSource = CancellationTokenSource()
                    cont.invokeOnCancellation { tokenSource.cancel() }
                    client.getCurrentLocation(priority, tokenSource.token)
                        .addOnSuccessListener { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                        .addOnFailureListener { err ->
                            Log.w(TAG, "getCurrentLocation failed: ${err.message}")
                            if (cont.isActive) cont.resume(null)
                        }
                }
            }
        }.getOrNull()

        if (currentFix != null && isValidCoord(currentFix)) {
            return@withContext UserLocationFix(
                latitude = currentFix.latitude,
                longitude = currentFix.longitude,
                isApproximate = isApprox
            )
        }

        // 2. Last known fix from FusedLocationProviderClient
        val lastFused: Location? = runCatching {
            val client = LocationServices.getFusedLocationProviderClient(context)
            withTimeoutOrNull(2_000L) {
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
        }.getOrNull()

        if (lastFused != null && isValidCoord(lastFused)) {
            return@withContext UserLocationFix(
                latitude = lastFused.latitude,
                longitude = lastFused.longitude,
                isApproximate = isApprox
            )
        }

        // 3. Fallback to Android LocationManager (GPS / Network / Passive)
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        val bestFallback = providers
            .mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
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

    private fun isValidCoord(location: Location): Boolean {
        val lat = location.latitude
        val lon = location.longitude
        if (lat.isNaN() || lon.isNaN()) return false
        if (lat == 0.0 && lon == 0.0) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }
}
