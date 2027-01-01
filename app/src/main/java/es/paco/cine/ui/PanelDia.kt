package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.paco.cine.data.Actividad
import es.paco.cine.data.CalEvent
import es.paco.cine.data.Fecha
import es.paco.cine.data.Weather
import es.paco.cine.ui.skin.reloj.Icono
import es.paco.cine.ui.skin.reloj.Iconos
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Salvapantallas con el panel del día. Se dibuja encima de la foto.
 * No usa nada de Android, para poder sacar capturas con Compose Desktop.
 */

/** Lo que enseña el panel. Lo que es null no se enseña; vacío, se enseña diciendo que no hay nada. */
class DatosPanel(
    val now: LocalDateTime,
    val place: String = "",
    val weather: Weather? = null,
    val citas: List<CalEvent>? = null,
    /** Por qué no hay citas, si es que no se puede leer el calendario. */
    val sinCitas: String = "Sin citas a la vista",
    val fechas: List<Fecha>? = null,
    val compra: List<String>? = null,
    val actividad: List<Actividad>? = null,
    val objetivos: List<String> = emptyList(),
)

private val ES = Locale("es", "ES")
private val Suave = Color(0xFFD5D5DC)
private val HORA = DateTimeFormatter.ofPattern("HH:mm")
private const val FILAS = 5

private fun cerca(d: LocalDate, today: LocalDate): String = when (val n = java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
    in Long.MIN_VALUE..0L -> "Hoy"
    1L -> "Mañana"
    in 2L..6L -> d.format(DateTimeFormatter.ofPattern("EEEE", ES)).replaceFirstChar { it.uppercase() }
    else -> if (n < 360) d.format(DateTimeFormatter.ofPattern("d MMM", ES)).removeSuffix(".") else d.format(DateTimeFormatter.ofPattern("d MMM yyyy", ES))
}

private fun miles(n: Int) = "%,d".format(ES, n)

@Composable
fun PanelDia(d: DatosPanel, acento: Color, modifier: Modifier = Modifier) {
    val today = d.now.toLocalDate()
    Box(
        modifier.fillMaxSize()
            .background(Brush.verticalGradient(0f to Color(0x99000000), 0.3f to Color(0x80000000), 0.45f to Color(0x33000000), 0.6f to Color(0x66000000), 1f to Color(0xCC000000))),
    ) {
        // Cada pocos minutos se mueve un poco, para que no se marque en la pantalla.
        val paso = d.now.minute / 3 % 4
        Column(Modifier.fillMaxSize().offset(x = (if (paso % 2 == 0) 0 else 5).dp, y = (if (paso < 2) 0 else 4).dp).padding(horizontal = 48.dp, vertical = 36.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(d.now.format(HORA), color = Color.White, fontSize = 120.sp, lineHeight = 120.sp, fontWeight = FontWeight.Light)
                    Text(
                        d.now.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", ES)).replaceFirstChar { it.uppercase() },
                        color = Color.White, fontSize = 28.sp, modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (d.weather != null) Tiempo(d.weather, d.place, d.now)
            }
            Box(Modifier.weight(1f))
            val hay = listOfNotNull(d.citas, d.fechas, d.compra, d.actividad).size
            if (hay > 0) Row(Modifier.fillMaxWidth().height(286.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // Con uno o dos apartados no se estiran de lado a lado.
                val m = if (hay < 3) Modifier.width(384.dp) else Modifier.weight(1f)
                d.citas?.let { l ->
                    Apartado("Próximas citas", m) {
                        if (l.isEmpty()) Nada(d.sinCitas)
                        Filas(l, 4) { e ->
                            val dia = cerca(e.start.toLocalDate(), today)
                            Doble(e.title, if (e.allDay || e.start.toLocalDate().isBefore(today)) dia else "$dia, ${e.start.format(HORA)}", acento, e.start.toLocalDate() <= today)
                        }
                    }
                }
                d.fechas?.let { l ->
                    Apartado("Cumpleaños y fechas", m) {
                        if (l.isEmpty()) Nada("Apúntalas desde el móvil, en Ajustes")
                        Filas(l, 4) { f ->
                            Doble(f.title, cerca(f.day, today) + (f.years?.let { if (it == 1) " · 1 año" else " · $it años" } ?: ""), acento, f.day == today)
                        }
                    }
                }
                d.compra?.let { l ->
                    Apartado("Compra", m) {
                        if (l.isEmpty()) Nada("No hay nada en la lista")
                        val caben = if (l.size > FILAS + 1) FILAS else l.size
                        l.take(caben).forEach { Linea(it) }
                        if (l.size > caben) Text("y ${l.size - caben} más", color = Suave, fontSize = 17.sp)
                    }
                }
                d.actividad?.let { l ->
                    Apartado("Ejercicio", m) {
                        // Sin datos del reloj, los objetivos escritos ocupan su sitio.
                        val con = l.filter { it.value != null }
                        con.forEach { Barra(it, acento) }
                        val sitio = FILAS - con.size - if (con.size > 1) 1 else 0
                        d.objetivos.take(sitio).forEach { Linea(it) }
                        if (con.isEmpty() && d.objetivos.isEmpty()) Nada("Hoy no ha llegado nada del móvil")
                    }
                }
            }
        }
    }
}

@Composable
private fun Tiempo(w: Weather, place: String, now: LocalDateTime) {
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icono(Iconos.weather(w.code, now.hour >= 20 || now.hour < 8), 52.dp)
            Text("${w.temp}°", color = Color.White, fontSize = 64.sp, lineHeight = 72.sp, fontWeight = FontWeight.Light)
        }
        Text(listOf(w.description, place).filter { it.isNotBlank() }.joinToString(" · "), color = Color.White, fontSize = 19.sp)
        if (w.max != null && w.min != null) Text("Máx. ${w.max}°  Mín. ${w.min}°", color = Suave, fontSize = 17.sp, modifier = Modifier.padding(top = 2.dp))
        if (w.next.isNotEmpty()) Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            w.next.take(3).forEach { n ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(n.day.format(DateTimeFormatter.ofPattern("EEE", ES)).removeSuffix(".").replaceFirstChar { it.uppercase() }, color = Suave, fontSize = 15.sp)
                    Icono(Iconos.weather(n.code, false), 26.dp, Modifier.padding(vertical = 4.dp))
                    Text("${n.max}° / ${n.min}°", color = Color.White, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun Apartado(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Color(0x8C0C0C10)).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = Suave, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        content()
    }
}

@Composable
private fun <T> Filas(l: List<T>, max: Int, fila: @Composable (T) -> Unit) = l.take(max).forEach { fila(it) }

@Composable
private fun Nada(text: String) = Text(text, color = Suave, fontSize = 18.sp)

@Composable
private fun Linea(text: String) = Text(text, color = Color.White, fontSize = 20.sp, lineHeight = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Doble(title: String, sub: String, acento: Color, hoy: Boolean) = Column {
    Text(title, color = Color.White, fontSize = 20.sp, lineHeight = 25.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(sub, color = if (hoy) acento else Suave, fontSize = 16.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Barra(a: Actividad, acento: Color) = Column(Modifier.padding(bottom = 4.dp)) {
    val v = a.value ?: 0
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(a.name, color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f), maxLines = 1)
        Text("${miles(v)} de ${miles(a.goal)} ${a.unit}".trim(), color = Suave, fontSize = 16.sp, maxLines = 1)
    }
    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x40FFFFFF))) {
        Box(Modifier.fillMaxWidth((v.toFloat() / a.goal.coerceAtLeast(1)).coerceIn(0f, 1f)).fillMaxHeight().background(acento))
    }
}
