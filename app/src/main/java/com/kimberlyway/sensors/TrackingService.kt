package com.kimberlyway.sensors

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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/** Что сейчас измеряется. Читается экраном упражнения. */
object Tracker {
    var exercise: Exercise? = null
    var engine: Engine? = null
    var countdown = 0
}

/** Сервис переднего плана: измерение идёт и при выключенном экране. */
class TrackingService : Service(), SensorEventListener, LocationListener {
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var tone: ToneGenerator? = null
    private var announced = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finishTracking()
            return START_NOT_STICKY
        }
        val ex = EXERCISES.firstOrNull { it.id == intent?.getIntExtra("id", 0) }
        if (ex == null || Tracker.exercise != null) return START_NOT_STICKY

        Tracker.exercise = ex
        Tracker.engine = null
        Tracker.countdown = DELAY_SEC
        announced = false
        foreground(ex)
        tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull()
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sensors:tracking")
            .apply { acquire(12 * 60 * 60 * 1000L) }
        if (ex.mode == Mode.RUN) startGps()
        handler.post(tick)
        return START_NOT_STICKY
    }

    // отсчёт, чтобы успеть убрать телефон
    private val tick = object : Runnable {
        override fun run() {
            if (Tracker.countdown > 0) {
                Tracker.countdown--
                handler.postDelayed(this, 1000)
                return
            }
            val ex = Tracker.exercise ?: return
            val level = Store(this@TrackingService).sensitivity(ex.id)
            Tracker.engine = Engine(ex, SENSITIVITY_VALUES[level])
            val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            sm.registerListener(this@TrackingService, sensor, 10_000)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val engine = Tracker.engine ?: return
        val v = event.values
        engine.onAccel(event.timestamp / 1_000_000, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
        if (engine.calibrated && !announced) {
            announced = true
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 300)
        }
        if (engine.finished) finishTracking()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (!hasLocation()) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 200L, 0f, this)
        }
    }

    override fun onLocationChanged(location: Location) {
        val engine = Tracker.engine ?: return
        engine.onLocation(
            location.elapsedRealtimeNanos / 1_000_000,
            location.latitude, location.longitude, location.accuracy.toDouble()
        )
        if (engine.finished) finishTracking()
    }

    // нужны на Android 8-10
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private fun finishTracking() {
        val ex = Tracker.exercise
        val engine = Tracker.engine
        if (ex != null && engine != null && engine.calibrated) {
            Store(this).add(Record(System.currentTimeMillis(), ex.id, engine.metrics()))
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 500)
        }
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        handler.removeCallbacksAndMessages(null)
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        val t = tone
        tone = null
        // даём сигналу доиграть
        if (t != null) Handler(Looper.getMainLooper()).postDelayed({ t.release() }, 1000)
        Tracker.exercise = null
        Tracker.engine = null
        Tracker.countdown = 0
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun foreground(ex: Exercise) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("tracking", "Измерение", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, ExerciseActivity::class.java).putExtra("id", ex.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, "tracking")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Идёт измерение")
            .setContentText(ex.title)
            .setContentIntent(open)
            .build()
        when {
            Build.VERSION.SDK_INT >= 34 -> {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
                if (ex.mode == Mode.RUN && hasLocation()) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                }
                startForeground(1, notification, type)
            }
            Build.VERSION.SDK_INT >= 29 && ex.mode == Mode.RUN && hasLocation() ->
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE)
            else -> startForeground(1, notification)
        }
    }

    companion object {
        const val ACTION_STOP = "stop"
        const val DELAY_SEC = 5
    }
}
