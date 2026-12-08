package es.paco.cine.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal fun httpGet(url: String, timeoutMs: Int = 10_000): String? {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs * 2
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "CineEnCasa/1.0 (Android)")
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }
}

private fun JSONArray?.objs(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

// ---------------------------------------------------------------- Ubicación

data class Place(val city: String, val lat: Double, val lon: Double, val regionCode: String)

object Regions {
    /** Código ISO de comunidad (MD, AN…) → prefijo NUTS2 que usan los avisos de AEMET/MeteoAlarm. */
    val nuts = mapOf(
        "AN" to "ES61", "AR" to "ES24", "AS" to "ES12", "IB" to "ES53", "CN" to "ES70", "CB" to "ES13",
        "CL" to "ES41", "CM" to "ES42", "CT" to "ES51", "EX" to "ES43", "GA" to "ES11", "RI" to "ES23",
        "MD" to "ES30", "MC" to "ES62", "NC" to "ES22", "PV" to "ES21", "VC" to "ES52", "CE" to "ES63", "ML" to "ES64",
    )

    /** Nombres (normalizados) de comunidad → código. */
    private val names = listOf(
        "andaluc" to "AN", "aragon" to "AR", "asturias" to "AS", "balear" to "IB", "illes" to "IB", "canari" to "CN",
        "cantabria" to "CB", "castilla y leon" to "CL", "castile and leon" to "CL", "castilla la mancha" to "CM",
        "castile la mancha" to "CM", "catalu" to "CT", "catalonia" to "CT", "catalunya" to "CT", "extremadura" to "EX",
        "galicia" to "GA", "rioja" to "RI", "madrid" to "MD", "murcia" to "MC", "navarr" to "NC", "pais vasco" to "PV",
        "basque" to "PV", "euskadi" to "PV", "valencia" to "VC", "valenciana" to "VC", "ceuta" to "CE", "melilla" to "ML",
    )

    fun codeFromName(name: String): String {
        val n = NameParser.normalize(name)
        return names.firstOrNull { n.contains(it.first) }?.second ?: ""
    }

    /** Palabras para reconocer el canal autonómico de cada comunidad en la lista de canales. */
    val regionalChannels = mapOf(
        "AN" to listOf("canal sur", "andalucia tv"), "AR" to listOf("aragon tv"), "AS" to listOf("tpa"),
        "IB" to listOf("ib3"), "CN" to listOf("television canaria", "tv canaria"), "CB" to listOf("cantabria"),
        "CL" to listOf("la 8", "cyl"), "CM" to listOf("cmm"), "CT" to listOf("tv3", "3cat", "324", "super3", "sx3", "esport3"),
        "EX" to listOf("canal extremadura"), "GA" to listOf("tvg", "galicia"), "RI" to listOf("tvr", "rioja"),
        "MD" to listOf("telemadrid", "la otra"), "MC" to listOf("la 7", "7rm"), "NC" to listOf("navarra"),
        "PV" to listOf("etb"), "VC" to listOf("a punt", "apunt"), "CE" to listOf("ceuta"), "ML" to listOf("melilla"),
    )
}

object LocationService {
    /** Ubicación por defecto (Paco): Manzanares, Ciudad Real. */
    val DEFAULT = Place("Manzanares", 38.9993, -3.3708, "CM")

    /** Ubicación aproximada por la conexión a internet (nivel ciudad). */
    fun byIp(): Place? {
        val j = httpGet("https://ipapi.co/json/")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val lat = j.optDouble("latitude"); val lon = j.optDouble("longitude")
        if (lat.isNaN() || lon.isNaN()) return null
        val code = j.optString("region_code").uppercase().takeIf { it in Regions.nuts } ?: Regions.codeFromName(j.optString("region"))
        return Place(j.optString("city"), lat, lon, code)
    }

    /** Busca una ciudad escrita a mano. */
    fun byName(city: String): Place? {
        val q = URLEncoder.encode(city, "UTF-8")
        val j = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&language=es&countryCode=ES")
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val r = j.optJSONArray("results").objs().firstOrNull() ?: return null
        return Place(r.optString("name"), r.getDouble("latitude"), r.getDouble("longitude"), Regions.codeFromName(r.optString("admin1")))
    }
}

// ---------------------------------------------------------------- Tiempo

data class Weather(val temp: Int, val code: Int, val max: Int?, val min: Int?) {
    val description: String get() = when (code) {
        0 -> "Despejado"; 1, 2 -> "Poco nuboso"; 3 -> "Nublado"; 45, 48 -> "Niebla"
        51, 53, 55, 56, 57 -> "Llovizna"; 61, 63, 65, 66, 67, 80, 81, 82 -> "Lluvia"
        71, 73, 75, 77, 85, 86 -> "Nieve"; 95, 96, 99 -> "Tormenta"; else -> ""
    }
}

object WeatherService {
    fun get(lat: Double, lon: Double): Weather? {
        val j = httpGet(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1",
        )?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val cur = j.optJSONObject("current") ?: return null
        val daily = j.optJSONObject("daily")
        return Weather(
            Math.round(cur.optDouble("temperature_2m")).toInt(),
            cur.optInt("weather_code", -1),
            daily?.optJSONArray("temperature_2m_max")?.optDouble(0)?.takeIf { !it.isNaN() }?.let { Math.round(it).toInt() },
            daily?.optJSONArray("temperature_2m_min")?.optDouble(0)?.takeIf { !it.isNaN() }?.let { Math.round(it).toInt() },
        )
    }
}

// ---------------------------------------------------------------- Avisos AEMET

data class Warning(val level: String, val text: String, val area: String, val onset: String, val expires: String)

object WarningService {
    /** Avisos oficiales de AEMET (publicados en MeteoAlarm) para la comunidad indicada. */
    fun get(regionCode: String): List<Warning> {
        val prefix = Regions.nuts[regionCode] ?: return emptyList()
        val j = httpGet("https://feeds.meteoalarm.org/api/v1/warnings/feeds-spain", 15_000)
            ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val now = OffsetDateTime.now()
        val fmt = DateTimeFormatter.ofPattern("EEE d, HH:mm", java.util.Locale("es", "ES"))
        val out = mutableListOf<Warning>()
        for (w in j.optJSONArray("warnings").objs()) {
            val alert = w.optJSONObject("alert") ?: continue
            if (alert.optString("msgType") == "Cancel") continue
            val info = alert.optJSONArray("info").objs().firstOrNull { it.optString("language").startsWith("es") } ?: continue
            val expires = runCatching { OffsetDateTime.parse(info.optString("expires")) }.getOrNull() ?: continue
            if (expires.isBefore(now)) continue
            val areas = info.optJSONArray("area").objs().filter { a ->
                a.optJSONArray("geocode").objs().any { it.optString("value").startsWith(prefix) }
            }
            if (areas.isEmpty()) continue
            val event = info.optString("event")
            val level = when {
                event.contains("rojo", true) -> "rojo"
                event.contains("naranja", true) -> "naranja"
                else -> "amarillo"
            }
            val onset = runCatching { OffsetDateTime.parse(info.optString("onset")) }.getOrNull()
            out += Warning(
                level = level,
                text = event.replace(Regex("(?i)^aviso de "), "").replaceFirstChar { it.uppercase() },
                area = areas.joinToString(", ") { it.optString("areaDesc") },
                onset = onset?.atZoneSameInstant(ZoneId.systemDefault())?.format(fmt) ?: "",
                expires = expires.atZoneSameInstant(ZoneId.systemDefault()).format(fmt),
            )
        }
        val order = mapOf("rojo" to 0, "naranja" to 1, "amarillo" to 2)
        return out.distinctBy { it.text + it.area + it.onset }.sortedBy { order[it.level] ?: 3 }
    }
}

// ---------------------------------------------------------------- TV en directo

data class Channel(val name: String, val url: String, val logo: String?, val referer: String?, val group: String, val country: String = "")

object ChannelService {
    private val rtve = listOf("La 1", "La 2", "24h", "Clan", "Teledeporte")
    /**
     * Lista negra de Paco: canales que no deben salir nunca, aunque cambie la lista de tdtchannels.
     * Para añadir uno, escribe aquí una parte de su nombre (sin importar mayúsculas ni tildes).
     */
    private val blacklist = listOf(
        "el toro",
        "trece",
        "13tv",
        "13 tv",
        "caza",
    )

    private fun blacklisted(name: String): Boolean {
        val n = NameParser.normalize(name)
        return blacklist.any { n.contains(NameParser.normalize(it)) }
    }

    private val radioName = Regex("""(?i)(\bradio\b|\brne\b|\bcadena ser\b|\bcope\b|\bonda cero\b|\bfm\b)""")

    private fun parse(url: String): List<Channel> {
        val j = httpGet(url, 15_000)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        val all = mutableListOf<Channel>()
        for (country in j.optJSONArray("countries").objs()) {
            val countryName = country.optString("name").let { if (it.equals("Spain", true)) "España" else it }
            for (ambit in country.optJSONArray("ambits").objs()) {
                val group = ambit.optString("name")
                for (c in ambit.optJSONArray("channels").objs()) {
                    val opt = c.optJSONArray("options").objs().firstOrNull {
                        val f = it.optString("format").lowercase()
                        val u = it.optString("url")
                        (f == "m3u8" || f == "mp3" || f == "aac" || f == "stream" || u.contains(".m3u8") || u.contains(".mp3") || u.contains(".aac")) &&
                            !u.contains("youtube", true) && u.startsWith("http")
                    } ?: continue
                    all += Channel(c.optString("name"), opt.optString("url"), c.optString("logo").ifBlank { null }, c.optString("referer").ifBlank { null }, group, countryName)
                }
            }
        }
        return all
    }

    /**
     * Televisiones con emisión oficial en abierto (lista pública de TDTChannels, enlaces de las propias cadenas).
     * Sin YouTube y sin emisoras de radio, que van en su propia pestaña.
     */
    fun tv(regionCode: String): List<Channel> {
        val all = parse("https://www.tdtchannels.com/lists/tv.json").filter { !radioName.containsMatchIn(it.name) && !blacklisted(it.name) }
        val norm = { s: String -> NameParser.normalize(s) }
        val first = rtve.mapNotNull { n -> all.firstOrNull { norm(it.name) == norm(n) } }
        val keys = Regions.regionalChannels[regionCode].orEmpty()
        val regional = all.filter { ch -> keys.any { k -> norm(ch.name).contains(k) } && ch !in first }
        val rest = all.filter { it !in first && it !in regional }
        return (first + regional + rest).distinctBy { norm(it.name) }
    }

    fun radio(): List<Channel> =
        parse("https://www.tdtchannels.com/lists/radio.json").distinctBy { NameParser.normalize(it.name) }
}

// ---------------------------------------------------------------- Calendario (iCal)

data class CalEvent(val title: String, val start: LocalDateTime, val allDay: Boolean, val location: String)

object CalendarService {
    fun upcoming(url: String, days: Long = 3): List<CalEvent> {
        val fixed = url.trim().replaceFirst(Regex("^webcal://", RegexOption.IGNORE_CASE), "https://")
        val text = httpGet(fixed, 15_000) ?: return emptyList()
        val lines = text.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").split("\n")
        val now = LocalDateTime.now()
        val limit = now.toLocalDate().plusDays(days + 1).atStartOfDay()
        val out = mutableListOf<CalEvent>()
        var inEvent = false
        var summary = ""; var location = ""; var start: Pair<LocalDateTime, Boolean>? = null
        for (raw in lines) {
            val line = raw.trimEnd()
            when {
                line == "BEGIN:VEVENT" -> { inEvent = true; summary = ""; location = ""; start = null }
                line == "END:VEVENT" -> {
                    inEvent = false
                    val st = start
                    if (st != null && summary.isNotBlank()) {
                        val endOk = if (st.second) !st.first.toLocalDate().isBefore(now.toLocalDate()) else st.first.isAfter(now.minusHours(1))
                        if (endOk && st.first.isBefore(limit)) out += CalEvent(unescape(summary), st.first, st.second, unescape(location))
                    }
                }
                inEvent && line.startsWith("SUMMARY") -> summary = line.substringAfter(':')
                inEvent && line.startsWith("LOCATION") -> location = line.substringAfter(':')
                inEvent && line.startsWith("DTSTART") -> start = parseDate(line)
            }
        }
        return out.sortedBy { it.start }.take(4)
    }

    private fun unescape(s: String) = s.replace("\\,", ",").replace("\\;", ";").replace("\\n", " ").replace("\\N", " ")

    private fun parseDate(line: String): Pair<LocalDateTime, Boolean>? {
        val params = line.substringBefore(':')
        val value = line.substringAfter(':').trim()
        return runCatching {
            if (params.contains("VALUE=DATE") && !params.contains("DATE-TIME") || value.length == 8) {
                LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay() to true
            } else {
                val v = value.removeSuffix("Z")
                val ldt = LocalDateTime.parse(v, DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                val zone = when {
                    value.endsWith("Z") -> ZoneId.of("UTC")
                    params.contains("TZID=") -> runCatching { ZoneId.of(params.substringAfter("TZID=").substringBefore(';')) }.getOrDefault(ZoneId.systemDefault())
                    else -> ZoneId.systemDefault()
                }
                ZonedDateTime.of(ldt, zone).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() to false
            }
        }.getOrNull()
    }
}

// ---------------------------------------------------------------- Cámaras Tapo

object CameraService {
    /** Dispositivos de la red con el puerto RTSP (554) abierto: las cámaras Tapo lo usan. */
    fun rtspUrl(ip: String, user: String, pass: String, hd: Boolean = true): String {
        val u = java.net.URLEncoder.encode(user, "UTF-8").replace("+", "%20")
        val p = java.net.URLEncoder.encode(pass, "UTF-8").replace("+", "%20")
        return "rtsp://$u:$p@$ip:554/${if (hd) "stream1" else "stream2"}"
    }
}
