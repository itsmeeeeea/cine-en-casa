package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.BuildConfig
import es.paco.cine.data.Movie
import es.paco.cine.data.NameParser
import es.paco.cine.data.Show
import es.paco.cine.data.Tmdb
import es.paco.cine.data.tmdbImage
import kotlinx.coroutines.launch

@Composable
fun TvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    onDone: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = {
            onDone()
            focusManager.moveFocus(FocusDirection.Down)
        }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedBorderColor = Color.White, unfocusedBorderColor = Color(0x66FFFFFF),
            focusedLabelColor = Color.White, unfocusedLabelColor = TextDim,
            cursorColor = Accent,
        ),
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                else -> false
            }
        },
    )
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    var query by remember { mutableStateOf("") }
    val fieldFocus = remember { FocusRequester() }
    val index: List<Pair<Any, String>> = remember(lib) {
        lib.movies.map { m -> m to NameParser.normalize((listOf(m.title, m.fileTitle, m.director.orEmpty()) + m.cast + m.genres).joinToString(" | ")) } +
            lib.shows.map { s -> s to NameParser.normalize((listOf(s.title) + s.cast + s.genres).joinToString(" | ")) }
    }
    val results: List<Any> = remember(query, index) {
        val q = NameParser.normalize(query)
        if (q.isBlank()) emptyList() else index.filter { it.second.contains(q) }.map { it.first }.take(120)
    }
    Column(Modifier.fillMaxSize().background(Color.Black).padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text("Buscar", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        TvTextField("Título, actor, director o género", query, { query = it }, Modifier.width(600.dp).focusRequester(fieldFocus))
        Gap(16.dp)
        if (query.isNotBlank() && results.isEmpty()) Text("Sin resultados", color = TextDim)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(130.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(results, key = { if (it is Movie) "m:" + it.path else "s:" + (it as Show).key }) { item ->
                when (item) {
                    is Movie -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.MovieDetail(item.path)) }, {},
                        progress = prog[item.path]?.takeIf { it.inProgress }?.fraction, watched = prog[item.path]?.watched == true)
                    is Show -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.navigate(Screen.ShowDetail(item.key)) }, {})
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
}

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val cfg by vm.config.collectAsState()
    val lib by vm.library.collectAsState()
    var host by remember { mutableStateOf(cfg.host) }
    var user by remember { mutableStateOf(cfg.user) }
    var pass by remember { mutableStateOf(cfg.password) }
    var key by remember { mutableStateOf(cfg.tmdbKey) }
    var city by remember { mutableStateOf(cfg.city) }
    var ical by remember { mutableStateOf(cfg.icalUrl) }
    var camUser by remember { mutableStateOf(cfg.camUser) }
    var camPass by remember { mutableStateOf(cfg.camPass) }
    var cams by remember { mutableStateOf(cfg.cameras.joinToString(", ")) }
    val first = remember { FocusRequester() }
    val phoneUrl = remember { vm.phoneServer.address() }
    DisposableEffect(Unit) {
        vm.phoneServer.start()
        onDispose { vm.phoneServer.stop() }
    }
    // Si se guarda desde el móvil, refrescar los campos.
    LaunchedEffect(cfg) {
        city = cfg.city; ical = cfg.icalUrl; camUser = cfg.camUser; camPass = cfg.camPass
        cams = cfg.cameras.joinToString(", "); user = cfg.user; pass = cfg.password; key = cfg.tmdbKey
    }

    LazyColumn(
        Modifier.fillMaxSize().background(Color.Black),
        contentPadding = PaddingValues(start = 48.dp, top = 32.dp, end = 48.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Ajustes", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
        item {
            Column(Modifier.clip(RoundedCornerShape(10.dp)).background(Surface1).padding(14.dp)) {
                Text("Configurar desde el móvil", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (phoneUrl != null) "Con el móvil en la misma wifi, abre en el navegador:  $phoneUrl  (mientras esta pantalla esté abierta)"
                    else "Conecta el Fire Stick a la wifi para poder configurarlo desde el móvil.",
                    color = TextDim, fontSize = 14.sp,
                )
            }
        }
        item {
            Text(
                "Disco: " + if (cfg.host.isBlank()) "no encontrado" else "smb://${cfg.host}  ·  carpetas: ${cfg.shares.joinToString(", ").ifBlank { "ninguna" }}",
                color = TextDim, fontSize = 15.sp,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("Buscar el disco automáticamente", { vm.saveSettings(cfg.copy(host = "", shares = emptyList(), user = user, password = pass), true) }, Modifier.focusRequester(first), primary = true)
                TvButton("Actualizar biblioteca", { vm.rescan() })
            }
        }
        if (cfg.availableShares.isNotEmpty()) {
            item { Text("Carpetas del disco que lee la app (pulsa para activar o quitar):", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp)) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    cfg.availableShares.forEach { sh ->
                        TvButton((if (sh in cfg.shares) "✓ " else "") + sh, { vm.toggleShare(sh) }, primary = sh in cfg.shares)
                    }
                }
            }
        }
        item { Text("Solo si la búsqueda automática falla:", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp)) }
        item { TvTextField("Dirección del router (ej. 192.168.1.1)", host, { host = it }, Modifier.width(520.dp)) }
        item { TvTextField("Usuario del disco (vacío = invitado)", user, { user = it }, Modifier.width(520.dp)) }
        item { TvTextField("Contraseña del disco", pass, { pass = it }, Modifier.width(520.dp), password = true) }
        item {
            TvTextField(
                "Clave de TMDB" + if (BuildConfig.TMDB_KEY.isNotBlank()) " (ya incluida, opcional)" else "",
                key, { key = it.trim() }, Modifier.width(520.dp),
            )
        }
        item { Text("Ubicación, calendario y cámaras:", color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp)) }
        item { TvTextField("Ciudad (vacío = automática)", city, { city = it }, Modifier.width(520.dp)) }
        item { TvTextField("Enlace privado del calendario (iCal)", ical, { ical = it.trim() }, Modifier.width(520.dp)) }
        item { TvTextField("Cámaras Tapo: usuario (Cuenta de la cámara)", camUser, { camUser = it }, Modifier.width(520.dp)) }
        item { TvTextField("Cámaras Tapo: contraseña", camPass, { camPass = it }, Modifier.width(520.dp), password = true) }
        item { TvTextField("IP de las cámaras, separadas por comas", cams, { cams = it }, Modifier.width(520.dp)) }
        item {
            TvButton("Guardar y actualizar", {
                val c0 = vm.config.value
                vm.saveConfig(c0.copy(
                    icalUrl = ical, camUser = camUser.trim(), camPass = camPass,
                    cameras = cams.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                ))
                if (city.trim() != c0.city) vm.setCity(city.trim()) else vm.refreshExtras()
                vm.saveSettings(vm.config.value.copy(host = host.trim(), shares = if (host.trim() == cfg.host) cfg.shares else emptyList(), user = user.trim(), password = pass, tmdbKey = key), true)
                vm.back()
            })
        }
        item {
            Text(
                "Versión ${BuildConfig.VERSION_NAME}  ·  ${lib.movies.size} películas, ${lib.shows.size} series  ·  Datos de películas: TMDB",
                color = Color(0xFF777780), fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
fun FixMatchScreen(vm: AppViewModel, isShow: Boolean, id: String, initialQuery: String) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<Tmdb.SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    fun search() {
        searching = true
        scope.launch {
            results = vm.searchTmdb(query, isShow)
            searching = false
        }
    }
    LaunchedEffect(Unit) {
        search()
        runCatching { fieldFocus.requestFocus() }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text(if (isShow) "Corregir serie" else "Corregir película", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvTextField("Título a buscar", query, { query = it }, Modifier.width(520.dp).focusRequester(fieldFocus), onDone = { search() })
            Gap(12.dp)
            TvButton("Buscar", { search() }, primary = true)
        }
        Gap(12.dp)
        if (searching) Text("Buscando…", color = TextDim)
        else if (results.isEmpty()) Text("Sin resultados. Prueba con otro título.", color = TextDim)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            items(results, key = { it.id }) { r ->
                FocusBox(onClick = { vm.rematch(isShow, id, r.id) }, focusedScale = 1.02f, modifier = Modifier.fillMaxWidth(0.8f)) { f ->
                    Row(Modifier.fillMaxWidth().background(if (f) Color(0x55FFFFFF) else Color(0x22FFFFFF)).padding(8.dp)) {
                        Box(Modifier.width(60.dp).height(90.dp).background(Surface1, RoundedCornerShape(4.dp))) {
                            if (r.poster != null) AsyncImage(tmdbImage(r.poster, "w185"), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Gap(12.dp)
                        Column {
                            Text(r.title + (r.year?.let { " ($it)" } ?: ""), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(r.overview, color = TextDim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
