package com.sharedshoppinglists.app.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import android.os.CancellationSignal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Ubicacion actual sin Google Play Services (LocationManager del sistema). */
object CurrentLocation {

    fun hasPermission(context: Context): Boolean = coarse(context) || fine(context)

    /** Si el usuario solo dio la ubicacion aproximada (Android 12+), las distancias son estimadas. */
    fun isApproximate(context: Context): Boolean = coarse(context) && !fine(context)

    private fun fine(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun coarse(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Una ubicacion reciente (de menos de 10 minutos) o una nueva; null si no se pudo en 20 segundos. */
    @SuppressLint("MissingPermission")
    suspend fun get(context: Context): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            if (fine(context) && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
        }
        if (providers.isEmpty()) return null
        val recent = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }
            .minByOrNull { it.accuracy }
        if (recent != null) return recent
        // Se pide a todos a la vez y gana el primero que contesta: segun el telefono y donde este, a veces
        // la red no da nada (sin datos) y a veces el GPS tarda (adentro de un edificio).
        return withTimeoutOrNull(20_000) {
            val first = CompletableDeferred<Location>()
            val signals = providers.map { provider ->
                CancellationSignal().also { signal ->
                    LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(context)) { loc ->
                        if (loc != null) first.complete(loc)
                    }
                }
            }
            try { first.await() } finally { signals.forEach { it.cancel() } }
        }
    }
}
