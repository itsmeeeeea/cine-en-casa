package es.paco.cine.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Una fecha señalada o un cumpleaños, con la próxima vez que cae. */
data class Fecha(val title: String, val day: LocalDate, val years: Int? = null) {
    fun inDays(today: LocalDate): Long = ChronoUnit.DAYS.between(today, day)
}

/** Un dato de ejercicio del día con su objetivo. */
data class Actividad(val name: String, val unit: String, val value: Int?, val goal: Int)

/** Lo que enseña el salvapantallas con panel y no sale de otro sitio: se escribe o se manda desde el móvil. */
object Panel {
    /** Apartados que se pueden enseñar u ocultar. */
    val parts = listOf("tiempo" to "El tiempo", "citas" to "Próximas citas", "fechas" to "Cumpleaños y fechas", "compra" to "Lista de la compra", "ejercicio" to "Ejercicio")

    private class Dato(val key: String, val name: String, val unit: String, val goal: Int, /** Por encima, un punto de miles era en realidad un decimal. */ val max: Int)
    private val datos = listOf(Dato("pasos", "Pasos", "", 8000, 200_000), Dato("energia", "Energía", "kcal", 500, 10_000), Dato("minutos", "Ejercicio", "min", 30, 1440))

    private val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private val line = Regex("""^\s*(\d{1,2})\s*(?:[/.\-]|\s+de\s+|\s+)\s*(\d{1,2}|\p{L}{3,})(?:\s*(?:[/.\-]|\s+del?\s+|\s)\s*(\d{4}))?[\s,:\-–]+(.+?)\s*$""", RegexOption.IGNORE_CASE)

    private class Anual(val title: String, val day: Int, val month: Int, val year: Int?)

    private fun read(text: String): Anual? {
        val m = line.find(text) ?: return null
        val day = m.groupValues[1].toInt()
        val mo = m.groupValues[2].lowercase()
        val month = mo.toIntOrNull() ?: (months.indexOfFirst { it.startsWith(mo) || mo == "setiembre" && it == "septiembre" } + 1)
        // El año bisiesto deja poner el 29 de febrero.
        if (month !in 1..12 || runCatching { LocalDate.of(2024, month, day) }.isFailure) return null
        return Anual(m.groupValues[4], day, month, m.groupValues[3].toIntOrNull())
    }

    /** Las líneas que no se entienden («12/3 Ana», «12 de marzo de 1980 Ana»). */
    fun badDates(lines: List<String>): List<String> = lines.filter { read(it) == null }

    private val special = Regex("(?i)cumple|birthday|aniversario|\\bsanto\\b|onom[aá]stica")
    fun isSpecial(e: CalEvent) = e.allDay && special.containsMatchIn(e.title)

    /** Las próximas fechas: las escritas desde el móvil y los cumpleaños del calendario. */
    fun dates(lines: List<String>, events: List<CalEvent>, today: LocalDate): List<Fecha> {
        fun on(y: Int, a: Anual) = LocalDate.of(y, a.month, 1).let { it.withDayOfMonth(minOf(a.day, it.lengthOfMonth())) }
        val mine = lines.mapNotNull { read(it) }.map { a ->
            val day = on(today.year, a).let { if (it.isBefore(today)) on(today.year + 1, a) else it }
            Fecha(a.title, day, a.year?.let { day.year - it }?.takeIf { it > 0 })
        }
        val theirs = events.filter { isSpecial(it) }.map { Fecha(it.title, maxOf(it.start.toLocalDate(), today)) }
        return (mine + theirs).distinctBy { it.title.lowercase() to it.day }.sortedBy { it.day }
    }

    fun activity(c: ServerConfig, today: LocalDate): List<Actividad> = datos.map { d ->
        Actividad(d.name, d.unit, c.panelFit[d.key]?.takeIf { c.panelFitDay == today.toString() }, c.panelTargets[d.key] ?: d.goal)
    }

    fun target(c: ServerConfig, key: String): Int = c.panelTargets[key] ?: datos.first { it.key == key }.goal

    /**
     * Un número tal como lo escriben Atajos o una persona: «4.230», «320,5 kcal»… Si vienen varias
     * líneas (una por muestra), las suma.
     */
    fun number(text: String, max: Int): Int? {
        val all = text.lines().mapNotNull { l ->
            val s = Regex("\\d[\\d.,]*").find(l)?.value?.trimEnd('.', ',') ?: return@mapNotNull null
            val cut = s.lastIndexOfAny(charArrayOf('.', ','))
            if (cut < 0) return@mapNotNull s.toDoubleOrNull()
            val sep = s[cut]
            val whole = s.substring(0, cut).filter { it.isDigit() }
            val tail = s.substring(cut + 1)
            val mixed = s.any { (it == '.' || it == ',') && it != sep }
            val thousands = (whole + tail).toDoubleOrNull()?.takeIf { tail.length == 3 && !mixed && cut in 1..7 && s[0] != '0' && it <= max }
            thousands ?: "$whole.$tail".toDoubleOrNull()
        }
        return if (all.isEmpty()) null else Math.round(all.sum()).toInt().takeIf { it in 0..max }
    }

    private fun lines(v: String) = v.lines().map { it.trim().take(120) }.filter { it.isNotEmpty() }.take(100)

    /**
     * Guarda lo que llega del móvil, de la página /panel o de un atajo del iPhone. Solo cambia los datos que vienen.
     * Devuelve la configuración nueva y qué decir.
     */
    fun receive(c: ServerConfig, body: String, today: LocalDate): Pair<ServerConfig, String> {
        val j = runCatching { JSONObject(body) }.getOrNull() ?: throw IllegalArgumentException("No entiendo lo que ha llegado")
        // Un atajo puede mandar la lista como texto o como lista.
        fun text(k: String): String? = if (!j.has(k) || j.isNull(k)) null else j.optJSONArray(k)?.let { a -> (0 until a.length()).joinToString("\n") { a.optString(it) } } ?: j.optString(k)
        var n = c
        val said = mutableListOf<String>()
        text("compra")?.let { n = n.copy(panelBuy = lines(it)); said += "compra (${n.panelBuy.size})" }
        text("objetivos")?.let { n = n.copy(panelGoals = lines(it)) ; said += "objetivos" }
        text("fechas")?.let {
            val l = lines(it)
            val bad = badDates(l)
            require(bad.isEmpty()) { "No entiendo esta fecha: «${bad.first()}». Escríbela como 12/3 Ana" }
            n = n.copy(panelDates = l); said += "fechas (${l.size})"
        }
        val fit = mutableMapOf<String, Int>()
        for (d in datos) {
            text(d.key)?.let { v ->
                val x = (j.opt(d.key) as? Number)?.toDouble()?.let { Math.round(it).toInt() } ?: number(v, d.max)
                if (x != null && x in 0..d.max) fit[d.key] = x
            }
            text("meta_" + d.key)?.let { v ->
                val x = number(v, d.max)
                n = n.copy(panelTargets = if (x == null || x == 0) n.panelTargets - d.key else n.panelTargets + (d.key to x))
            }
        }
        if (fit.isNotEmpty()) {
            val old = if (n.panelFitDay == today.toString()) n.panelFit else emptyMap()
            n = n.copy(panelFit = old + fit, panelFitDay = today.toString()); said += "ejercicio"
        }
        if (n === c) throw IllegalArgumentException("No ha llegado ningún dato")
        return n to "Guardado en KITTV" + if (said.isEmpty()) "" else ": " + said.joinToString(", ")
    }
}
