package es.paco.cine.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CalEvent(val title: String, val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean, val location: String) {
    fun isOn(day: LocalDate): Boolean =
        !start.toLocalDate().isAfter(day) && end.isAfter(day.atStartOfDay()) || start.toLocalDate() == day
}

/** El enlace no sirve; el mensaje se enseña tal cual en la tele y en el móvil. */
class CalendarException(message: String) : Exception(message)

object CalendarService {
    /** Eventos en curso o que empiezan de hoy a [days] días vista. Lanza [CalendarException] si no se puede leer. */
    fun upcoming(url: String, days: Long = 3, max: Int = 50): List<CalEvent> {
        val fixed = url.trim().replaceFirst(Regex("^webcals?://", RegexOption.IGNORE_CASE), "https://")
        if (!fixed.startsWith("http", ignoreCase = true)) throw CalendarException("El enlace no es una dirección web")
        val conn = try {
            URL(fixed).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw CalendarException("El enlace no es una dirección web")
        }
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "CineEnCasa/1.0 (Android)")
            val code = conn.responseCode
            if (code in 500..599) throw CalendarException("El calendario no contesta ahora mismo")
            if (code !in 200..299) throw CalendarException("El enlace no funciona: cópialo otra vez")
            return conn.inputStream.bufferedReader().use { parse(it, LocalDateTime.now(), days, max) }
        } catch (e: CalendarException) {
            throw e
        } catch (e: java.io.IOException) {
            throw CalendarException("No se puede conectar con el calendario")
        } finally {
            conn.disconnect()
        }
    }

    private class Date(val local: LocalDateTime, val zone: ZoneId, val allDay: Boolean) {
        /** Hora de la tele. Los días completos no cambian de zona. */
        val here: LocalDateTime = if (allDay) local else local.atZone(zone).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
    }

    private class Raw {
        var uid = ""; var title = ""; var location = ""; var cancelled = false
        var start: Date? = null; var end: Date? = null; var duration: Duration? = null
        var rule: String? = null; var replaces: Date? = null
        val extra = mutableListOf<Date>(); val except = mutableListOf<Date>()
    }

    fun parse(reader: BufferedReader, now: LocalDateTime, days: Long = 3, max: Int = 50): List<CalEvent> {
        val raws = mutableListOf<Raw>()
        var isCalendar = false
        var ev: Raw? = null
        // Bloques dentro del evento (recordatorios): sus datos no son los del evento.
        var nested = 0
        eachLine(reader) { line ->
            val e = ev
            when {
                line.equals("BEGIN:VCALENDAR", true) -> isCalendar = true
                line.equals("BEGIN:VEVENT", true) -> { ev = Raw(); nested = 0 }
                line.equals("END:VEVENT", true) -> { e?.let { raws += it }; ev = null }
                e == null -> {}
                line.startsWith("BEGIN:", true) -> nested++
                line.startsWith("END:", true) -> nested--
                nested == 0 -> field(e, line)
            }
        }
        if (!isCalendar) throw CalendarException("Ese enlace no es de un calendario: hace falta el que acaba en .ics")

        // Citas sueltas cambiadas o anuladas dentro de una serie: sustituyen a la original.
        val replaced = raws.mapNotNull { r -> r.replaces?.let { r.uid to it.here } }.toSet()
        val until = now.toLocalDate().plusDays(days + 1).atStartOfDay()
        val out = mutableListOf<CalEvent>()
        for (r in raws) {
            val first = r.start ?: continue
            if (r.cancelled) continue
            val length = r.duration
                ?: r.end?.let { Duration.between(first.here, it.here) }?.takeIf { !it.isNegative && !it.isZero }
                ?: if (first.allDay) Duration.ofDays(1) else Duration.ZERO
            // Lo que no dice cuándo acaba se queda una hora a la vista.
            val seen = if (length.isZero) Duration.ofHours(1) else length
            val except = r.except.map { it.here }.toSet()
            for (d in dates(r, first, now.minus(seen), until)) {
                val s = d.here
                if (!s.isBefore(until) || !s.plus(seen).isAfter(now)) continue
                if (r.replaces == null && (r.uid to s in replaced || s in except)) continue
                out += CalEvent(r.title.ifBlank { "Evento sin título" }, s, s.plus(seen), first.allDay, r.location)
            }
        }
        return out.distinct().sortedWith(compareBy({ it.start }, { it.title })).take(max)
    }

    /** Une las líneas partidas (las que siguen empiezan por espacio) sin cargar el archivo entero. */
    private fun eachLine(reader: BufferedReader, use: (String) -> Unit) {
        val cur = StringBuilder()
        while (true) {
            val l = reader.readLine() ?: break
            if (l.startsWith(' ') || l.startsWith('\t')) cur.append(l, 1, l.length)
            else {
                if (cur.isNotEmpty()) use(cur.toString().trimEnd().removePrefix("\uFEFF"))
                cur.setLength(0)
                cur.append(l)
            }
        }
        if (cur.isNotEmpty()) use(cur.toString().trimEnd().removePrefix("\uFEFF"))
    }

    private fun field(e: Raw, line: String) {
        // Los dos puntos que separan nombre y valor, saltando los que vayan entre comillas.
        var quoted = false
        val colon = line.indexOfFirst { c -> if (c == '"') quoted = !quoted; c == ':' && !quoted }
        if (colon < 0) return
        val params = line.substring(0, colon)
        val value = line.substring(colon + 1).trim()
        when (params.substringBefore(';').uppercase()) {
            "UID" -> e.uid = value
            "SUMMARY" -> e.title = unescape(value)
            "LOCATION" -> e.location = unescape(value)
            "STATUS" -> e.cancelled = value.equals("CANCELLED", true)
            "DTSTART" -> e.start = date(params, value)
            "DTEND" -> e.end = date(params, value)
            "DURATION" -> e.duration = duration(value)
            "RRULE" -> e.rule = value
            "RECURRENCE-ID" -> e.replaces = date(params, value)
            "RDATE" -> value.split(',').mapNotNullTo(e.extra) { date(params, it.substringBefore('/')) }
            "EXDATE" -> value.split(',').mapNotNullTo(e.except) { date(params, it) }
        }
    }

    /** Las veces que cae el evento entre [from] y [until] (hora de la tele). */
    private fun dates(r: Raw, first: Date, from: LocalDateTime, until: LocalDateTime): List<Date> {
        val rule = r.rule
        if (rule == null || r.replaces != null) return listOf(first) + r.extra
        val out = mutableListOf<Date>()
        out += r.extra
        runCatching {
            val l = first.local
            val tz = java.util.TimeZone.getTimeZone(first.zone)
            val start = if (first.allDay) DateTime(l.year, l.monthValue - 1, l.dayOfMonth)
            else DateTime(tz, l.year, l.monthValue - 1, l.dayOfMonth, l.hour, l.minute, l.second)
            val rr = RecurrenceRule(rule, RecurrenceRule.RfcMode.RFC5545_LAX)
            // El final de la serie tiene que ser del mismo tipo que el principio.
            rr.until?.let { u ->
                if (first.allDay && !u.isAllDay) rr.until = DateTime(u.year, u.month, u.dayOfMonth)
                else if (!first.allDay && u.isAllDay) rr.until = DateTime(tz, u.year, u.month, u.dayOfMonth, 23, 59, 59)
                else if (!first.allDay && u.isFloating) rr.until = DateTime(tz, u.year, u.month, u.dayOfMonth, u.hours, u.minutes, u.seconds)
            }
            val it = rr.iterator(start)
            // Un día de margen por los cambios de zona; lo que sobra se descarta después.
            val skip = from.minusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (skip > start.timestamp) it.fastForward(skip)
            while (it.hasNext()) {
                val n = it.nextDateTime()
                val local = if (first.allDay) LocalDate.of(n.year, n.month + 1, n.dayOfMonth).atStartOfDay()
                else LocalDateTime.of(n.year, n.month + 1, n.dayOfMonth, n.hours, n.minutes, n.seconds)
                val d = Date(local, first.zone, first.allDay)
                if (!d.here.isBefore(until)) break
                out += d
            }
        }.onFailure { out += first }
        return out
    }

    private fun unescape(s: String) = Regex("\\\\(.)").replace(s) { m -> if (m.groupValues[1].lowercase() == "n") " " else m.groupValues[1] }.trim()

    private fun duration(v: String): Duration? =
        Regex("P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?").matchEntire(v.removePrefix("+"))?.let { m ->
            val n = m.groupValues.drop(1).map { it.toLongOrNull() ?: 0 }
            Duration.ofDays(n[0] * 7 + n[1]).plusHours(n[2]).plusMinutes(n[3]).plusSeconds(n[4])
        }

    private fun date(params: String, value: String): Date? = runCatching {
        val v = value.trim()
        if (v.length == 8) Date(LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(), ZoneId.systemDefault(), true)
        else {
            val name = Regex("TZID=\"?([^\";]+)", RegexOption.IGNORE_CASE).find(params)?.groupValues?.get(1)
            val zone = when {
                v.endsWith("Z") -> ZoneId.of("UTC")
                name != null -> runCatching { ZoneId.of(name) }.getOrDefault(ZoneId.systemDefault())
                else -> ZoneId.systemDefault()
            }
            Date(LocalDateTime.parse(v.removeSuffix("Z"), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")), zone, false)
        }
    }.getOrNull()
}

/** Avisos en pantalla media hora antes. Los comparten los menús y el reproductor. */
object CalendarAlerts {
    val events = MutableStateFlow<List<CalEvent>>(emptyList())
    private val shown = mutableSetOf<Pair<String, LocalDateTime>>()

    /** El siguiente evento que toca avisar, una sola vez cada uno. Los de día completo no avisan. */
    @Synchronized
    fun next(now: LocalDateTime = LocalDateTime.now()): CalEvent? =
        events.value.firstOrNull { !it.allDay && it.start.isAfter(now) && !it.start.isAfter(now.plusMinutes(30)) && (it.title to it.start) !in shown }
            ?.also { shown += it.title to it.start }
}
