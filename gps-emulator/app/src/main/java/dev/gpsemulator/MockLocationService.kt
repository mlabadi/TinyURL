package dev.gpsemulator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** Foreground service that keeps pushing fixes once a second, also while the app is in the background. */
class MockLocationService : Service() {

    data class Status(val running: Boolean, val message: String, val isError: Boolean = false)

    private val handler = Handler(Looper.getMainLooper())
    private var injector: MockLocationInjector? = null
    private var source: ((Double) -> Fix)? = null
    private var accuracyM = 5f
    private var startedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            val src = source ?: return
            val fix = src((SystemClock.elapsedRealtime() - startedAt) / 1000.0)
            injector?.push(fix, accuracyM)
            val text = String.format(
                Locale.US, "%s %.6f, %.6f  %.0f km/h  %.0f°",
                if (fix.finished) "Arrived:" else "At", fix.point.lat, fix.point.lon,
                fix.speedMps * 3.6, fix.bearingDeg,
            )
            publish(Status(true, text))
            handler.postDelayed(this, UPDATE_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent == null) {
            shutdown(Status(false, "Stopped"))
            return START_NOT_STICKY
        }

        // Must be called promptly after startForegroundService().
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification("Starting…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )

        val newSource: (Double) -> Fix = try {
            when (intent.action) {
                ACTION_START_FIXED -> {
                    val p = GeoPoint(
                        intent.getDoubleExtra(EXTRA_LAT, 0.0),
                        intent.getDoubleExtra(EXTRA_LON, 0.0),
                        intent.getDoubleExtra(EXTRA_ALT, 0.0),
                    )
                    val fix = Fix(p, 0f, 0f, finished = false);
                    { _ -> fix }
                }
                ACTION_START_ROUTE -> {
                    val player = RoutePlayer(
                        RouteParser.parse(intent.getStringExtra(EXTRA_ROUTE).orEmpty()),
                        intent.getDoubleExtra(EXTRA_SPEED_MPS, 13.9),
                        intent.getBooleanExtra(EXTRA_LOOP, false),
                    );
                    { t -> player.fixAt(t) }
                }
                else -> throw IllegalArgumentException("Unknown action ${intent.action}")
            }
        } catch (e: IllegalArgumentException) {
            shutdown(Status(false, e.message ?: "Invalid input", isError = true))
            return START_NOT_STICKY
        }

        handler.removeCallbacks(tick)
        if (injector == null) {
            val inj = MockLocationInjector(this)
            try {
                inj.start()
            } catch (e: SecurityException) {
                shutdown(Status(false, NOT_MOCK_APP_MESSAGE, isError = true))
                return START_NOT_STICKY
            }
            injector = inj
        }
        accuracyM = intent.getFloatExtra(EXTRA_ACCURACY, 5f)
        source = newSource
        startedAt = SystemClock.elapsedRealtime()
        handler.post(tick)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        injector?.stop()
        injector = null
        if (_status.value.running) _status.value = Status(false, "Stopped")
        super.onDestroy()
    }

    private fun shutdown(status: Status) {
        handler.removeCallbacks(tick)
        source = null
        injector?.stop()
        injector = null
        _status.value = status
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish(status: Status) {
        _status.value = status
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(status.message))
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Mock location active")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        const val ACTION_START_FIXED = "dev.gpsemulator.START_FIXED"
        const val ACTION_START_ROUTE = "dev.gpsemulator.START_ROUTE"
        const val ACTION_STOP = "dev.gpsemulator.STOP"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_ALT = "alt"
        const val EXTRA_ACCURACY = "accuracy"
        const val EXTRA_ROUTE = "route"
        const val EXTRA_SPEED_MPS = "speed_mps"
        const val EXTRA_LOOP = "loop"

        const val NOT_MOCK_APP_MESSAGE =
            "Not allowed to mock location. Select GPS Emulator under Developer options > Select mock location app."

        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 1
        private const val UPDATE_INTERVAL_MS = 1000L

        private val _status = MutableStateFlow(Status(false, "Idle"))
        val status: StateFlow<Status> = _status

        fun start(context: Context, intent: Intent) =
            ContextCompat.startForegroundService(context, intent.setClass(context, MockLocationService::class.java))

        fun stop(context: Context) =
            context.startService(Intent(context, MockLocationService::class.java).setAction(ACTION_STOP))
    }
}
