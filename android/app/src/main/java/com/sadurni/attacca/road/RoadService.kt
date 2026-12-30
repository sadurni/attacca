package com.sadurni.attacca.road

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sadurni.attacca.R
import com.sadurni.attacca.app

/**
 * While a drive is under way ([RoadSession]): the satellites' positions once a second (the
 * device's own receiver, no other service), the barometer and the daylight sensor, all kept on
 * the device. Its notification says what the way is. Ends the drive when the music has been
 * stopped a long while.
 */
class RoadService : Service(), LocationListener, SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())
    private var locations: LocationManager? = null
    private var sensors: SensorManager? = null
    private var lastFixAt = 0L
    private var silentSince = -1L

    private val tick = object : Runnable {
        override fun run() {
            val session = app.road
            val live = session.live.value
            if (live == null) {
                stopSelf()
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastFixAt > LOST_MS) session.onLost()
            // The music stopped a long while: the drive is over.
            val playing = app.extras.value?.isPlayingNow() == true
            if (playing) silentSince = -1 else if (silentSince < 0) silentSince = now
            // A followed route ended and its music too: the drive is over.
            if (session.arrived && !playing && silentSince > 0 && now - silentSince > ARRIVED_END_MS) {
                session.stop(byHand = false)
                stopSelf()
                return
            }
            if (silentSince > 0 && now - silentSince > SILENT_END_MS) {
                session.stop(byHand = false)
                stopSelf()
                return
            }
            session.keepSafe()
            notifyState()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channel()
        val type = if (hasLocation()) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type != 0) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        }.onFailure {
            android.util.Log.w("Road", "foreground refused: $it")
            stopSelf()
            return
        }
        listen()
        handler.postDelayed(tick, TICK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (app.road.live.value == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun listen() {
        if (hasLocation()) {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            locations = lm
            runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_MS, 0f, this, Looper.getMainLooper()) }
                .onFailure { android.util.Log.w("Road", "no satellite positions: $it") }
        }
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensors = sm
        sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sm.registerListener(this, it, SENSOR_US) }
        sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.registerListener(this, it, SENSOR_US) }
    }

    override fun onLocationChanged(location: Location) {
        lastFixAt = System.currentTimeMillis()
        app.road.onFix(
            RoadFix(
                timeMs = location.time.takeIf { it > 0 } ?: lastFixAt,
                lat = location.latitude,
                lon = location.longitude,
                speedMps = if (location.hasSpeed()) location.speed else Float.NaN,
                altitudeM = if (location.hasAltitude()) location.altitude else Double.NaN,
            ),
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = app.road.onLost()

    private var lastLightAt = 0L

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_PRESSURE -> app.road.onPressure(event.values[0])
            Sensor.TYPE_LIGHT -> {
                val now = System.currentTimeMillis()
                if (now - lastLightAt >= 2_000L) {
                    lastLightAt = now
                    app.road.onLight(event.values[0])
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { locations?.removeUpdates(this) }
        sensors?.unregisterListener(this)
        super.onDestroy()
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.road_title), NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(): Notification {
        val live = app.road.live.value
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val end = PendingIntent.getBroadcast(
            this, 1, Intent(this, RoadEndReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = live?.let { app.road.summary(it) }.orEmpty()
        val weather = live?.weather?.takeIf { it != Weather.ANY }?.let { getString(RoadSession.weatherName(it)) }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.road_title))
            .setContentText(listOfNotNull(text, weather).joinToString(" · "))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.road_end), end)
            .build()
    }

    private fun notifyState() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    companion object {
        private const val CHANNEL = "road"
        private const val NOTIFICATION_ID = 7401
        private const val FIX_MS = 1_000L
        private const val SENSOR_US = 1_000_000
        private const val TICK_MS = 15_000L
        private const val LOST_MS = 60_000L
        private const val SILENT_END_MS = 10 * 60_000L
        private const val ARRIVED_END_MS = 20_000L
    }
}

/** The notification's "End the drive". */
class RoadEndReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.app.road.stop()
    }
}
