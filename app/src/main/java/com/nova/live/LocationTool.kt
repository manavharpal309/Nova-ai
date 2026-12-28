package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object LocationTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun current(context: Context, args: JSONObject): JSONObject {
        val fine = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Location permission is off. Ask the user to allow Location permission on the prompt that just opened, then try again."
                )
                .put("needs_location_permission", true)
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return fail("Location service unavailable")
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        val enabled = providers.filter { p ->
            try {
                lm.isProviderEnabled(p)
            } catch (_: Throwable) {
                false
            }
        }
        if (enabled.isEmpty()) {
            return fail("Location (GPS) is off. Ask the user to turn on Location in phone settings, then try again.")
        }
        var best: Location? = null
        for (p in providers) {
            val loc = try {
                lm.getLastKnownLocation(p)
            } catch (_: Throwable) {
                null
            }
            if (loc != null && (best == null || loc.time > best.time)) best = loc
        }
        val now = System.currentTimeMillis()
        val fresh = best != null && now - best.time <= 120_000L
        if (!fresh) {
            val provider = when {
                fine && LocationManager.GPS_PROVIDER in enabled -> LocationManager.GPS_PROVIDER
                LocationManager.NETWORK_PROVIDER in enabled -> LocationManager.NETWORK_PROVIDER
                else -> enabled.first()
            }
            val fetched = requestSingle(lm, provider)
            if (fetched != null && (best == null || fetched.time >= best.time)) best = fetched
        }
        val loc = best ?: return fail("Could not get a location fix. Make sure Location is on and try again.")
        val lat = loc.latitude
        val lon = loc.longitude
        val acc = if (loc.hasAccuracy()) " ±${loc.accuracy.toInt()}m" else ""
        val address = reverseGeocode(context, lat, lon)
        val text = if (address.isNotBlank()) {
            "$address (lat $lat, lon $lon$acc)"
        } else {
            "lat $lat, lon $lon$acc"
        }
        return ok(text)
    }

    private fun requestSingle(lm: LocationManager, provider: String): Location? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val latch = CountDownLatch(1)
            val ref = AtomicReference<Location?>()
            val executor = Executors.newSingleThreadExecutor()
            val cancel = CancellationSignal()
            try {
                lm.getCurrentLocation(provider, cancel, executor) { loc ->
                    ref.set(loc)
                    latch.countDown()
                }
                latch.await(9, TimeUnit.SECONDS)
            } catch (_: Throwable) {
            } finally {
                try {
                    cancel.cancel()
                } catch (_: Throwable) {
                }
                executor.shutdownNow()
            }
            return ref.get()
        }
        val latch = CountDownLatch(1)
        val ref = AtomicReference<Location?>()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                ref.set(location)
                latch.countDown()
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }

            override fun onProviderEnabled(provider: String) {
            }

            override fun onProviderDisabled(provider: String) {
            }
        }
        return try {
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            latch.await(9, TimeUnit.SECONDS)
            ref.get()
        } catch (_: Throwable) {
            null
        } finally {
            try {
                lm.removeUpdates(listener)
            } catch (_: Throwable) {
            }
        }
    }

    private fun reverseGeocode(context: Context, lat: Double, lon: Double): String {
        return try {
            if (!Geocoder.isPresent()) return ""
            @Suppress("DEPRECATION")
            val list = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 1)
            val addr: Address? = list?.firstOrNull()
            if (addr == null) {
                ""
            } else {
                val parts = mutableListOf<String>()
                for (i in 0..addr.maxAddressLineIndex) {
                    val line = addr.getAddressLine(i)?.trim().orEmpty()
                    if (line.isNotEmpty()) parts.add(line)
                }
                if (parts.isEmpty()) {
                    listOfNotNull(addr.locality, addr.adminArea, addr.postalCode, addr.countryName)
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                } else {
                    parts.joinToString(", ")
                }
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
