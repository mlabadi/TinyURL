package dev.gpsemulator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.gpsemulator.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("inputs", MODE_PRIVATE) }

    /** Start request waiting on the permission dialog. */
    private var pendingStart: Intent? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val start = pendingStart
            pendingStart = null
            if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                start?.let { MockLocationService.start(this, it) }
            } else {
                toast("Location permission is required to run the emulator in the background")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        restoreInputs()

        b.startFixed.setOnClickListener { startFixed() }
        b.startRoute.setOnClickListener { startRoute() }
        b.stop.setOnClickListener { MockLocationService.stop(this) }
        b.openDevOptions.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure { toast("Developer options are not enabled. Tap Build number 7 times in About phone.") }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MockLocationService.status.collect { s ->
                    b.status.text = s.message
                    b.status.setTextColor(
                        ContextCompat.getColor(
                            this@MainActivity,
                            if (s.isError) android.R.color.holo_red_dark else android.R.color.holo_green_dark,
                        )
                    )
                    b.stop.isEnabled = s.running
                }
            }
        }
    }

    private fun startFixed() {
        val lat = b.lat.text.toString().toDoubleOrNull()
        val lon = b.lon.text.toString().toDoubleOrNull()
        if (lat == null || lat !in -90.0..90.0) return fieldError(b.lat, "Latitude must be between -90 and 90")
        if (lon == null || lon !in -180.0..180.0) return fieldError(b.lon, "Longitude must be between -180 and 180")
        saveInputs()
        launch(
            Intent(MockLocationService.ACTION_START_FIXED)
                .putExtra(MockLocationService.EXTRA_LAT, lat)
                .putExtra(MockLocationService.EXTRA_LON, lon)
                .putExtra(MockLocationService.EXTRA_ALT, b.alt.text.toString().toDoubleOrNull() ?: 0.0)
                .putExtra(MockLocationService.EXTRA_ACCURACY, accuracy())
        )
    }

    private fun startRoute() {
        val text = b.route.text.toString()
        // Validate here so mistakes show next to the field instead of only in the status line.
        val points = try {
            RouteParser.parse(text)
        } catch (e: IllegalArgumentException) {
            return fieldError(b.route, e.message ?: "Invalid route")
        }
        if (points.size < 2) return fieldError(b.route, "Enter at least 2 points")
        val kmh = b.speed.text.toString().toDoubleOrNull()
        if (kmh == null || kmh <= 0) return fieldError(b.speed, "Speed must be greater than 0")
        saveInputs()
        launch(
            Intent(MockLocationService.ACTION_START_ROUTE)
                .putExtra(MockLocationService.EXTRA_ROUTE, text)
                .putExtra(MockLocationService.EXTRA_SPEED_MPS, kmh / 3.6)
                .putExtra(MockLocationService.EXTRA_LOOP, b.loop.isChecked)
                .putExtra(MockLocationService.EXTRA_ACCURACY, accuracy())
        )
    }

    private fun accuracy() = (b.accuracy.text.toString().toFloatOrNull() ?: 5f).coerceAtLeast(0.1f)

    private fun launch(intent: Intent) {
        val needed = buildList {
            if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !granted(Manifest.permission.POST_NOTIFICATIONS)
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            MockLocationService.start(this, intent)
        } else {
            pendingStart = intent
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun fieldError(field: android.widget.EditText, msg: String) {
        field.error = msg
        field.requestFocus()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun saveInputs() = prefs.edit {
        putString("lat", b.lat.text.toString())
        putString("lon", b.lon.text.toString())
        putString("alt", b.alt.text.toString())
        putString("accuracy", b.accuracy.text.toString())
        putString("route", b.route.text.toString())
        putString("speed", b.speed.text.toString())
        putBoolean("loop", b.loop.isChecked)
    }

    private fun restoreInputs() {
        b.lat.setText(prefs.getString("lat", "25.197197"))
        b.lon.setText(prefs.getString("lon", "55.274376"))
        b.alt.setText(prefs.getString("alt", "10"))
        b.accuracy.setText(prefs.getString("accuracy", "5"))
        b.route.setText(prefs.getString("route", SAMPLE_ROUTE))
        b.speed.setText(prefs.getString("speed", "50"))
        b.loop.isChecked = prefs.getBoolean("loop", false)
    }

    private companion object {
        const val SAMPLE_ROUTE = "# Sample route (Downtown Dubai)\n" +
            "25.197197,55.274376\n" +
            "25.194800,55.279600\n" +
            "25.191300,55.282100\n" +
            "25.188500,55.276300\n" +
            "25.192000,55.270800"
    }
}
