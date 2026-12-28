package com.aim.recorder.capture

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import androidx.core.content.ContextCompat
import com.aim.recorder.storage.RecordingLocation
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Strictly opt-in, zero-Play-Services one-shot location & reverse-geocode resolver.
 *
 * Only invoked once when a recording starts and [optInGeotagging] is enabled.
 * Zero background GPS polling when idle.
 */
object OneShotLocationResolver {

    private const val TAG = "OneShotLocation"
    private const val FRESH_LOCATION_MAX_AGE_MS = 15 * 60 * 1_000L

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun resolveOneShot(context: Context): RecordingLocation? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null

        val bestLastKnown = findBestLastKnown(lm)
        val nowMs = System.currentTimeMillis()
        val chosen = if (bestLastKnown != null && (nowMs - bestLastKnown.time) <= FRESH_LOCATION_MAX_AGE_MS) {
            bestLastKnown
        } else {
            requestFreshOneShot(context, lm) ?: bestLastKnown
        } ?: return null

        val label = reverseGeocodeLabel(context, chosen.latitude, chosen.longitude)
        return RecordingLocation(
            lat = chosen.latitude,
            lon = chosen.longitude,
            accuracyM = if (chosen.hasAccuracy()) chosen.accuracy else null,
            label = label
        )
    }

    @SuppressLint("MissingPermission")
    private fun findBestLastKnown(lm: LocationManager): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        return best
    }

    @SuppressLint("MissingPermission")
    private fun requestFreshOneShot(context: Context, lm: LocationManager): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val provider = when {
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> return null
        }

        val resultRef = AtomicReference<Location?>(null)
        val latch = CountDownLatch(1)
        val cancelSignal = CancellationSignal()
        return try {
            lm.getCurrentLocation(
                provider,
                cancelSignal,
                ContextCompat.getMainExecutor(context)
            ) { loc ->
                resultRef.set(loc)
                latch.countDown()
            }
            if (!latch.await(2_500L, TimeUnit.MILLISECONDS)) {
                cancelSignal.cancel()
            }
            resultRef.get()
        } catch (t: Throwable) {
            Log.w(TAG, "One-shot location failed: ${t.message}")
            null
        }
    }

    private fun reverseGeocodeLabel(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val labelRef = AtomicReference<String?>(null)
                val latch = CountDownLatch(1)
                geocoder.getFromLocation(lat, lon, 1) { addresses ->
                    val addr = addresses.firstOrNull()
                    labelRef.set(formatAddressLabel(addr))
                    latch.countDown()
                }
                latch.await(1_500L, TimeUnit.MILLISECONDS)
                labelRef.get()
            } else {
                @Suppress("DEPRECATION")
                val addr = geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                formatAddressLabel(addr)
            }
        }.getOrNull()
    }

    private fun formatAddressLabel(addr: android.location.Address?): String? {
        if (addr == null) return null
        val parts = listOfNotNull(
            addr.thoroughfare?.takeIf { it.isNotBlank() },
            addr.locality?.takeIf { it.isNotBlank() },
            addr.adminArea?.takeIf { it.isNotBlank() }
        )
        return parts.joinToString(", ").takeIf { it.isNotBlank() }
    }
}
