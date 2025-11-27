// app/src/main/java/com/example/openskyapp/MainActivity.kt
// Role: Activity that fetches OpenSky data and binds it to the UI.
// Reason: Provides the primary screen that surfaces flight details.
// Relevant Files: app/src/main/res/layout/activity_main.xml, app/src/main/res/values/strings.xml, app/src/main/AndroidManifest.xml
package com.example.openskyapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.annotation.UiThread
import androidx.annotation.WorkerThread
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {
    companion object {
        private const val DEBUG_TAG = "OpenSkyApp"
        private const val OPENSKY_URL = "https://opensky-network.org/api"
        private const val USER_AGENT = "OpenSkyApp/1.0 (Android)"
    }

    private data class AircraftPhoto(val bitmap: Bitmap, val credit: String?)

    private data class BoundingBox(
        val lamin: Double,
        val lomin: Double,
        val lamax: Double,
        val lomax: Double
    ) {
        fun toUrl(): String {
            return "${OPENSKY_URL}/states/all?lamin=$lamin&lomin=$lomin&lamax=$lamax&lomax=$lomax"
        }
    }

    private val searchBoxes = listOf(
        BoundingBox(35.50, 139.70, 35.62, 139.86), // 羽田滑走路中心
        BoundingBox(35.40, 139.50, 35.90, 140.00), // 東京湾〜都心
        BoundingBox(35.20, 139.20, 36.20, 140.40)  // 関東広域フォールバック
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
        val btClick = findViewById<Button>(R.id.btClick)
        btClick.setOnClickListener {
            asyncExecute(searchBoxes.map { it.toUrl() })
        }
    }

    @UiThread
    private fun asyncExecute(urls: List<String>) {
        lifecycleScope.launch {
            val result = bgTaskRunner(urls)
            postExecute(result)
        }
    }

    @WorkerThread
    private suspend fun bgTaskRunner(urls: List<String>): String {
        return withContext(Dispatchers.IO) {
            var lastPayload = ""
            urls.forEach { targetUrl ->
                val payload = requestText(targetUrl, "opensky")
                if (!payload.isNullOrEmpty()) {
                    lastPayload = payload
                    if (hasStateVectors(payload)) {
                        return@withContext lastPayload
                    }
                }
            }
            lastPayload
        }
    }

    @UiThread
    private fun postExecute(result: String) {
        val icao24TextView = findViewById<TextView>(R.id.icao24)
        val nameTextView = findViewById<TextView>(R.id.callsign)
        val countryTextView = findViewById<TextView>(R.id.origin_country)
        val timePositionTextView = findViewById<TextView>(R.id.time_position)
        val lastContactTextView = findViewById<TextView>(R.id.last_contact)
        val longitudeTextView = findViewById<TextView>(R.id.longitude)
        val latitudeTextView = findViewById<TextView>(R.id.latitude)
        val baroAltitudeTextView = findViewById<TextView>(R.id.baro_altitude)
        val geoAltitudeTextView = findViewById<TextView>(R.id.geo_altitude)
        val velocityTextView = findViewById<TextView>(R.id.velocity)
        val trueTrackTextView = findViewById<TextView>(R.id.true_track)
        val verticalRateTextView = findViewById<TextView>(R.id.vertical_rate)
        val onGroundTextView = findViewById<TextView>(R.id.on_ground)
        val sensorsTextView = findViewById<TextView>(R.id.sensors)
        val squawkTextView = findViewById<TextView>(R.id.squawk)
        val spiTextView = findViewById<TextView>(R.id.spi)
        val positionSourceTextView = findViewById<TextView>(R.id.position_source)
        val photoImageView = findViewById<ImageView>(R.id.aircraft_photo)
        val photoCreditTextView = findViewById<TextView>(R.id.photo_credit)

        resetPhotoView(photoImageView, photoCreditTextView)

        val labelTargets = listOf(
            icao24TextView to R.string.icao24_label,
            nameTextView to R.string.callsign_label,
            countryTextView to R.string.origin_country_label,
            timePositionTextView to R.string.time_position_label,
            lastContactTextView to R.string.last_contact_label,
            longitudeTextView to R.string.longitude_label,
            latitudeTextView to R.string.latitude_label,
            baroAltitudeTextView to R.string.baro_altitude_label,
            geoAltitudeTextView to R.string.geo_altitude_label,
            velocityTextView to R.string.velocity_label,
            trueTrackTextView to R.string.true_track_label,
            verticalRateTextView to R.string.vertical_rate_label,
            onGroundTextView to R.string.on_ground_label,
            sensorsTextView to R.string.sensors_label,
            squawkTextView to R.string.squawk_label,
            spiTextView to R.string.spi_label,
            positionSourceTextView to R.string.position_source_label
        )

        fun applyToAll(value: String) {
            labelTargets.forEach { (view, label) -> setLabel(view, label, value) }
        }

        if (result.isEmpty()) {
            val failure = getString(R.string.fetch_data_failed)
            applyToAll(failure)
            return
        }

        try {
            val jsonObj = JSONObject(result)
            val states = jsonObj.optJSONArray("states")
            if (states == null || states.length() == 0) {
                applyToAll(getString(R.string.not_available))
                setLabel(nameTextView, R.string.callsign_label, getString(R.string.no_flights_in_area))
                return
            }

            val firstState = findFirstStateVector(states)
            if (firstState != null) {
                val rawIcao24 = firstState.optString(0, "")
                icao24TextView.text = getString(R.string.icao24_label, formatString(rawIcao24))
                nameTextView.text = getString(R.string.callsign_label, formatString(firstState.optString(1, "")))
                countryTextView.text = getString(R.string.origin_country_label, formatString(firstState.optString(2, "")))
                timePositionTextView.text = getString(R.string.time_position_label, formatNumeric(firstState.optDouble(3, Double.NaN)))
                lastContactTextView.text = getString(R.string.last_contact_label, formatNumeric(firstState.optDouble(4, Double.NaN)))
                longitudeTextView.text = getString(R.string.longitude_label, formatNumeric(firstState.optDouble(5, Double.NaN)))
                latitudeTextView.text = getString(R.string.latitude_label, formatNumeric(firstState.optDouble(6, Double.NaN)))
                baroAltitudeTextView.text = getString(R.string.baro_altitude_label, formatNumeric(firstState.optDouble(7, Double.NaN)))
                geoAltitudeTextView.text = getString(R.string.geo_altitude_label, formatNumeric(firstState.optDouble(13, Double.NaN)))
                velocityTextView.text = getString(R.string.velocity_label, formatNumeric(firstState.optDouble(9, Double.NaN)))
                trueTrackTextView.text = getString(R.string.true_track_label, formatNumeric(firstState.optDouble(10, Double.NaN)))
                verticalRateTextView.text = getString(R.string.vertical_rate_label, formatNumeric(firstState.optDouble(11, Double.NaN)))
                onGroundTextView.text = getString(R.string.on_ground_label, formatBoolean(firstState, 8))
                sensorsTextView.text = getString(R.string.sensors_label, formatSensors(firstState.optJSONArray(12)))
                squawkTextView.text = getString(R.string.squawk_label, formatString(firstState.optString(14, "")))
                spiTextView.text = getString(R.string.spi_label, formatBoolean(firstState, 15))
                positionSourceTextView.text = getString(R.string.position_source_label, formatPositionSource(firstState.optInt(16, -1)))

                if (rawIcao24.isNotBlank()) {
                    loadAircraftPhoto(rawIcao24.trim(), photoImageView, photoCreditTextView)
                }
            } else {
                applyToAll(getString(R.string.not_available))
                setLabel(nameTextView, R.string.callsign_label, getString(R.string.no_flights_in_area))
            }
        } catch (e: Exception) {
            Log.e(DEBUG_TAG, "Error parsing JSON", e)
            val parseError = getString(R.string.data_parse_error)
            applyToAll(parseError)
        }
    }

    private fun is2String(stream: InputStream): String {
        val reader = BufferedReader(InputStreamReader(stream, "UTF-8"))
        return reader.use { it.readText() }
    }

    private fun formatString(value: String?): String {
        val trimmed = value?.trim()
        return if (trimmed.isNullOrEmpty()) {
            getString(R.string.not_available)
        } else {
            trimmed
        }
    }

    private fun formatNumeric(value: Double): String {
        return if (value.isNaN()) {
            getString(R.string.not_available)
        } else {
            String.format(Locale.US, "%.2f", value)
        }
    }

    private fun formatBoolean(state: JSONArray, index: Int): String {
        return if (state.isNull(index)) {
            getString(R.string.not_available)
        } else {
            val asTrue = state.optBoolean(index)
            if (asTrue) getString(R.string.boolean_true) else getString(R.string.boolean_false)
        }
    }

    private fun formatSensors(array: JSONArray?): String {
        return array?.let {
            val list = mutableListOf<String>()
            for (i in 0 until it.length()) {
                list.add(it.optInt(i).toString())
            }
            if (list.isEmpty()) getString(R.string.not_available) else list.joinToString(", ")
        } ?: getString(R.string.not_available)
    }

    private fun formatPositionSource(source: Int): String {
        return when (source) {
            0 -> getString(R.string.position_source_adsb)
            1 -> getString(R.string.position_source_ast)
            2 -> getString(R.string.position_source_mlat)
            else -> getString(R.string.position_source_unknown)
        }
    }

    private fun setLabel(view: TextView, @StringRes labelRes: Int, value: String) {
        view.text = getString(labelRes, value)
    }

    private fun findFirstStateVector(states: JSONArray): JSONArray? {
        for (i in 0 until states.length()) {
            val candidate = states.optJSONArray(i)
            if (candidate != null) {
                return candidate
            }
        }
        return null
    }

    private fun resetPhotoView(photoView: ImageView, creditView: TextView) {
        photoView.tag = null
        creditView.tag = null
        photoView.setImageDrawable(null)
        photoView.setBackgroundResource(R.color.photo_placeholder)
        creditView.text = getString(R.string.photo_credit_initial)
    }

    private fun loadAircraftPhoto(rawIcao24: String, photoView: ImageView, creditView: TextView) {
        val normalized = rawIcao24.lowercase(Locale.US)
        photoView.tag = normalized
        creditView.tag = normalized
        creditView.text = getString(R.string.photo_credit_label, getString(R.string.photo_loading))
        photoView.setImageDrawable(null)
        photoView.setBackgroundResource(R.color.photo_placeholder)

        lifecycleScope.launch {
            val photo = withContext(Dispatchers.IO) {
                fetchAircraftPhoto(normalized)
            }

            if (photoView.tag != normalized || creditView.tag != normalized) {
                return@launch
            }

            if (photo != null) {
                photoView.setBackgroundResource(android.R.color.transparent)
                photoView.setImageBitmap(photo.bitmap)
                val credit = photo.credit?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.photo_credit_unknown)
                creditView.text = getString(R.string.photo_credit_label, credit)
            } else {
                photoView.setImageDrawable(null)
                photoView.setBackgroundResource(R.color.photo_placeholder)
                creditView.text = getString(R.string.photo_credit_label, getString(R.string.photo_fetch_failed))
            }
        }
    }

    private fun fetchAircraftPhoto(icao24: String): AircraftPhoto? {
        val metaUrl = "https://api.planespotters.net/pub/photos/icao24/${icao24.lowercase(Locale.US)}"
        val jsonString = requestText(metaUrl, "photo-meta") ?: return null
        val photosArray = try {
            JSONObject(jsonString).optJSONArray("photos") ?: return null
        } catch (e: Exception) {
            Log.w(DEBUG_TAG, "Invalid photo metadata", e)
            return null
        }
        if (photosArray.length() == 0) return null
        val first = photosArray.optJSONObject(0) ?: return null
        val imageUrl = resolveImageUrl(first) ?: return null
        val bitmap = downloadBitmap(imageUrl) ?: return null
        val credit = resolveCredit(first)
        return AircraftPhoto(bitmap, credit)
    }

    private fun resolveImageUrl(photoObj: JSONObject): String? {
        val directKeys = listOf(
            "thumbnail_large",
            "thumbnail",
            "large",
            "picture",
            "image",
            "img",
            "image_url"
        )
        directKeys.forEach { key ->
            val value = photoObj.optString(key)
            if (!value.isNullOrBlank()) {
                return value
            }
        }

        val nestedPicture = photoObj.optJSONObject("picture")
            ?: photoObj.optJSONObject("image")
        nestedPicture?.let { nested ->
            directKeys.forEach { key ->
                val value = nested.optString(key)
                if (!value.isNullOrBlank()) {
                    return value
                }
            }
        }
        return null
    }

    private fun resolveCredit(photoObj: JSONObject): String? {
        val directCredit = photoObj.optString("photographer")
        if (!directCredit.isNullOrBlank()) {
            return directCredit
        }
        val nested = photoObj.optJSONObject("photographer")
        return nested?.optString("name") ?: nested?.optString("display")
    }

    private fun requestText(url: String, contextLabel: String): String? {
        return try {
            val connection = URL(url).openConnection() as? HttpURLConnection ?: return null
            connection.requestMethod = "GET"
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.connect()
            val body = if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                is2String(connection.inputStream)
            } else {
                Log.w(DEBUG_TAG, "$contextLabel HTTP ${connection.responseCode}")
                null
            }
            connection.disconnect()
            body
        } catch (e: Exception) {
            Log.w(DEBUG_TAG, "$contextLabel fetch failed", e)
            null
        }
    }

    private fun hasStateVectors(payload: String): Boolean {
        return try {
            val obj = JSONObject(payload)
            val states = obj.optJSONArray("states")
            states != null && states.length() > 0
        } catch (e: Exception) {
            false
        }
    }

    private fun downloadBitmap(url: String): Bitmap? {
        return try {
            val connection = URL(url).openConnection() as? HttpURLConnection ?: return null
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.connect()
            val bitmap = if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                BitmapFactory.decodeStream(connection.inputStream)
            } else {
                Log.w(DEBUG_TAG, "Image download HTTP ${connection.responseCode}")
                null
            }
            connection.disconnect()
            bitmap
        } catch (e: Exception) {
            Log.w(DEBUG_TAG, "Image download failed", e)
            null
        }
    }
}
