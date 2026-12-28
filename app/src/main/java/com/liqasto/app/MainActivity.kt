package com.liqasto.app

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity(), SensorEventListener, LocationListener {

    private lateinit var compass: CompassView
    private lateinit var distanceText: TextView
    private lateinit var nameText: TextView
    private lateinit var openText: TextView
    private lateinit var detailsText: TextView
    private lateinit var statusText: TextView
    private lateinit var actionButton: Button
    private lateinit var chooseButton: Button
    private lateinit var nearestButton: Button
    private lateinit var skipClosedSwitch: Switch

    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private var rotationSensor: Sensor? = null
    private val network = Executors.newSingleThreadExecutor()

    private var location: Location? = null
    private var declination = 0f // difference between magnetic and true north here
    private var compassUnreliable = false

    private var skipClosed = false

    /** Each mode keeps its own results and pick, so switching back and forth is instant. */
    private class ModeState {
        var result: SearchResult? = null
        var searching = false
        var searchFailed = false
        var lastSearchAt = 0L
        var chosen: Place? = null // null means: point to the nearest one
    }

    private val states = Mode.entries.associateWith { ModeState() }
    private var mode = Mode.STORES
    private val state get() = states.getValue(mode)

    private var placeList: AlertDialog? = null

    private val rotationMatrix = FloatArray(9)
    private var smoothSin = 0.0
    private var smoothCos = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        compass = findViewById(R.id.compass)
        distanceText = findViewById(R.id.distance)
        nameText = findViewById(R.id.name)
        openText = findViewById(R.id.open)
        detailsText = findViewById(R.id.details)
        statusText = findViewById(R.id.status)
        actionButton = findViewById(R.id.action)
        chooseButton = findViewById(R.id.choose)
        nearestButton = findViewById(R.id.nearest)
        skipClosedSwitch = findViewById(R.id.skip_closed)
        keepClearOfSystemBars(findViewById(R.id.root))

        sensors = getSystemService(SensorManager::class.java)
        locations = getSystemService(LocationManager::class.java)
        rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensors.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)

        val preferences = getPreferences(MODE_PRIVATE)
        skipClosed = preferences.getBoolean(SKIP_CLOSED, false)
        skipClosedSwitch.isChecked = skipClosed
        skipClosedSwitch.setOnCheckedChangeListener { _, checked ->
            skipClosed = checked
            preferences.edit().putBoolean(SKIP_CLOSED, checked).apply()
            states.values.forEach { it.lastSearchAt = 0 } // the user is waiting, so search right away if needed
            searchIfNeeded()
            render()
        }
        mode = Mode.entries.find { it.name == preferences.getString(MODE, null) } ?: Mode.STORES
        showModeTexts()
        findViewById<RadioGroup>(R.id.modes).apply {
            check(if (mode == Mode.BARS) R.id.mode_bars else R.id.mode_stores)
            setOnCheckedChangeListener { _, id ->
                mode = if (id == R.id.mode_bars) Mode.BARS else Mode.STORES
                preferences.edit().putString(MODE, mode.name).apply()
                showModeTexts()
                searchIfNeeded()
                render()
            }
        }
        chooseButton.setOnClickListener { showPlaceList() }
        nearestButton.setOnClickListener {
            state.chosen = null
            render()
        }

        if (savedInstanceState == null && !hasLocationPermission()) askForPermission()
    }

    override fun onResume() {
        super.onResume()
        rotationSensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        startLocationUpdates()
        render()
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        locations.removeUpdates(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        network.shutdownNow()
        placeList?.dismiss()
    }

    // --- Permission ---

    private fun granted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission() = granted(ACCESS_COARSE_LOCATION)

    private fun askForPermission() =
        requestPermissions(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), 1)

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        // Once refused for good, Android stops showing the dialog; only settings can undo that.
        val refusedForGood = results.isNotEmpty() && !hasLocationPermission() &&
            !shouldShowRequestPermissionRationale(ACCESS_COARSE_LOCATION)
        if (refusedForGood && permissionButtonPressed) {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                )
            )
        }
        permissionButtonPressed = false
        // onResume runs after this and starts the location updates.
    }

    private var permissionButtonPressed = false

    // --- Location ---

    @SuppressLint("MissingPermission") // checked on the first line
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        locations.removeUpdates(this)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (granted(ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
        }
        for (provider in wanted.filter { it in locations.allProviders }) {
            locations.getLastKnownLocation(provider)
                ?.takeIf { ageMillis(it) < 5 * 60_000 }
                ?.let { onLocationChanged(it) }
            locations.requestLocationUpdates(provider, 1_000L, 0f, this)
        }
    }

    private fun ageMillis(l: Location) =
        (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    override fun onLocationChanged(new: Location) {
        // Several sources report at once; don't let a rough fix replace a recent precise one.
        val old = location
        if (old != null) {
            val newerBy = (new.elapsedRealtimeNanos - old.elapsedRealtimeNanos) / 1_000_000
            if (newerBy < 0 || (newerBy < 10_000 && new.accuracy > old.accuracy * 1.5f)) return
        }
        location = new
        declination = GeomagneticField(
            new.latitude.toFloat(), new.longitude.toFloat(), new.altitude.toFloat(),
            System.currentTimeMillis(),
        ).declination
        searchIfNeeded()
        render()
    }

    override fun onProviderEnabled(provider: String) {
        // Requests made while location was off can stay asleep after it's turned on; ask again.
        startLocationUpdates()
        render()
    }

    override fun onProviderDisabled(provider: String) = render()

    @Deprecated("Never called on new Android versions, but Android 9 and older crash without it")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    // --- Stores ---

    /** A place as seen from where the user is now. */
    private class Target(val place: Place, val distance: Float, val bearing: Float)

    private fun target(place: Place, here: Location): Target {
        val out = FloatArray(2)
        Location.distanceBetween(here.latitude, here.longitude, place.lat, place.lon, out)
        return Target(place, out[0], out[1])
    }

    private fun placesByDistance(): List<Target> {
        val here = location ?: return emptyList()
        return state.result?.places.orEmpty().map { target(it, here) }.sortedBy { it.distance }
    }

    private fun nearestPlace(): Target? {
        val suitable = suitability()
        return placesByDistance().firstOrNull { suitable(it.place) }
    }

    /** Stores with unknown hours are kept, since they may well be open. */
    private fun suitability(): (Place) -> Boolean {
        if (!skipClosed) return { true }
        val now = LocalDateTime.now()
        return { it.schedule?.statusAt(now) !is OpenStatus.Closed }
    }

    private fun showPlaceList() {
        val now = LocalDateTime.now()
        val places = placesByDistance().take(30)
        val adapter = object : ArrayAdapter<Target>(
            this, android.R.layout.simple_list_item_2, android.R.id.text1, places,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent)
                val item = places[position]
                val status = item.place.schedule?.statusAt(now)
                row.findViewById<TextView>(android.R.id.text1).text = getString(
                    R.string.list_row, formatDistance(item.distance), nameOf(item.place),
                )
                row.findViewById<TextView>(android.R.id.text2).apply {
                    text = describe(status, now)
                    setTextColor(getColor(colorOf(status)))
                }
                return row
            }
        }
        placeList = AlertDialog.Builder(this)
            .setTitle(mode.choose)
            .setAdapter(adapter) { _, index ->
                state.chosen = places[index].place
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun searchIfNeeded() {
        val here = location ?: return
        val state = state
        if (state.searching) return
        val known = state.result
        if (known != null) {
            val moved = FloatArray(1)
            Location.distanceBetween(here.latitude, here.longitude, known.lat, known.lon, moved)
            val needed = Geo.needsNewSearch(
                known.radius, PlaceFinder.MAX_RADIUS, moved[0], nearestPlace()?.distance,
            )
            if (!needed) return
        }
        // Be gentle with the free server.
        val now = SystemClock.elapsedRealtime()
        if (state.lastSearchAt != 0L && now - state.lastSearchAt < 30_000) return
        search(here)
    }

    private fun search(here: Location) {
        // Remember what was asked for: the user may switch modes before the answer arrives.
        val state = state
        val filter = mode.filter
        val suitable = suitability()
        state.searching = true
        state.searchFailed = false
        state.lastSearchAt = SystemClock.elapsedRealtime()
        network.execute {
            val found = try {
                PlaceFinder.search(here.latitude, here.longitude, filter, suitable)
            } catch (e: Exception) {
                Log.w("Liqasto", "Search failed", e)
                null
            }
            runOnUiThread {
                state.searching = false
                state.searchFailed = found == null
                if (found != null) state.result = found
                render()
            }
        }
    }

    // --- Compass ---

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        val radians = Math.toRadians(Geo.heading(rotationMatrix).toDouble())
        // Averaging sine and cosine smooths out jitter without jumping between 359° and 0°.
        smoothSin += 0.15 * (sin(radians) - smoothSin)
        smoothCos += 0.15 * (cos(radians) - smoothCos)
        val magnetic = Math.toDegrees(atan2(smoothSin, smoothCos)).toFloat()
        compass.heading = Geo.normalize(magnetic + declination)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        compassUnreliable = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
            accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
        render()
    }

    // --- Screen ---

    private fun showModeTexts() {
        chooseButton.setText(mode.choose)
        skipClosedSwitch.setText(mode.skipClosed)
        compass.contentDescription = getString(mode.compassDescription)
    }

    private fun render() {
        val here = location
        val state = state
        val result = state.result
        val chosen = state.chosen
        val target = when {
            !hasLocationPermission() || here == null -> null
            chosen != null -> target(chosen, here)
            else -> nearestPlace()
        }
        compass.bearing = target?.bearing
        distanceText.text = target?.let { formatDistance(it.distance) }
        nameText.text = target?.let { nameOf(it.place) }
        showOpenStatus(target?.place)
        detailsText.text = target?.let {
            listOfNotNull(it.place.address, it.place.openingHours).joinToString("\n")
        }

        val havePlaces = hasLocationPermission() && here != null && !result?.places.isNullOrEmpty()
        chooseButton.visibility = if (havePlaces) View.VISIBLE else View.GONE
        skipClosedSwitch.visibility = if (havePlaces && chosen == null) View.VISIBLE else View.GONE
        nearestButton.visibility = if (target != null && chosen != null) View.VISIBLE else View.GONE

        when {
            !hasLocationPermission() -> status(R.string.need_permission, R.string.allow_location) {
                permissionButtonPressed = true
                askForPermission()
            }
            !locationEnabled() -> status(R.string.location_off, R.string.open_settings) {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            location == null -> status(R.string.waiting_for_location)
            target == null && state.searching -> status(mode.searching)
            target == null && state.searchFailed -> status(mode.searchFailed, R.string.try_again) {
                location?.let { if (!state.searching) search(it) }
                render()
            }
            target == null && result?.radius == PlaceFinder.MAX_RADIUS ->
                status(if (result?.places.isNullOrEmpty()) mode.noneFound else mode.noneOpen)
            target == null -> status(mode.searching)
            target.distance < 20f -> status(R.string.arrived)
            rotationSensor == null -> status(R.string.no_compass)
            compassUnreliable -> status(R.string.calibrate)
            !granted(ACCESS_FINE_LOCATION) -> status(R.string.approximate)
            else -> status(null)
        }
    }

    private fun showOpenStatus(place: Place?) {
        openText.visibility = if (place == null) View.GONE else View.VISIBLE
        if (place == null) return
        val now = LocalDateTime.now()
        val status = place.schedule?.statusAt(now)
        openText.text = describe(status, now)
        openText.setTextColor(getColor(colorOf(status)))
    }

    private fun nameOf(place: Place) = place.name ?: getString(mode.unnamed)

    private fun formatDistance(meters: Float) = Geo.formatDistance(meters, Locale.getDefault())

    private fun describe(status: OpenStatus?, now: LocalDateTime): String = when (status) {
        null -> getString(R.string.hours_unknown)
        is OpenStatus.OpenEnded -> getString(R.string.open_ended, formatTime(status.since, now, plainWithinHours = 24))
        OpenStatus.AlwaysOpen -> getString(R.string.open_always)
        is OpenStatus.Open -> getString(
            if (status.orLater) R.string.open_until_or_later else R.string.open_until,
            formatTime(status.until, now, plainWithinHours = 24),
        )
        is OpenStatus.Closed -> status.opensAt
            ?.let { getString(R.string.closed_until, formatTime(it, now)) }
            ?: getString(R.string.closed)
    }

    private fun colorOf(status: OpenStatus?): Int = when (status) {
        null -> R.color.text_muted
        is OpenStatus.OpenEnded -> R.color.accent
        is OpenStatus.Closed -> R.color.closed
        else -> R.color.open
    }

    /** "20:00", or "Mon 10:00" when it's on another day and not within [plainWithinHours]. */
    private fun formatTime(time: LocalDateTime, now: LocalDateTime, plainWithinHours: Long = 6): String {
        val soon = time.toLocalDate() == now.toLocalDate() || time.isBefore(now.plusHours(plainWithinHours))
        val pattern = if (soon) "HH:mm" else "EEE HH:mm"
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }

    private fun locationEnabled() =
        if (Build.VERSION.SDK_INT >= 28) locations.isLocationEnabled
        else locations.getProviders(true).any { it != LocationManager.PASSIVE_PROVIDER }

    private fun status(message: Int?, button: Int? = null, onClick: () -> Unit = {}) {
        statusText.text = message?.let { getString(it) }
        actionButton.visibility = if (button == null) View.GONE else View.VISIBLE
        button?.let { actionButton.setText(it) }
        actionButton.setOnClickListener { onClick() }
    }

    private fun keepClearOfSystemBars(root: View) {
        if (Build.VERSION.SDK_INT < 30) return // older versions do this themselves
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private companion object {
        const val MODE = "mode"
        const val SKIP_CLOSED = "skip_closed"
    }
}
