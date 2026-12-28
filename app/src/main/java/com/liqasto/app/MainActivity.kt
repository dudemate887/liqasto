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
    private var result: SearchResult? = null
    private var searching = false
    private var searchFailed = false
    private var lastSearchAt = 0L
    private var compassUnreliable = false

    private var skipClosed = false
    private var chosen: Store? = null // null means: point to the nearest one
    private var storeList: AlertDialog? = null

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
            lastSearchAt = 0 // the user is waiting, so search right away if needed
            searchIfNeeded()
            render()
        }
        chooseButton.setOnClickListener { showStoreList() }
        nearestButton.setOnClickListener {
            chosen = null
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
        storeList?.dismiss()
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

    /** A store as seen from where the user is now. */
    private class Target(val store: Store, val distance: Float, val bearing: Float)

    private fun target(store: Store, here: Location): Target {
        val out = FloatArray(2)
        Location.distanceBetween(here.latitude, here.longitude, store.lat, store.lon, out)
        return Target(store, out[0], out[1])
    }

    private fun storesByDistance(): List<Target> {
        val here = location ?: return emptyList()
        return result?.stores.orEmpty().map { target(it, here) }.sortedBy { it.distance }
    }

    private fun nearestStore(): Target? {
        val suitable = suitability()
        return storesByDistance().firstOrNull { suitable(it.store) }
    }

    /** Stores with unknown hours are kept, since they may well be open. */
    private fun suitability(): (Store) -> Boolean {
        if (!skipClosed) return { true }
        val now = LocalDateTime.now()
        return { it.schedule?.statusAt(now) !is OpenStatus.Closed }
    }

    private fun showStoreList() {
        val now = LocalDateTime.now()
        val stores = storesByDistance().take(30)
        val adapter = object : ArrayAdapter<Target>(
            this, android.R.layout.simple_list_item_2, android.R.id.text1, stores,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent)
                val item = stores[position]
                val status = item.store.schedule?.statusAt(now)
                row.findViewById<TextView>(android.R.id.text1).text = getString(
                    R.string.list_row, formatDistance(item.distance), nameOf(item.store),
                )
                row.findViewById<TextView>(android.R.id.text2).apply {
                    text = describe(status, now)
                    setTextColor(getColor(colorOf(status)))
                }
                return row
            }
        }
        storeList = AlertDialog.Builder(this)
            .setTitle(R.string.choose_store)
            .setAdapter(adapter) { _, index ->
                chosen = stores[index].store
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun searchIfNeeded() {
        val here = location ?: return
        if (searching) return
        val known = result
        if (known != null) {
            val moved = FloatArray(1)
            Location.distanceBetween(here.latitude, here.longitude, known.lat, known.lon, moved)
            val needed = Geo.needsNewSearch(
                known.radius, StoreFinder.MAX_RADIUS, moved[0], nearestStore()?.distance,
            )
            if (!needed) return
        }
        // Be gentle with the free server.
        val now = SystemClock.elapsedRealtime()
        if (lastSearchAt != 0L && now - lastSearchAt < 30_000) return
        search(here)
    }

    private fun search(here: Location) {
        searching = true
        searchFailed = false
        lastSearchAt = SystemClock.elapsedRealtime()
        val suitable = suitability()
        network.execute {
            val found = try {
                StoreFinder.search(here.latitude, here.longitude, suitable)
            } catch (e: Exception) {
                Log.w("Liqasto", "Store search failed", e)
                null
            }
            runOnUiThread {
                searching = false
                searchFailed = found == null
                if (found != null) result = found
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

    private fun render() {
        val here = location
        val chosen = chosen
        val target = when {
            !hasLocationPermission() || here == null -> null
            chosen != null -> target(chosen, here)
            else -> nearestStore()
        }
        compass.bearing = target?.bearing
        distanceText.text = target?.let { formatDistance(it.distance) }
        nameText.text = target?.let { nameOf(it.store) }
        showOpenStatus(target?.store)
        detailsText.text = target?.let {
            listOfNotNull(it.store.address, it.store.openingHours).joinToString("\n")
        }

        val haveStores = hasLocationPermission() && here != null && !result?.stores.isNullOrEmpty()
        chooseButton.visibility = if (haveStores) View.VISIBLE else View.GONE
        skipClosedSwitch.visibility = if (haveStores && chosen == null) View.VISIBLE else View.GONE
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
            target == null && searching -> status(R.string.searching)
            target == null && searchFailed -> status(R.string.search_failed, R.string.try_again) {
                location?.let { if (!searching) search(it) }
                render()
            }
            target == null && result?.radius == StoreFinder.MAX_RADIUS ->
                status(if (result?.stores.isNullOrEmpty()) R.string.none_found else R.string.none_open)
            target == null -> status(R.string.searching)
            target.distance < 20f -> status(R.string.arrived)
            rotationSensor == null -> status(R.string.no_compass)
            compassUnreliable -> status(R.string.calibrate)
            !granted(ACCESS_FINE_LOCATION) -> status(R.string.approximate)
            else -> status(null)
        }
    }

    private fun showOpenStatus(store: Store?) {
        openText.visibility = if (store == null) View.GONE else View.VISIBLE
        if (store == null) return
        val now = LocalDateTime.now()
        val status = store.schedule?.statusAt(now)
        openText.text = describe(status, now)
        openText.setTextColor(getColor(colorOf(status)))
    }

    private fun nameOf(store: Store) = store.name ?: getString(R.string.unnamed_store)

    private fun formatDistance(meters: Float) = Geo.formatDistance(meters, Locale.getDefault())

    private fun describe(status: OpenStatus?, now: LocalDateTime): String = when (status) {
        null -> getString(R.string.hours_unknown)
        OpenStatus.AlwaysOpen -> getString(R.string.open_always)
        is OpenStatus.Open -> getString(R.string.open_until, formatTime(status.until, now))
        is OpenStatus.Closed -> status.opensAt
            ?.let { getString(R.string.closed_until, formatTime(it, now)) }
            ?: getString(R.string.closed)
    }

    private fun colorOf(status: OpenStatus?): Int = when (status) {
        null -> R.color.text_muted
        is OpenStatus.Closed -> R.color.closed
        else -> R.color.open
    }

    /** "20:00", or "Mon 10:00" when it isn't within the next few hours of the same night. */
    private fun formatTime(time: LocalDateTime, now: LocalDateTime): String {
        val soon = time.toLocalDate() == now.toLocalDate() || time.isBefore(now.plusHours(6))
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
        const val SKIP_CLOSED = "skip_closed"
    }
}
