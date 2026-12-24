package com.measurecam.capture

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.measurecam.util.Chainage
import com.measurecam.util.LocationHelper
import com.measurecam.util.WeatherService
import java.util.concurrent.Executors

/**
 * 负责取景页的环境信息跟踪：持续定位、节流反查地址与天气预报轮询。
 * 统一托管线程与回调生命周期，避免 MainActivity 直接维护大量状态字段。
 */
class CameraEnvironmentTracker(
    private val context: Context,
    private val isWeatherEnabled: () -> Boolean,
    private val isActive: () -> Boolean,
    private val onUpdated: () -> Unit
) {
    var lat: Double? = null
        private set
    var lon: Double? = null
        private set
    var address: String? = null
        private set
    var weatherLine: String? = null
        private set

    private var geocodedLat = Double.NaN
    private var geocodedLon = Double.NaN
    private var weatherLoading = false
    private var lastWeatherCheck = 0L
    private var released = false

    private val weatherExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val weatherTick = object : Runnable {
        override fun run() {
            requestWeather()
            handler.postDelayed(this, WEATHER_POLL_INTERVAL_MS)
        }
    }

    fun startLocationTracking() {
        if (!LocationHelper.hasPermission(context)) return
        LocationHelper.startTracking(context) { la, lo ->
            if (released) return@startTracking
            lat = la
            lon = lo
            requestWeather()
            onUpdated()

            val moved = if (geocodedLat.isNaN() || geocodedLon.isNaN()) Double.MAX_VALUE
            else Chainage.distanceMeters(geocodedLat, geocodedLon, la, lo)
            if (address.isNullOrBlank() || moved > GEOCODE_DISTANCE_THRESHOLD_M) {
                geocodedLat = la
                geocodedLon = lo
                LocationHelper.reverseGeocode(context, la, lo) { addr ->
                    if (!released && !addr.isNullOrBlank()) {
                        address = addr
                        onUpdated()
                    }
                }
            }
        }
    }

    fun resumeWeather() {
        handler.removeCallbacks(weatherTick)
        handler.post(weatherTick)
    }

    fun pauseWeather() {
        handler.removeCallbacks(weatherTick)
    }

    fun requestWeather() {
        if (released || !isWeatherEnabled() || !isActive()) return
        val la = lat ?: return
        val lo = lon ?: return
        weatherLine = WeatherService.cached(context, la, lo)
        onUpdated()

        val now = System.currentTimeMillis()
        if (weatherLoading || now - lastWeatherCheck < WEATHER_MIN_RETRY_MS) return
        lastWeatherCheck = now
        weatherLoading = true

        weatherExecutor.execute {
            runCatching { WeatherService.refresh(context.applicationContext, la, lo) }
            handler.post {
                weatherLoading = false
                if (!released && isActive()) {
                    weatherLine = WeatherService.cached(context, lat, lon)
                    onUpdated()
                }
            }
        }
    }

    fun snapshotWeather(enabled: Boolean): String? =
        if (enabled) WeatherService.cached(context, lat, lon) ?: WEATHER_UNAVAILABLE else null

    fun currentWeatherDisplay(enabled: Boolean): String? =
        if (enabled) weatherLine ?: WEATHER_UNAVAILABLE else null

    fun release() {
        released = true
        handler.removeCallbacks(weatherTick)
        LocationHelper.stopTracking()
        weatherExecutor.shutdown()
    }

    companion object {
        private const val GEOCODE_DISTANCE_THRESHOLD_M = 200.0
        private const val WEATHER_POLL_INTERVAL_MS = 60_000L
        private const val WEATHER_MIN_RETRY_MS = 30_000L
        const val WEATHER_UNAVAILABLE = "天气：未获取"
    }
}
