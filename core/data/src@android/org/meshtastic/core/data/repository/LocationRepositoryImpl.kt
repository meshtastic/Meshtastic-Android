/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.core.data.repository

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.Application
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresPermission
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.core.location.altitude.AltitudeConverterCompat
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.GnssFix
import org.meshtastic.core.repository.Location
import org.meshtastic.core.repository.LocationRepository
import org.meshtastic.core.repository.PlatformAnalytics
import android.location.Location as AndroidLocation

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class LocationRepositoryImpl(
    private val context: Application,
    private val locationManager: Lazy<LocationManager>,
    private val analytics: PlatformAnalytics,
    private val dispatchers: CoroutineDispatchers,
    private val fused: FusedLocationClient,
) : LocationRepository {

    companion object {
        private const val DEFAULT_INTERVAL_MS = 30_000L
        private const val MIN_DISTANCE_METERS = 0f
        private const val API_LEVEL_31 = 31
        private const val API_LEVEL_30 = 30

        /** NMEA stamped further than this from a fix's time does not describe that fix. */
        private const val NMEA_FRESH_MS = 5_000L
    }

    /** Status of whether the app is actively subscribed to location changes. */
    private val _receivingLocationUpdates: MutableStateFlow<Boolean> = MutableStateFlow(false)
    override val receivingLocationUpdates: StateFlow<Boolean>
        get() = _receivingLocationUpdates

    @RequiresPermission(anyOf = [ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION])
    private fun LocationManager.requestLocationUpdates(): Flow<Location> = callbackFlow {
        val locationRequest =
            LocationRequestCompat.Builder(DEFAULT_INTERVAL_MS)
                .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                .build()

        // Satellites and dilution of precision exist only in the receiver's NMEA, which needs a precise grant.
        val nmea = NmeaTracker()
        val nmeaListener = OnNmeaMessageListener { message, timestamp -> nmea.accept(message, timestamp) }
        val nmeaListening = addNmea(nmeaListener)

        val onFix: (AndroidLocation) -> Unit = { location ->
            if (location.hasAltitude() && !LocationCompat.hasMslAltitude(location)) {
                @Suppress("TooGenericExceptionCaught")
                try {
                    AltitudeConverterCompat.addMslAltitudeToLocation(context, location)
                } catch (e: Exception) {
                    Logger.e(e) { "addMslAltitudeToLocation() failed" }
                }
            }
            trySend(location.toLocation(nmea.fresh(location.time, NMEA_FRESH_MS)))
        }
        val locationListener = LocationListenerCompat { onFix(it) }

        val providerList = buildList {
            val providers = allProviders
            if (Build.VERSION.SDK_INT >= API_LEVEL_31 && LocationManager.FUSED_PROVIDER in providers) {
                add(LocationManager.FUSED_PROVIDER)
            } else {
                if (LocationManager.GPS_PROVIDER in providers) add(LocationManager.GPS_PROVIDER)
                if (LocationManager.NETWORK_PROVIDER in providers) add(LocationManager.NETWORK_PROVIDER)
            }
        }

        Logger.i {
            "Starting location updates with $providerList intervalMs=$DEFAULT_INTERVAL_MS " +
                "and minDistanceM=$MIN_DISTANCE_METERS"
        }
        _receivingLocationUpdates.value = true
        analytics.track("location_start")

        val selector =
            LocationSourceSelector(
                startFused = { onFailure ->
                    fused.requestLocationUpdates(DEFAULT_INTERVAL_MS, dispatchers.io.asExecutor(), onFix) { e ->
                        Logger.w(e) { "Play services refused location updates, using the platform providers" }
                        onFailure(e)
                    }
                },
                onFusedServing = { Logger.i { "Location updates from Play services' fused provider" } },
                startPlatform = {
                    providerList.forEach { provider ->
                        LocationManagerCompat.requestLocationUpdates(
                            this@requestLocationUpdates,
                            provider,
                            locationRequest,
                            dispatchers.io.asExecutor(),
                            locationListener,
                        )
                    }
                },
                stopPlatform = { LocationManagerCompat.removeUpdates(this@requestLocationUpdates, locationListener) },
                onError = { close(it) },
            )
        selector.start()

        awaitClose {
            Logger.i { "Stopping location requests" }
            _receivingLocationUpdates.value = false
            analytics.track("location_stop")

            selector.stop()
            if (nmeaListening) removeNmeaListener(nmeaListener)
        }
    }

    /** Listen to the receiver's NMEA; false when the platform refuses it, as without a precise location grant. */
    @SuppressLint("MissingPermission")
    private fun LocationManager.addNmea(listener: OnNmeaMessageListener): Boolean = try {
        if (Build.VERSION.SDK_INT >= API_LEVEL_30) {
            addNmeaListener(dispatchers.io.asExecutor(), listener)
        } else {
            @Suppress("DEPRECATION")
            addNmeaListener(listener, Handler(Looper.getMainLooper()))
        }
    } catch (e: SecurityException) {
        Logger.i { "No NMEA without a precise location grant: ${e.message}" }
        false
    }

    /** Observable flow for location updates */
    @RequiresPermission(anyOf = [ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION])
    override fun getLocations(): Flow<Location> = locationManager.value.requestLocationUpdates()
}

internal fun AndroidLocation.toLocation(gnss: GnssFix? = null): Location = AndroidFixReadings(this).toLocation(gnss)

internal interface FixReadings {
    val latitude: Double
    val longitude: Double
    val timeMillis: Long

    fun hasAltitude(): Boolean

    val altitude: Double

    fun hasMslAltitude(): Boolean

    val mslAltitude: Double

    fun hasAccuracy(): Boolean

    val accuracy: Float

    fun hasSpeed(): Boolean

    val speed: Float

    fun hasBearing(): Boolean

    val bearing: Float
}

internal class AndroidFixReadings(private val fix: AndroidLocation) : FixReadings {
    override val latitude
        get() = fix.latitude

    override val longitude
        get() = fix.longitude

    override val timeMillis
        get() = fix.time

    override fun hasAltitude() = fix.hasAltitude()

    override val altitude
        get() = fix.altitude

    override fun hasMslAltitude() = LocationCompat.hasMslAltitude(fix)

    override val mslAltitude
        get() = LocationCompat.getMslAltitudeMeters(fix)

    override fun hasAccuracy() = fix.hasAccuracy()

    override val accuracy
        get() = fix.accuracy

    override fun hasSpeed() = fix.hasSpeed()

    override val speed
        get() = fix.speed

    override fun hasBearing() = fix.hasBearing()

    override val bearing
        get() = fix.bearing
}

internal fun FixReadings.toLocation(gnss: GnssFix? = null): Location = Location(
    latitude = latitude,
    longitude = longitude,
    altitudeMeters = if (hasAltitude()) altitude else null,
    mslAltitudeMeters = if (hasMslAltitude()) mslAltitude else null,
    accuracyMeters = if (hasAccuracy()) accuracy else null,
    speedMetersPerSecond = if (hasSpeed()) speed else null,
    bearingDegrees = if (hasBearing()) bearing else null,
    timeMillis = timeMillis,
    gnss = gnss,
)
