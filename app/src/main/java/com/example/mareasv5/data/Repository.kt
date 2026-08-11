package com.example.mareasv5.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class Repository {
    private val localZone = ZoneId.of("Europe/Madrid")
    private val displayDate = DateTimeFormatter.ISO_LOCAL_DATE
    private val displayTime = DateTimeFormatter.ofPattern("HH:mm")

    suspend fun load(latitude: Double, longitude: Double): AppData = coroutineScope {
        val stations = Apis.ihm.stations().estaciones.puertos
        val station = stations.minByOrNull {
            distance(latitude, longitude, it.lat.toDouble(), it.lon.toDouble())
        } ?: error("No se encontró una estación del IHM")

        val tideDeferred = async { Apis.ihm.tides(id = station.id) }
        val weatherDeferred = async { Apis.weather.current(latitude, longitude) }
        val marineDeferred = async { Apis.marine.current(latitude, longitude) }

        val tideResponse = tideDeferred.await().mareas
        val todayLocal = LocalDate.now(localZone)
        val nowLocal = LocalTime.now(localZone)
        val currentHour = nowLocal.hour + nowLocal.minute / 60.0

        val localEvents = tideResponse.datos.marea.mapNotNull { raw ->
            toLocalEvent(raw, tideResponse.fecha)
        }.filter { event ->
            event.localDate == todayLocal.format(displayDate)
        }.sortedBy { it.hourDecimal }

        if (localEvents.size < 2) {
            error("El IHM no devolvió predicciones suficientes para la fecha local de hoy")
        }

        val anchors = createAnchors(localEvents)
        val curve = (0..96).map { index ->
            val hour = index / 4.0
            TidePoint(hour, interpolate(anchors, hour))
        }
        val currentHeight = interpolate(anchors, currentHour)
        val rising = interpolate(anchors, (currentHour + 0.1).coerceAtMost(24.0)) >= currentHeight
        val next = localEvents.firstOrNull { it.hourDecimal > currentHour }

        val weather = weatherDeferred.await().current
        val marine = marineDeferred.await().current

        AppData(
            latitude = latitude,
            longitude = longitude,
            tide = TideView(
                station = "${tideResponse.puerto} (IHM ${station.id})",
                curve = curve,
                currentHeight = currentHeight,
                rising = rising,
                next = next,
                events = localEvents
            ),
            temperature = weather?.temperature_2m ?: 0.0,
            apparentTemperature = weather?.apparent_temperature ?: 0.0,
            humidity = weather?.relative_humidity_2m ?: 0,
            pressure = weather?.surface_pressure ?: 0.0,
            uvIndex = weather?.uv_index ?: 0.0,
            windSpeed = weather?.wind_speed_10m ?: 0.0,
            windGusts = weather?.wind_gusts_10m ?: 0.0,
            waveHeight = marine?.wave_height ?: 0.0,
            wavePeriod = marine?.wave_period ?: 0.0
        )
    }

    private fun toLocalEvent(raw: IhmEvent, responseDate: String?): LocalTideEvent? {
        val date = parseDate(raw.fecha ?: responseDate ?: return null) ?: return null
        val time = parseTime(raw.hora) ?: return null

        // IHM annual tide prediction times are UTC. Convert them to official local time.
        val utcDateTime = LocalDateTime.of(date, time).atZone(ZoneOffset.UTC)
        val localDateTime = utcDateTime.withZoneSameInstant(localZone)

        return LocalTideEvent(
            localDate = localDateTime.toLocalDate().format(displayDate),
            localTime = localDateTime.toLocalTime().format(displayTime),
            type = raw.tipo,
            height = raw.altura,
            hourDecimal = localDateTime.hour + localDateTime.minute / 60.0
        )
    }

    private fun parseDate(value: String): LocalDate? {
        val clean = value.trim().substringBefore("T").substringBefore(" ")
        val formats = listOf(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd")
        )
        return formats.firstNotNullOfOrNull { format ->
            runCatching { LocalDate.parse(clean, format) }.getOrNull()
        }
    }

    private fun parseTime(value: String): LocalTime? {
        val clean = value.trim()
        val formats = listOf(
            DateTimeFormatter.ofPattern("H:mm"),
            DateTimeFormatter.ofPattern("HH:mm"),
            DateTimeFormatter.ofPattern("H:mm:ss"),
            DateTimeFormatter.ofPattern("HH:mm:ss")
        )
        return formats.firstNotNullOfOrNull { format ->
            runCatching { LocalTime.parse(clean, format) }.getOrNull()
        }
    }

    private fun createAnchors(events: List<LocalTideEvent>): List<Pair<Double, Double>> {
        val anchors = events.map { it.hourDecimal to it.height }.toMutableList()
        if (anchors.first().first > 0.0) anchors.add(0, 0.0 to anchors.first().second)
        if (anchors.last().first < 24.0) anchors.add(24.0 to anchors.last().second)
        return anchors
    }

    private fun interpolate(anchors: List<Pair<Double, Double>>, hour: Double): Double {
        val pair = anchors.zipWithNext().firstOrNull {
            hour >= it.first.first && hour <= it.second.first
        } ?: return anchors.last().second
        val x0 = pair.first.first
        val x1 = pair.second.first
        val y0 = pair.first.second
        val y1 = pair.second.second
        val fraction = ((hour - x0) / (x1 - x0)).coerceIn(0.0, 1.0)
        return y0 + (y1 - y0) * (1 - cos(PI * fraction)) / 2
    }

    private fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val radius = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val value = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * radius * asin(sqrt(value))
    }
}
