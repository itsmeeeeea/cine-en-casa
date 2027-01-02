package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first

/*
 * Piezas de la pantalla de Ajustes: apartados a la izquierda, filas «nombre · valor» a la
 * derecha y, al pulsar una fila, sus opciones en un panel lateral.
 * No usa nada de Android, para poder sacar capturas con Compose Desktop.
 */

/** Una de las opciones de un ajuste. [color] solo se usa en la cuadrícula de colores. */
class Opcion(
    val label: String, val selected: Boolean, val color: Color? = null, val muestra: (@Composable () -> Unit)? = null,
    val detail: String = "",
    /** Al elegirla el panel sigue abierto (cambia lo que enseña). */
    val sigue: Boolean = false,
    val onPick: () -> Unit,
)

/** Una fila. Con [options] abre el panel, con [onClick] hace algo y sin ninguna de las dos solo informa. */
class Ajuste(
    val title: String,
    val value: String = "",
    val detail: String = "",
    val muestra: (@Composable () -> Unit)? = null,
    val options: List<Opcion> = emptyList(),
    /** Se pueden marcar varias: el panel sigue abierto. */
    val multi: Boolean = false,
    /** Lo que la distingue, si puede haber dos con el mismo nombre. */
    val key: String = title,
    /** Raya de progreso debajo, de 0 a 1. */
    val progreso: Float? = null,
    /** El detalle cuenta un problema. */
    val alerta: Boolean = false,
    /** Título del panel; sin él, el de la fila. */
    val panel: (() -> String)? = null,
    /** En vez de [options], cuando hay muchas filas: se preparan solo al abrir esta. */
    val alAbrir: (() -> List<Opcion>)? = null,
    val onClick: (() -> Unit)? = null,
) {
    val activo: Boolean get() = onClick != null || alAbrir != null || options.isNotEmpty()
    fun opciones() = alAbrir?.invoke() ?: options
}

class Apartado(
    val key: String,
    val title: String,
    val rows: List<Ajuste>,
    /** Fijo encima de las filas. */
    val top: (@Composable () -> Unit)? = null,
    /** Después de la última fila. */
    val bottom: (@Composable () -> Unit)? = null,
)

/** Fila con una sola opción elegida; el valor es el nombre de la elegida. */
fun elegir(title: String, options: List<Opcion>, detail: String = ""): Ajuste {
    val on = options.firstOrNull { it.selected }
    return Ajuste(title, on?.label.orEmpty(), detail, on?.muestra, options)
}

/** Dónde está el mando. Lo guarda el ViewModel para volver al mismo sitio desde otra pantalla. */
class EstadoAjustes {
    /** El mando está en el panel, no en las pestañas de encima. */
    var foco by mutableStateOf(false)
    enum class Zona { Menu, Filas, Opciones }
    var zona by mutableStateOf(Zona.Menu)
    var apartado by mutableStateOf("")
    var fila by mutableStateOf("")
    var opcion by mutableIntStateOf(0)

    /** Atrás: cierra el panel, vuelve al menú o, si ya está en él, devuelve false para salir. */
    fun atras(): Boolean = when (zona) {
        Zona.Opciones -> { zona = Zona.Filas; true }
        Zona.Filas -> { zona = Zona.Menu; true }
        Zona.Menu -> { apartado = ""; false }
    }
}

private val Tenue = Color(0xFFB4B4BC)
private val Resalte = Color(0x24FFFFFF)
private const val COLS = 6

@Composable
fun AjustesPanel(
    estado: EstadoAjustes, apartados: List<Apartado>, acento: Color, pie: String,
    /** Vacío cuando va dentro de otra pantalla, con las pestañas encima. */
    titulo: String = "Ajustes",
    /** Con pestañas encima: ▲ desde la primera fila sale a ellas. */
    salida: Boolean = false,
    ancho: Int = 536,
) {
    val root = remember { FocusRequester() }
    val fuera = LocalFocusManager.current
    var pressed by remember { mutableStateOf(false) }
    val sec = apartados.firstOrNull { it.key == estado.apartado } ?: apartados.first()
    val filas = sec.rows.filter { it.activo }
    val exacta = filas.firstOrNull { it.key == estado.fila }
    // Si la elegida desaparece (acaba una descarga), sigue la que ocupa su sitio, no la primera.
    val sitioDe = remember(sec.key) { intArrayOf(0) }
    if (exacta != null) sitioDe[0] = filas.indexOf(exacta)
    val fila = exacta ?: if (estado.fila.isEmpty()) filas.firstOrNull() else filas.getOrNull(sitioDe[0].coerceIn(0, maxOf(0, filas.lastIndex)))
    val abierta = estado.zona == EstadoAjustes.Zona.Opciones && exacta != null
    val opciones = if (abierta) exacta!!.opciones() else emptyList()
    // La fila puede quedarse sin opciones, o el apartado sin filas, mientras se mira.
    val zona = when {
        fila == null -> EstadoAjustes.Zona.Menu
        // Si la fila abierta desaparece, el panel se cierra: no debe pasar a otra.
        estado.zona == EstadoAjustes.Zona.Opciones && opciones.isEmpty() -> EstadoAjustes.Zona.Filas
        else -> estado.zona
    }
    LaunchedEffect(zona) { if (estado.zona != zona) estado.zona = zona }
    val opcion = estado.opcion.coerceIn(0, maxOf(0, opciones.size - 1))
    val rejilla = opciones.firstOrNull()?.color != null

    fun mover(dx: Int, dy: Int) {
        when (zona) {
            EstadoAjustes.Zona.Menu -> {
                if (dy != 0) {
                    val i = (apartados.indexOf(sec) + dy).coerceIn(apartados.indices)
                    estado.apartado = apartados[i].key
                    estado.fila = ""
                } else if (dx > 0 && fila != null) { estado.fila = fila.key; estado.zona = EstadoAjustes.Zona.Filas }
            }
            EstadoAjustes.Zona.Filas -> {
                if (dy != 0) estado.fila = filas[(filas.indexOf(fila) + dy).coerceIn(filas.indices)].key
                else if (dx < 0) estado.zona = EstadoAjustes.Zona.Menu
            }
            EstadoAjustes.Zona.Opciones -> {
                val n = opciones.size
                if (rejilla) {
                    val x = opcion % COLS + dx
                    val to = opcion + dx + dy * COLS
                    if (x < 0) estado.zona = EstadoAjustes.Zona.Filas
                    else if (x < COLS && to in 0 until n) estado.opcion = to
                } else if (dy != 0) estado.opcion = (opcion + dy).coerceIn(0, n - 1)
                else if (dx < 0) estado.zona = EstadoAjustes.Zona.Filas
            }
        }
    }
    fun pulsar() {
        when (zona) {
            EstadoAjustes.Zona.Menu -> mover(1, 0)
            EstadoAjustes.Zona.Filas -> {
                estado.fila = fila!!.key
                val suyas = fila.opciones()
                if (suyas.isEmpty()) fila.onClick?.invoke()
                else {
                    estado.opcion = maxOf(0, suyas.indexOfFirst { it.selected })
                    estado.zona = EstadoAjustes.Zona.Opciones
                }
            }
            EstadoAjustes.Zona.Opciones -> {
                val o = opciones[opcion]
                o.onPick()
                if (!fila!!.multi && !o.sigue) estado.zona = EstadoAjustes.Zona.Filas
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(if (titulo.isBlank()) Color.Transparent else Color(0x80000000)).focusRequester(root)
            .onFocusChanged { estado.foco = it.isFocused }
            .onKeyEvent { e ->
                val down = e.type == KeyEventType.KeyDown
                when (e.key) {
                    Key.DirectionUp -> {
                        val sale = salida && (zona == EstadoAjustes.Zona.Menu && sec === apartados.first() || zona == EstadoAjustes.Zona.Filas && fila === filas.first())
                        if (down) { if (sale) fuera.moveFocus(FocusDirection.Up) else mover(0, -1) }
                        true
                    }
                    Key.DirectionDown -> { if (down) mover(0, 1); true }
                    Key.DirectionLeft -> { if (down) mover(-1, 0); true }
                    Key.DirectionRight -> { if (down) mover(1, 0); true }
                    // Al soltar, y solo si se pulsó aquí: el mismo OK no debe valer para la pantalla siguiente.
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (down) pressed = true else if (pressed) { pressed = false; pulsar() }
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        Row(Modifier.fillMaxSize().padding(top = if (titulo.isBlank()) 22.dp else 40.dp)) {
            Column(Modifier.width(290.dp).fillMaxHeight().padding(start = 48.dp, bottom = 28.dp)) {
                if (titulo.isNotBlank()) Text(titulo, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, bottom = 20.dp))
                apartados.forEach { a ->
                    val on = a === sec
                    Row(
                        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (on && estado.foco && zona == EstadoAjustes.Zona.Menu) Resalte else Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(20.dp).background(if (on) acento else Color.Transparent))
                        Text(a.title, color = if (on) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, modifier = Modifier.padding(start = 13.dp))
                    }
                }
                Box(Modifier.weight(1f))
                Text(pie, color = Color(0xFF8A8A92), fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp))
            }
            Column(Modifier.padding(start = 56.dp).width(ancho.dp).fillMaxHeight()) {
                Text(sec.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 5.dp, bottom = 20.dp))
                if (sec.top != null) Box(Modifier.padding(start = 16.dp, bottom = 14.dp)) { sec.top.invoke() }
                androidx.compose.runtime.key(sec.key) {
                    val sitio = if (zona == EstadoAjustes.Zona.Menu || fila == null || fila === filas.first()) 0 else sec.rows.indexOf(fila)
                    val marcada = if (estado.foco && zona != EstadoAjustes.Zona.Menu) fila else null
                    Lista(sitio, alFinal = sitio > 0 && fila === filas.last(), total = sec.rows.size, modifier = Modifier.weight(1f)) {
                        items(sec.rows.size) { i ->
                            val r = sec.rows[i]
                            Fila(r.title, r.value, r.detail, r.alerta, r.progreso, r.muestra, r.activo, r === marcada, acento)
                        }
                        item {
                            if (sec.bottom != null) Box(Modifier.padding(start = 16.dp, top = 18.dp)) { sec.bottom.invoke() }
                            Box(Modifier.height(28.dp))
                        }
                    }
                }
            }
        }
        if (zona == EstadoAjustes.Zona.Opciones) {
            Column(
                Modifier.align(Alignment.CenterEnd).width(390.dp).fillMaxHeight().background(Color(0xFF141418)).padding(start = 28.dp, end = 28.dp, top = 44.dp),
            ) {
                Text(fila!!.panel?.invoke() ?: fila.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, bottom = 18.dp))
                if (rejilla) Colores(opciones, opcion)
                else Lista(opcion, alFinal = opcion > 0 && opcion == opciones.lastIndex, total = opciones.size, modifier = Modifier.weight(1f)) {
                    items(opciones.size) { i ->
                        val o = opciones[i]
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (i == opcion) Resalte else Color.Transparent).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            o.muestra?.invoke()
                            Column(Modifier.weight(1f).padding(vertical = if (o.detail.isBlank()) 0.dp else 6.dp)) {
                                Text(o.label, color = if (i == opcion || o.selected) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (o.detail.isNotBlank()) Text(o.detail, color = Tenue, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (o.selected) Text("✓", color = acento, fontSize = 18.sp)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { root.requestFocus() } }
}

@Composable
private fun Fila(
    // Datos sueltos y no el Ajuste, que se crea de nuevo cada vez: así solo se redibuja la fila que cambia.
    title: String, value: String, detail: String, alerta: Boolean, progreso: Float?, muestra: (@Composable () -> Unit)?, activo: Boolean,
    foco: Boolean, acento: Color,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(8.dp)).background(if (foco) Resalte else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (activo) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, color = if (alerta) Color(0xFFFF8A80) else Tenue, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (progreso != null) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(progreso.coerceIn(0f, 1f)).fillMaxHeight().background(acento))
            }
        }
        if (muestra != null || value.isNotBlank()) Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            muestra?.invoke()
            Text(value, color = if (foco) acento else Tenue, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (activo) Text("›", color = if (foco) Color.White else Color(0x66FFFFFF), fontSize = 20.sp)
    }
}

@Composable
private fun Colores(options: List<Opcion>, at: Int) {
    Column(Modifier.padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.chunked(COLS).forEachIndexed { y, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEachIndexed { x, o ->
                    Box(
                        Modifier.size(50.dp).border(2.dp, if (y * COLS + x == at) Color.White else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(o.color ?: Color.Transparent), contentAlignment = Alignment.Center) {
                            if (o.selected) Text("✓", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Text(options[at].label, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp, top = 12.dp))
    }
}

/**
 * Lista que se mueve lo justo para que se vea la fila [ver]. El foco no está en las filas porque en una
 * tele Compose lleva lo enfocado al 30 % de la pantalla aunque ya se vea entero. Solo crea las filas que
 * se ven: con cientos, hacerlas todas dejaba el mando sin respuesta en el Fire Stick.
 */
@Composable
private fun Lista(ver: Int, alFinal: Boolean, total: Int, modifier: Modifier, filas: LazyListScope.() -> Unit) {
    val lista = rememberLazyListState((ver - 3).coerceAtLeast(0))
    LaunchedEffect(ver, alFinal, total) {
        snapshotFlow { lista.layoutInfo.viewportSize.height }.first { it > 0 }
        fun sitio() = lista.layoutInfo.visibleItemsInfo.firstOrNull { it.index == ver }
        if (ver == 0) { lista.animateScrollToItem(0); return@LaunchedEffect }
        if (sitio() == null) lista.scrollToItem((ver - 3).coerceAtLeast(0))
        val fila = sitio() ?: return@LaunchedEffect
        val alto = lista.layoutInfo.viewportSize.height
        // Deja ver también un trozo de la fila siguiente.
        val margen = fila.size * 0.8f
        val sobra = fila.offset + fila.size + margen - alto
        when {
            alFinal -> lista.animateScrollBy(alto.toFloat())
            sobra > 0 -> lista.animateScrollBy(sobra)
            fila.offset - margen < 0 -> lista.animateScrollBy(fila.offset - margen)
        }
    }
    LazyColumn(modifier.fillMaxWidth(), lista, userScrollEnabled = false, content = filas)
}
