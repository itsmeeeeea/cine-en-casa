package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val es = Locale("es", "ES")

/** Hora, tiempo, avisos de AEMET y próximos eventos, arriba a la derecha de la pantalla principal. */
@Composable
fun CornerInfo(vm: AppViewModel, modifier: Modifier = Modifier) {
    val extras by vm.extras.collectAsState()
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(10_000)
        }
    }
    Column(modifier.width(380.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF16161C)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(horizontalAlignment = Alignment.End) {
                Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text(now.format(DateTimeFormatter.ofPattern("EEEE d MMM", es)), color = TextDim, fontSize = 11.sp)
            }
            val w = extras.weather
            if (w != null) {
                Box(Modifier.width(1.dp).height(34.dp).background(Color(0x40FFFFFF)))
                Column {
                    Text("${w.temp}°  ${w.description}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOfNotNull(extras.place.ifBlank { null }, if (w.max != null && w.min != null) "máx ${w.max}° mín ${w.min}°" else null).joinToString(" · "),
                        color = TextDim, fontSize = 11.sp, maxLines = 1,
                    )
                }
            }
        }
        extras.warnings.take(2).forEach { wa ->
            val bg = when (wa.level) { "rojo" -> Color(0xFFD32F2F); "naranja" -> Color(0xFFF57C00); else -> Color(0xFFF5C518) }
            val fg = if (wa.level == "amarillo") Color(0xFF1A1205) else Color.White
            Text(
                "⚠ ${wa.text}: ${wa.area}" + if (wa.onset.isNotBlank()) " (${wa.onset} a ${wa.expires})" else "",
                color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        if (extras.events.isNotEmpty()) {
            Column(
                Modifier.width(380.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF16161C)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                extras.events.take(3).forEach { e ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(dayLabel(e.start, e.allDay), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(96.dp))
                        Text(e.title, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun dayLabel(t: LocalDateTime, allDay: Boolean): String {
    val today = LocalDate.now()
    val day = when (t.toLocalDate()) {
        today -> "Hoy"
        today.plusDays(1) -> "Mañana"
        else -> t.format(DateTimeFormatter.ofPattern("EEE d", es)).replaceFirstChar { it.uppercase() }
    }
    return if (allDay) day else "$day ${t.format(DateTimeFormatter.ofPattern("HH:mm"))}"
}
