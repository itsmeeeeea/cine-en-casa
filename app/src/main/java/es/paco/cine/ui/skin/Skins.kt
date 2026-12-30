package es.paco.cine.ui.skin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Skins (aspectos) de KITTV. Cada skin decide cómo se ven las pantallas; lo que hacen
 * (datos, reproducción, ajustes, teclas del mando) es común a todas.
 *
 * Para añadir una skin nueva:
 *  1. Darla de alta en [all] con una clave y un nombre.
 *  2. Darle sus colores de acento en [accentColors].
 *  3. Crear su carpeta ui/skin/<clave>/ con sus pantallas y añadir su rama en los
 *     puntos que eligen la skin (buscar "Skins.isCinema" / "when (Skins.current").
 *  Las skins anteriores no se tocan.
 */
data class SkinInfo(val key: String, val name: String)

object Skins {
    const val CLASICO = "clasico"
    const val CINEMA = "cinema"
    const val RELOJ = "reloj"

    /** Skins disponibles, en el orden en que salen en Ajustes. */
    val all = listOf(
        SkinInfo(CLASICO, "Clásico"),
        SkinInfo(CINEMA, "Cinema Editorial"),
        SkinInfo(RELOJ, "Reloj gigante"),
    )

    /** Skins que ya tienen pantallas propias y se pueden elegir en Ajustes. */
    val selectable: List<SkinInfo> get() = all.filter { it.key in ready }
    private val ready = setOf(CLASICO, RELOJ)

    /** Skin elegida (se copia de la configuración al arrancar y al cambiarla). */
    var current by mutableStateOf(CLASICO)

    val isCinema: Boolean get() = current == CINEMA && CINEMA in ready
    /** Portada con el reloj gigante dentro de una foto. Usa los acentos de Clásico. */
    val isReloj: Boolean get() = current == RELOJ

    /** Colores de acento de cada skin. Las claves (amarillo, rojo…) son las mismas en todas. */
    private val accentColors = mapOf(
        CLASICO to mapOf(
            "amarillo" to Color(0xFFF6C344),
            "rojo" to Color(0xFFE0393E),
            "blanco" to Color(0xFFD6D6D2),
            "azul" to Color(0xFF8AA4BC),
            "rosa" to Color(0xFFFF0DC7),
        ),
        CINEMA to mapOf(
            "amarillo" to Color(0xFFE8C65A),
            "rojo" to Color(0xFFDF6268),
            "blanco" to Color(0xFFF2F2F2),
            "azul" to Color(0xFF68A8E8),
            "rosa" to Color(0xFFDB8BBE),
        ),
    )

    fun accent(key: String): Color {
        val skin = if (isCinema) CINEMA else CLASICO
        return accentColors[skin]?.get(key) ?: accentColors.getValue(CLASICO).getValue("amarillo")
    }
}
