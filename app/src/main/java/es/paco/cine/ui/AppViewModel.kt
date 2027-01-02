package es.paco.cine.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.paco.cine.data.Episode
import es.paco.cine.data.Movie
import es.paco.cine.data.Progress
import es.paco.cine.data.Repository
import es.paco.cine.data.ServerConfig
import es.paco.cine.data.Show
import es.paco.cine.data.Tmdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class PhotoView(val index: Int) : Screen
    data class MovieDetail(val path: String) : Screen
    data class ShowDetail(val key: String) : Screen
    data object Search : Screen
    data object Settings : Screen
    data object TorrentSearch : Screen
    data object TorrentSources : Screen
    data object Catalog : Screen
    data class CatalogDetail(val item: es.paco.cine.data.FoundTorrent) : Screen
    /** Elegir la carpeta del disco de una sección: "movies", "series" o "album". */
    data class FolderPick(val role: String) : Screen
    data class FixMatch(val isShow: Boolean, val id: String, val query: String) : Screen
}

/** Búsqueda de torrents en marcha: resultados según llegan de cada fuente. */
data class TorrentSearchState(
    val query: String = "",
    val pending: List<String> = emptyList(),
    val results: List<es.paco.cine.data.FoundTorrent> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
    /** Resultado (enlace) → "Añadiendo…", "Añadido…" o el fallo. */
    val added: Map<String, String> = emptyMap(),
)

/** Catálogo de dominio público: lo cargado de un género. */
data class CatalogState(
    val genre: String = "todo",
    val items: List<es.paco.cine.data.FoundTorrent> = emptyList(),
    /** Última página cargada. */
    val page: Int = 0,
    val loading: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
    /** Película → qué está pasando con ella ("Añadiendo…"). */
    val added: Map<String, String> = emptyMap(),
)

data class Extras(
    val place: String = "",
    val weather: es.paco.cine.data.Weather? = null,
    val warnings: List<es.paco.cine.data.Warning> = emptyList(),
    val events: List<es.paco.cine.data.CalEvent> = emptyList(),
    /** Los próximos dos meses, para el panel del salvapantallas. */
    val agenda: List<es.paco.cine.data.CalEvent> = emptyList(),
)

/** An entry in "Seguir viendo". */
data class ContinueItem(val movie: Movie?, val show: Show?, val episode: Episode?, val progress: Progress?)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repository.get(app)
    val library = repo.library
    val progress = repo.progress
    val config = repo.config

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))
    val stack = _stack.asStateFlow()

    enum class Tab { MiTv, Directo, Radio, Camaras }
    enum class SubTab { Inicio, Series, Peliculas, Album, Torrents }
    val tab = MutableStateFlow(Tab.MiTv)
    val subTab = MutableStateFlow(SubTab.Inicio)

    /** Pedir el salvapantallas sin esperar. */
    val saverNow = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Sube al pedir que la portada vuelva a poner el foco. */
    val homeFocusAgain = MutableStateFlow(0)

    /** Key of the last focused card on the home screen, to put the focus back when returning. */
    var lastHomeFocus: String? = null
    /** Carátula o foto que se ha abierto desde una cuadrícula, para volver a ella. */
    var volverA: String? = null

    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _extras = MutableStateFlow(Extras())
    val extras = _extras.asStateFlow()

    private val _channels = MutableStateFlow<List<es.paco.cine.data.Channel>>(emptyList())
    val channels = _channels.asStateFlow()
    private val _radios = MutableStateFlow<List<es.paco.cine.data.Channel>>(emptyList())
    val radios = _radios.asStateFlow()
    private val _channelsLoading = MutableStateFlow(false)
    val channelsLoading = _channelsLoading.asStateFlow()

    private val _foundCameras = MutableStateFlow<List<String>>(emptyList())
    val foundCameras = _foundCameras.asStateFlow()

    init {
        // Seguir con las descargas que quedaron a medias y meter en la biblioteca lo que se vaya guardando.
        viewModelScope.launch(Dispatchers.IO) {
            repo.torrents
            repo.torrentSaved.collect {
                while (_busy.value) kotlinx.coroutines.delay(1000)
                withContext(Dispatchers.Main) { rescan() }
                kotlinx.coroutines.delay(2000)
            }
        }
        viewModelScope.launch {
            while (true) {
                refreshExtras()
                kotlinx.coroutines.delay(15 * 60_000L)
            }
        }
        val c = config.value
        if (c.availableShares.isEmpty() && c.shares.isNotEmpty()) {
            val only = es.paco.cine.data.defaultShares(c.shares)
            repo.saveConfig(c.copy(availableShares = c.shares, shares = only))
            if (only != c.shares) rescan()
        }
        if (config.value.host.isBlank() || config.value.shares.isEmpty()) {
            autoSetup()
        }
    }

    fun navigate(s: Screen) { _stack.value = _stack.value + s }
    /** Sitio del mando en Ajustes, para volver a él desde las pantallas que abre. */
    val ajustes = EstadoAjustes()
    /** Sitio del mando en Torrents. */
    val torrentsSitio = EstadoTorrents()
    /** Lo que la pantalla hace con Atrás antes de cerrarse; true si ya lo ha gastado. */
    var onBack: (() -> Boolean)? = null

    fun back(): Boolean {
        if (onBack?.invoke() == true) return true
        if (_stack.value.size <= 1) return false
        _stack.value = _stack.value.dropLast(1)
        return true
    }

    fun clearStatus() { _status.value = null }
    fun showStatus(msg: String) { _status.value = msg }

    /** Finds the router's disk on its own and scans it. */
    private var discovering = false

    fun autoSetup(user: String = config.value.user, password: String = config.value.password) {
        if (discovering) return
        discovering = true
        viewModelScope.launch {
            // Si hay otra tarea en marcha (escaneo, etc.), esperar a que acabe en vez de no hacer nada.
            while (_busy.value) kotlinx.coroutines.delay(500)
            _busy.value = true
            _status.value = "Buscando el disco del router…"
            var r = repo.discover(user, password)
            // Si con usuario falla, probar como invitado (la carpeta Family no pide contraseña).
            if (r.isFailure && user.isNotBlank()) r = repo.discover("", "")
            discovering = false
            r.onSuccess { d ->
                // Conservar las carpetas que Paco ya había marcado (si siguen existiendo).
                val keep = config.value.shares.filter { it in d.shares }
                repo.saveConfig(config.value.copy(host = d.host, shares = keep.ifEmpty { es.paco.cine.data.defaultShares(d.shares) }, availableShares = d.shares, user = user, password = password))
                _busy.value = false
                rescan()
            }.onFailure { e ->
                _busy.value = false
                _status.value = "No encuentro el disco del router (${e.message ?: e.javaClass.simpleName}). Revisa Ajustes."
            }
        }
    }

    fun rescan() {
        if (_busy.value) return
        if (config.value.host.isBlank() && !es.paco.cine.data.Drive.enabled(config.value)) { autoSetup(); return }
        viewModelScope.launch {
            _busy.value = true
            val r = repo.scan { msg -> _status.value = msg }
            _status.value = r.fold(
                { lib ->
                    val noKey = repo.tmdbKey.isBlank()
                    "Biblioteca actualizada: ${lib.movies.size} películas y ${lib.shows.size} series." +
                        if (noKey) " Falta la clave de TMDB para las carátulas." else ""
                },
                { e -> "Error al leer el disco: ${e.message ?: e.javaClass.simpleName}" },
            )
            _busy.value = false
        }
    }

    fun saveSettings(c: ServerConfig, rescanAfter: Boolean) {
        repo.saveConfig(c)
        if (rescanAfter) {
            if (c.host.isBlank()) autoSetup(c.user, c.password) else rediscoverShares(c)
        }
    }

    private fun rediscoverShares(c: ServerConfig) {
        viewModelScope.launch {
            _busy.value = true
            _status.value = "Conectando con ${c.host}…"
            val shares = withContext(Dispatchers.IO) {
                runCatching { es.paco.cine.data.SmbSource.listShares(c.host, c.user, c.password) }
            }
            _busy.value = false
            shares.onSuccess {
                repo.saveConfig(c.copy(shares = c.shares.ifEmpty { es.paco.cine.data.defaultShares(it) }, availableShares = it))
                rescan()
            }.onFailure { e -> _status.value = "No puedo entrar en ${c.host}: ${e.message}" }
        }
    }

    /** Hora, tiempo, avisos y calendario de la esquina de la pantalla principal. */
    fun refreshExtras() {
        viewModelScope.launch(Dispatchers.IO) {
            var c = config.value
            // Sin ciudad escrita a mano: Manzanares (también sustituye la que se sacaba antes por internet).
            val d = es.paco.cine.data.LocationService.DEFAULT
            if (!c.cityManual && (c.lat != d.lat || c.lon != d.lon)) {
                c = config.value.copy(city = d.city, lat = d.lat, lon = d.lon, regionCode = d.regionCode)
                repo.saveConfig(c)
            }
            val weather = if (c.lat != null && c.lon != null) runCatching { es.paco.cine.data.WeatherService.get(c.lat!!, c.lon!!) }.getOrNull() else null
            val warnings = runCatching { es.paco.cine.data.WarningService.get(c.regionCode) }.getOrDefault(emptyList())
            _extras.update { it.copy(place = c.city, weather = weather, warnings = warnings) }
            refreshCalendar()
        }
    }

    /** null = sin enlace o sin comprobar; si no, si se ha podido leer el calendario y qué decir. */
    private val _calendarState = MutableStateFlow<Pair<Boolean, String>?>(null)
    val calendarState = _calendarState.asStateFlow()

    /** Lee el calendario. Si falla por un corte, deja en pantalla los eventos que ya había. */
    @Synchronized
    fun refreshCalendar(): Pair<Boolean, String>? {
        val url = config.value.icalUrl
        if (url != calendarUrl) { calendarUrl = url; setEvents(emptyList()); _extras.update { it.copy(agenda = emptyList()) }; _calendarState.value = null }
        if (url.isBlank()) return null
        val r = runCatching { es.paco.cine.data.CalendarService.upcoming(url, days = 60, max = 400) }.map { all ->
            _extras.update { it.copy(agenda = all) }
            val until = java.time.LocalDate.now().plusDays(4).atStartOfDay()
            all.filter { it.start.isBefore(until) }.take(50)
        }
        r.onSuccess { setEvents(it) }
        val state = r.fold(
            { true to "Calendario conectado: " + when (it.size) { 0 -> "sin eventos en los próximos 3 días"; 1 -> "1 evento próximo"; else -> "${it.size} eventos próximos" } },
            { false to "Calendario: " + ((it as? es.paco.cine.data.CalendarException)?.message ?: "no se ha podido leer") },
        )
        _calendarState.value = state
        return state
    }
    private var calendarUrl = ""

    private fun setEvents(list: List<es.paco.cine.data.CalEvent>) {
        _extras.update { it.copy(events = list) }
        es.paco.cine.data.CalendarAlerts.events.value = list
    }

    /** Cambia la ciudad a mano (Ajustes). */
    fun setCity(city: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (city.isBlank()) {
                val d = es.paco.cine.data.LocationService.DEFAULT
                repo.saveConfig(config.value.copy(city = d.city, lat = d.lat, lon = d.lon, regionCode = d.regionCode, cityManual = false))
            } else {
                val p = runCatching { es.paco.cine.data.LocationService.byName(city) }.getOrNull()
                if (p == null) { _status.value = "No encuentro la ciudad \"$city\""; return@launch }
                repo.saveConfig(config.value.copy(city = p.city, lat = p.lat, lon = p.lon, regionCode = p.regionCode, cityManual = true))
            }
            _channels.value = emptyList()
            refreshExtras()
        }
    }

    fun loadChannels() {
        if (_channels.value.isNotEmpty() || _channelsLoading.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _channelsLoading.value = true
            _channels.value = runCatching { es.paco.cine.data.ChannelService.tv(config.value.regionCode) }.getOrDefault(emptyList())
            _channelsLoading.value = false
        }
    }

    fun loadRadios() {
        if (_radios.value.isNotEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _radios.value = runCatching { es.paco.cine.data.ChannelService.radio() }.getOrDefault(emptyList())
        }
    }

    private val _searchingCameras = MutableStateFlow(false)
    val searchingCameras = _searchingCameras.asStateFlow()

    fun findCameras() {
        if (_searchingCameras.value) return
        viewModelScope.launch {
            _searchingCameras.value = true
            val found = es.paco.cine.data.CameraDiscovery.find(getApplication(), repo)
            _foundCameras.value = found
            if (found.isNotEmpty()) {
                // Leer la configuración al guardar (no al empezar): la búsqueda tarda y mientras
                // tanto pueden haberse guardado otras cosas, como el disco.
                val c = config.value
                repo.saveConfig(c.copy(cameras = (c.cameras + found).distinct()))
            }
            _searchingCameras.value = false
        }
    }

    fun toggleFavorite(name: String) {
        val c = config.value
        repo.saveConfig(c.copy(favChannels = if (name in c.favChannels) c.favChannels - name else c.favChannels + name))
    }

    fun removeCamera(ip: String) {
        val c = config.value
        repo.saveConfig(c.copy(cameras = c.cameras - ip))
    }

    fun saveConfig(c: es.paco.cine.data.ServerConfig) = repo.saveConfig(c)

    /** Cambia un ajuste de una pulsación. */
    fun update(f: (ServerConfig) -> ServerConfig) = repo.saveConfig(f(config.value))

    /** Gira un cuarto de vuelta una foto ("disco:ruta" o "drive:id") y lo recuerda. Los fondos no se giran. */
    fun turnPhoto(photo: String, by: Int = 90) {
        val key = es.paco.cine.data.Drive.photoKey(photo)
        if (!key.startsWith("disco:") && !key.startsWith("drive:")) return
        update { c ->
            val deg = ((c.photoTurn[key] ?: 0) + by + 360) % 360
            c.copy(photoTurn = if (deg == 0) c.photoTurn - key else c.photoTurn + (key to deg))
        }
        es.paco.cine.ui.skin.reloj.FotosPortada.turned(key)
    }
    /** ☰ con el salvapantallas puesto: girar la foto que se ve. */
    val saverTurn = kotlinx.coroutines.channels.Channel<Unit>(4)

    /** Título escrito desde el móvil en "Corregir" (título, año). */
    private val _phoneFix = MutableStateFlow<Pair<String, Int?>?>(null)
    val phoneFix = _phoneFix.asStateFlow()
    fun consumePhoneFix() { _phoneFix.value = null }

    /** null = sin comprobar, true/false = la clave de TMDB funciona o no. */
    private val _tmdbOk = MutableStateFlow<Boolean?>(null)
    val tmdbOk = _tmdbOk.asStateFlow()
    fun checkTmdb() {
        viewModelScope.launch(Dispatchers.IO) {
            val key = repo.tmdbKey
            _tmdbOk.value = if (key.isBlank()) false else runCatching { Tmdb(key).checkKey() }.getOrDefault(false)
        }
    }

    fun hideChannel(name: String) {
        val c = config.value
        repo.saveConfig(c.copy(hiddenChannels = (c.hiddenChannels + name).distinct(), favChannels = c.favChannels - name))
        _status.value = "\"$name\" oculto. Para recuperarlo: Ajustes → Canales ocultos."
    }

    fun unhideChannel(name: String) {
        val c = config.value
        repo.saveConfig(c.copy(hiddenChannels = c.hiddenChannels - name))
    }

    /** Guarda el nombre escrito a mano aunque no haya ficha en TMDB. */
    fun renameManually(isShow: Boolean, id: String, title: String, year: Int?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.renameManually(isShow, id, title, year) }
            _status.value = "Nombre guardado: $title"
            back()
        }
    }

    /** Página web para escribir los ajustes desde el móvil. */
    val phoneServer = es.paco.cine.data.PhoneConfigServer({ config.value }) { form ->
        val old = config.value
        val c = old.copy(
            icalUrl = form["ical"]?.trim() ?: old.icalUrl,
            camUser = form["camUser"]?.trim() ?: old.camUser,
            camPass = form["camPass"]?.takeIf { it.isNotEmpty() } ?: old.camPass,
            cameras = form["cameras"]?.split(',', ' ', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct() ?: old.cameras,
            user = form["user"]?.trim() ?: old.user,
            password = form["password"]?.takeIf { it.isNotEmpty() } ?: old.password,
            tmdbKey = form["tmdb"]?.trim() ?: old.tmdbKey,
            osUser = form["osUser"]?.trim() ?: old.osUser,
            osPass = form["osPass"]?.takeIf { it.isNotEmpty() } ?: old.osPass,
            driveSaJson = form["driveSa"]?.trim()?.takeIf { it.isNotEmpty() } ?: if (form["driveOff"] == "1") "" else old.driveSaJson,
            driveFolders = form["driveFolders"]?.split('\n', ',', ' ')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct() ?: old.driveFolders,
        )
        repo.saveConfig(c)
        form["fixTitle"]?.trim()?.takeIf { it.isNotEmpty() }?.let { t ->
            _phoneFix.value = t to form["fixYear"]?.trim()?.toIntOrNull()
        }
        // Clave de TMDB nueva: comprobarla y volver a buscar las carátulas.
        if (c.tmdbKey != old.tmdbKey) { checkTmdb(); rescan() }
        // Drive nuevo o carpetas distintas: volver a leer la biblioteca.
        else if (c.driveSaJson != old.driveSaJson || c.driveFolders != old.driveFolders) rescan()
        val city = form["city"]?.trim()
        if (city != null && city != old.city) setCity(city) else refreshExtras()
        _status.value = "Ajustes guardados desde el móvil"
    }

    // ---------- Torrents ----------

    val torrents get() = repo.torrents

    init {
        // Lo que se manda desde la página /torrent del móvil.
        phoneServer.onTorrent = { data, dest, down -> repo.torrents.receive(data, dest, down).text }
        phoneServer.onDrive = { link -> repo.setDriveBox(link).also { _status.value = it; if (link != "quitar") viewModelScope.launch(Dispatchers.IO) { checkDriveBox() } } }
        phoneServer.onPhotos = { link -> setClockDrive(link).also { _status.value = it } }
        phoneServer.onPanel = ::receivePanel
        phoneServer.extensionCode = { phoneServer.address()?.let { it.removePrefix("http://").substringBefore(':') + "/" + config.value.inboxCode } }
        phoneServer.onCalendar = { refreshCalendar() ?: (false to "Calendario: falta el enlace") }
        phoneServer.onSearch = { q ->
            viewModelScope.launch {
                if (_stack.value.last() != Screen.TorrentSearch) navigate(Screen.TorrentSearch)
                searchTorrents(q)
            }
            "Buscando «$q» en la tele"
        }
        phoneServer.onSource = { url ->
            val (ok, text) = kotlinx.coroutines.runBlocking { addTorrentSource(url) }
            require(ok) { text }
            text
        }
    }

    /** Compra, fechas y ejercicio para el panel del salvapantallas (página /panel o atajo del iPhone). */
    @Synchronized
    private fun receivePanel(body: String): String {
        val (c, text) = es.paco.cine.data.Panel.receive(config.value, body, java.time.LocalDate.now())
        repo.saveConfig(c)
        return text
    }

    /** Guarda la carpeta de Drive con las fotos de la portada si se puede leer. Devuelve el aviso. */
    private fun setClockDrive(link: String): String {
        if (link == "quitar") { update { it.copy(clockDrive = "", clockSource = "album") }; return "Carpeta de fotos quitada" }
        val id = es.paco.cine.data.Drive.folderId(link) ?: error("Eso no es el enlace de una carpeta de Drive")
        val (name, n) = try { es.paco.cine.ui.skin.reloj.FotosPortada.drive(id) } catch (e: java.io.IOException) { error("No se puede conectar con Google Drive") }
        require(n.isNotEmpty()) { "La carpeta «$name» no tiene fotos" }
        update { it.copy(clockDrive = link.trim(), clockSource = "drive") }
        return "Conectada la carpeta «$name» (" + (if (n.size == 1) "1 foto" else "${n.size} fotos") + ")"
    }

    private val _driveBox = MutableStateFlow("")
    /** Cómo va la carpeta de Google Drive de la que se recogen torrents. */
    val driveBoxState = _driveBox.asStateFlow()

    fun checkDriveBox() {
        _driveBox.value = "Comprobando…"
        viewModelScope.launch(Dispatchers.IO) {
            val inbox = repo.driveInbox
            val added = inbox.poll()
            _driveBox.value = when {
                !inbox.on -> "Sin conectar"
                inbox.error != null -> "Falla: ${inbox.error}"
                inbox.folders == 0 -> "No encuentro ninguna carpeta de torrents"
                added.isNotEmpty() -> "Conectada. Recogido: " + added.joinToString(" · ").take(160)
                else -> "Conectada. ${inbox.seen} " + (if (inbox.seen == 1) "archivo" else "archivos") + ", nada nuevo que recoger"
            }
        }
    }

    /** Lo que manda la extensión de Chrome, mientras KITTV esté abierto (en cualquier pantalla). */
    private val inbox = es.paco.cine.data.TorrentInbox({ config.value.inboxCode }, { data ->
        repo.torrents.receive(data, null, down = true).text.also { _status.value = it }
    }, ::receivePanel)

    init {
        if (config.value.inboxCode.isBlank()) repo.saveConfig(config.value.copy(inboxCode = "%08d".format(java.util.Locale.ROOT, java.security.SecureRandom().nextInt(100_000_000))))
        inbox.start()
        viewModelScope.launch(Dispatchers.IO) { repo.torrents.resumeAuto() }
        repo.driveInbox.start { _status.value = it }
        viewModelScope.launch { es.paco.cine.data.DriveTurn(app, repo) { _status.value = it }.run() }
        es.paco.cine.InboxJob.schedule(app)
    }

    private val _torrentSearch = MutableStateFlow(TorrentSearchState())
    val torrentSearch = _torrentSearch.asStateFlow()
    private var searchJob: kotlinx.coroutines.Job? = null

    /** Busca a la vez en todas las fuentes; cada una añade lo suyo cuando contesta. */
    fun searchTorrents(text: String) {
        val q = text.trim()
        if (q.isBlank()) return
        val from = es.paco.cine.data.TorrentSearch.sources(config.value)
        searchJob?.cancel()
        _torrentSearch.value = TorrentSearchState(
            q, from.map { it.name },
            errors = if (from.isEmpty()) mapOf("Fuentes" to "no hay ninguna activa") else emptyMap(),
        )
        searchJob = viewModelScope.launch {
            from.forEach { src ->
                launch {
                    val r = withContext(Dispatchers.IO) { runCatching { src.find(q) } }
                    // Si ya se ha pedido otra búsqueda, esta se ha cancelado y no llega aquí.
                    _torrentSearch.update { s ->
                        s.copy(
                            pending = s.pending - src.name,
                            results = (s.results + r.getOrDefault(emptyList())).distinctBy { it.source + "|" + it.link },
                            errors = r.exceptionOrNull()?.let { s.errors + (src.name to es.paco.cine.data.TorrentSearch.why(it)) } ?: s.errors,
                        )
                    }
                }
            }
        }
    }

    /** Añade un resultado a la lista de Torrents. */
    fun addFound(r: es.paco.cine.data.FoundTorrent) {
        fun mark(t: String) = _torrentSearch.update { it.copy(added = it.added + (r.link to t)) }
        if (_torrentSearch.value.added[r.link]?.startsWith("Añadi") == true) return
        mark("Añadiendo…")
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val (magnet, bytes) = es.paco.cine.data.TorrentSearch.open(r)
                    if (magnet != null) torrents.addMagnet(magnet) else torrents.addFile(bytes!!)
                }
            }
            mark(res.fold({ "Añadido. Está en KITTV → Torrents" }, { "No se ha podido añadir: " + es.paco.cine.data.TorrentSearch.why(it) }))
        }
    }

    // ---------- Catálogo ----------

    private val _catalog = MutableStateFlow(CatalogState())
    val catalog = _catalog.asStateFlow()
    /** Ficha de TMDB de cada película (null: no tiene o no es seguro que sea la misma). */
    private val _films = MutableStateFlow<Map<String, es.paco.cine.data.Tmdb.SearchResult?>>(emptyMap())
    val films = _films.asStateFlow()
    private val _filmTexts = MutableStateFlow<Map<String, String>>(emptyMap())
    val filmTexts = _filmTexts.asStateFlow()
    val catalogGrid = androidx.compose.foundation.lazy.grid.LazyGridState()
    var catalogFocus: String? = null
    private var catalogJob: kotlinx.coroutines.Job? = null
    private val filmsAsked = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val filmSlots = kotlinx.coroutines.sync.Semaphore(4)

    fun openGenre(key: String) {
        catalogJob?.cancel()
        catalogFocus = null
        _catalog.update { CatalogState(genre = key, added = it.added) }
        viewModelScope.launch { runCatching { catalogGrid.scrollToItem(0) } }
        moreCatalog()
    }

    /** Carga la página siguiente (o repite la que falló). */
    fun moreCatalog() {
        val s = _catalog.value
        if (s.loading || s.end) return
        val g = es.paco.cine.data.TorrentSearch.genres.firstOrNull { it.key == s.genre } ?: return
        _catalog.update { it.copy(loading = true, error = null) }
        catalogJob = viewModelScope.launch {
            var page = s.page
            var more = true
            val fresh = mutableListOf<es.paco.cine.data.FoundTorrent>()
            var fail: Throwable? = null
            // El filtro puede dejar una página casi vacía: seguir hasta tener algo que enseñar.
            while (more && fail == null && fresh.size < 24 && page < s.page + 4) {
                val r = withContext(Dispatchers.IO) { runCatching { es.paco.cine.data.TorrentSearch.browse(g, page + 1) } }
                r.onSuccess { (l, m) -> page++; more = m; fresh += l }.onFailure { fail = it }
            }
            _catalog.update { c ->
                val key = { f: es.paco.cine.data.FoundTorrent -> es.paco.cine.data.TorrentSearch.titleKey(f.title) + "|" + (f.year ?: "") }
                c.copy(
                    items = (c.items + fresh).distinctBy(key).distinctBy { it.id }, page = page, loading = false, end = !more,
                    error = fail?.let { es.paco.cine.data.TorrentSearch.why(it) },
                )
            }
        }
    }

    /** Busca la ficha en español de una película del catálogo (una vez). */
    fun loadFilm(f: es.paco.cine.data.FoundTorrent) {
        if (!filmsAsked.add(f.id)) return
        viewModelScope.launch(Dispatchers.IO) {
            filmSlots.acquire()
            var recent = false
            val r = try {
                runCatching {
                    if (repo.tmdbKey.isBlank()) return@runCatching null
                    val t = Tmdb(repo.tmdbKey)
                    // Sin año en Internet Archive: si solo existe una película moderna con ese título, no es de dominio público.
                    t.sameMovie(f.title, f.year) ?: null.also { recent = f.year == null && t.onlyRecent(f.title) }
                }.getOrNull()
            } finally { filmSlots.release() }
            if (recent) _catalog.update { c -> c.copy(items = c.items.filter { it.id != f.id }) }
            _films.update { it + (f.id to r) }
        }
    }

    fun loadArchiveText(f: es.paco.cine.data.FoundTorrent) {
        if (f.id in _filmTexts.value) return
        viewModelScope.launch(Dispatchers.IO) {
            val t = es.paco.cine.data.TorrentSearch.archiveText(f.id)
            _filmTexts.update { it + (f.id to t) }
        }
    }

    /** Añade una película del catálogo y la pone a descargar o a reproducirse. */
    fun openCatalogItem(ctx: android.content.Context, f: es.paco.cine.data.FoundTorrent, watch: Boolean) {
        fun mark(t: String) = _catalog.update { it.copy(added = it.added + (f.id to t)) }
        if (_catalog.value.added[f.id] == "Preparando…") return
        mark("Preparando…")
        val series = _catalog.value.genre == "series"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val (_, bytes) = es.paco.cine.data.TorrentSearch.open(f)
                    val t = torrents.addFile(bytes!!, if (series) "series" else "movies")
                    val film = _films.value[f.id]
                    val year = film?.year ?: f.year
                    if (!series) torrents.setSaveAs(t.id, (film?.title ?: es.paco.cine.data.TorrentSearch.cleanTitle(f.title)) + (year?.let { " ($it)" } ?: ""))
                    torrents.item(t.id) ?: t
                }
            }
            val t = r.getOrElse { mark("No se ha podido abrir: " + es.paco.cine.data.TorrentSearch.why(it)); return@launch }
            val v = es.paco.cine.data.TorrentSearch.best(t.videos)
            when {
                t.videos.isEmpty() -> mark("Este torrent no tiene vídeos.")
                v == null -> {
                    // Trae vídeos distintos (partes, capítulos): que los elija en la lista.
                    torrents.setSaveAs(t.id, "")
                    mark("Trae ${t.videos.size} vídeos distintos. Elígelos en KITTV → Torrents.")
                }
                watch -> { mark("Se está descargando mientras la ves. Está en KITTV → Torrents."); playTorrent(ctx, t, v) }
                config.value.torrentSave && config.value.host.isNotBlank() -> {
                    torrents.enqueue(es.paco.cine.data.TorrentManager.key(t.id, v.path))
                    mark("Descargando. Puedes seguirla en KITTV → Torrents.")
                }
                else -> mark("Añadida a KITTV → Torrents. No se guarda porque en Ajustes está puesto «No guardar» o falta el disco.")
            }
        }
    }

    /** Comprueba y guarda una fuente propia. Devuelve si se ha guardado y el texto para el usuario. */
    suspend fun addTorrentSource(url: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        runCatching {
            val (s, text) = es.paco.cine.data.TorrentSearch.discover(url)
            require(config.value.torrentSources.none { it.url == s.url }) { "Esa fuente ya está en la lista" }
            // Dos de la misma web: distinguirlas.
            val same = config.value.torrentSources.map { it.name }.toSet()
            val name = (listOf(s.name) + (2..99).map { "${s.name} ($it)" }).first { it !in same }
            repo.saveConfig(config.value.let { it.copy(torrentSources = it.torrentSources + s.copy(name = name)) })
            "Añadida. $text"
        }.fold({ true to it }, { false to es.paco.cine.data.TorrentSearch.why(it).replaceFirstChar { c -> c.uppercase() } })
    }

    /** Mira si hay .torrent nuevos en el disco (al entrar en Torrents). */
    fun refreshTorrents() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { repo.syncTorrents() } }
    }

    /** Reproduce un vídeo de un torrent: del disco si ya está guardado; si no, mientras se descarga. */
    fun playTorrent(ctx: android.content.Context, item: es.paco.cine.data.TorrentItem, video: es.paco.cine.data.TorrentVideo) {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                val key = es.paco.cine.data.TorrentManager.key(item.id, video.path)
                torrents.state.value.saved[key]?.let { path ->
                    // Si el disco no responde no se sabe: se intenta desde el disco igualmente.
                    if (runCatching { es.paco.cine.data.SmbSource(config.value).exists(path) }.getOrDefault(true).not()) torrents.forgetSaved(key)
                }
                if (key !in torrents.state.value.saved) {
                    torrents.prepare(key)?.let { why -> _status.value = why; return@withContext null }
                }
                // Los siguientes vídeos del torrent (capítulos) van detrás.
                val rest = item.videos.drop(item.videos.indexOf(video).coerceAtLeast(0))
                // En una película no: suele ser la misma en otro formato (Internet Archive da varios).
                (if (torrents.destOf(item) == "series") rest else rest.take(1)).map { v -> torrentPlayable(item, v) }
            } ?: return@launch
            val start = progress.value[list.first().path]?.takeIf { it.inProgress }?.positionMs ?: 0
            es.paco.cine.player.PlayerActivity.start(ctx, list, start)
        }
    }

    private fun torrentPlayable(item: es.paco.cine.data.TorrentItem, v: es.paco.cine.data.TorrentVideo): es.paco.cine.data.Playable {
        val key = es.paco.cine.data.TorrentManager.key(item.id, v.path)
        val path = torrents.state.value.saved[key] ?: key
        val segs = v.path.split('/')
        val ep = if (torrents.destOf(item) == "series") es.paco.cine.data.NameParser.parseEpisode(segs) else null
        val movie = es.paco.cine.data.NameParser.parseMovie(if (item.saveAs.isNotBlank()) listOf(item.saveAs + ".mkv") else segs)
        return es.paco.cine.data.Playable(
            path, ep?.show ?: movie.title.ifBlank { item.name },
            if (ep != null) "T${ep.season} · E${ep.episode}" else movie.year?.toString().orEmpty(),
            // Al copiarlo al disco los subtítulos van al lado y libVLC los encuentra por el nombre.
            if (path == key) v.subs.map { es.paco.cine.data.TorrentManager.key(item.id, it) } else emptyList(),
            season = ep?.season, episode = ep?.episode, year = movie.year,
        )
    }

    /** Borra del disco un vídeo guardado (ya confirmado). */
    fun deleteTorrentVideo(key: String) {
        val path = torrents.state.value.saved[key] ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _status.value = runCatching { repo.deleteFromDisk(listOf(path)); torrents.forgetSaved(key) }
                .fold({ "Borrado del disco" }, { "No se ha podido borrar: ${it.message}" })
        }
    }

    /** Borra del disco películas o capítulos (ya confirmado). */
    fun deleteFiles(paths: List<String>, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            var n = 0
            _status.value = runCatching {
                repo.deleteFromDisk(paths) { n = it; _status.value = "Borrando «$name»" + if (paths.size > 1) " ($it de ${paths.size})…" else "…" }
                // Lo que tenía el foco puede haber desaparecido de la portada.
                lastHomeFocus = null
            }.fold(
                { "Borrado del disco: $name" },
                { "No se ha podido borrar" + (if (paths.size > 1) " todo (${(n - 1).coerceAtLeast(0)} de ${paths.size} archivos borrados)" else "") + ": ${es.paco.cine.data.TorrentManager.reason(it)}" },
            )
        }
    }

    /** Quita de la lista los torrents ya descargados, sin borrar nada del disco. */
    fun clearFinishedTorrents() {
        viewModelScope.launch(Dispatchers.IO) {
            val n = torrents.clearFinished()
            _status.value = if (n == 1) "Quitado 1 torrent de la lista. Su vídeo sigue en el disco." else "Quitados $n torrents de la lista. Los vídeos siguen en el disco."
        }
    }

    /** Quita un torrent de la lista (ya confirmado); si era un archivo del disco, borra ese .torrent. */
    fun removeTorrent(item: es.paco.cine.data.TorrentItem) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { if (item.diskPath.isNotBlank()) es.paco.cine.data.SmbSource(config.value).delete(item.diskPath) }
                .onSuccess { torrents.remove(item.id) }
                .onFailure { _status.value = "No se ha podido borrar el .torrent del disco: ${it.message}" }
        }
    }

    override fun onCleared() {
        phoneServer.stop()
        inbox.stop()
        super.onCleared()
    }

    /** Subcarpetas de una carpeta del disco ("" = carpetas compartidas). */
    suspend fun listDirs(path: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { es.paco.cine.data.SmbSource(config.value).listDirs(path) }.getOrDefault(emptyList())
    }

    /** Carpetas que lee cada sección (las elegidas o las encontradas solas). */
    suspend fun sectionDirs(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        if (config.value.host.isBlank()) emptyMap()
        else runCatching { es.paco.cine.data.SmbSource(config.value).sectionDirs() }.getOrDefault(emptyMap())
    }

    /** Dónde se guardarán los vídeos de torrents, por tipo. Vacío si no se llega al disco. */
    suspend fun saveDirs(): Map<String, String> = withContext(Dispatchers.IO) {
        if (config.value.host.isBlank()) return@withContext emptyMap()
        val smb = es.paco.cine.data.SmbSource(config.value)
        runCatching {
            // Sin disco, las carpetas automáticas saldrían vacías y se diría un sitio que no es.
            config.value.shares.forEach { smb.listDirs(it) }
            listOf("movies", "series").associateWith { smb.saveDir(it) }
        }.getOrDefault(emptyMap())
    }

    /** Fija la carpeta de una sección (null = automática) y vuelve a leer la biblioteca. */
    fun setSectionDir(role: String, dir: String?) {
        val l = listOfNotNull(dir)
        update {
            when (role) {
                "movies" -> it.copy(movieDirs = l)
                "series" -> it.copy(seriesDirs = l)
                "torrents" -> it.copy(torrentDirs = l)
                else -> it.copy(albumDirs = l)
            }
        }
        rescan()
    }

    fun toggleShare(share: String) {
        val c = config.value
        val shares = if (share in c.shares) c.shares - share else c.shares + share
        repo.saveConfig(c.copy(shares = shares))
    }

    fun setWatched(paths: List<String>, watched: Boolean) = repo.setWatched(paths, watched)

    suspend fun searchTmdb(query: String, isShow: Boolean): List<Tmdb.SearchResult> =
        withContext(Dispatchers.IO) { runCatching { repo.searchTmdb(query, isShow) }.getOrDefault(emptyList()) }

    fun rematch(isShow: Boolean, id: String, tmdbId: Int) {
        viewModelScope.launch {
            _status.value = "Actualizando datos…"
            runCatching {
                if (isShow) library.value.shows.firstOrNull { it.key == id }?.let { repo.rematchShow(it, tmdbId) }
                else library.value.movies.firstOrNull { it.path == id }?.let { repo.rematchMovie(it, tmdbId) }
            }
            _status.value = null
            back()
        }
    }

    // ---------- Derived lists ----------

    /** Ya vista: la película entera, o todos los capítulos de la serie (con uno nuevo vuelve a estar por ver). */
    fun isDone(item: Any, prog: Map<String, Progress>): Boolean = when (item) {
        is Movie -> prog[item.path]?.done == true
        is Show -> item.episodes.isNotEmpty() && item.episodes.all { prog[it.path]?.done == true }
        else -> false
    }

    fun continueWatching(): List<ContinueItem> {
        val prog = progress.value
        val lib = library.value
        val items = mutableListOf<Pair<Long, ContinueItem>>()
        for (m in lib.movies) {
            val p = prog[m.path] ?: continue
            if (p.inProgress) items += p.updatedAt to ContinueItem(m, null, null, p)
        }
        for (s in lib.shows) {
            val withProg = s.episodes.mapNotNull { e -> prog[e.path]?.let { e to it } }
            val last = withProg.maxByOrNull { it.second.updatedAt } ?: continue
            val (ep, p) = last
            if (p.inProgress) {
                items += p.updatedAt to ContinueItem(null, s, ep, p)
            } else if (p.watched) {
                val idx = s.episodes.indexOfFirst { it.path == ep.path }
                val next = s.episodes.getOrNull(idx + 1)
                if (next != null && prog[next.path]?.watched != true) {
                    items += p.updatedAt to ContinueItem(null, s, next, prog[next.path])
                }
            }
        }
        return items.sortedByDescending { it.first }.map { it.second }
    }

    /** The episode to play when pressing "Reproducir" on a show. */
    fun nextEpisode(show: Show): Episode? {
        val prog = progress.value
        val lastTouched = show.episodes.mapNotNull { e -> prog[e.path]?.let { e to it } }.maxByOrNull { it.second.updatedAt }
        if (lastTouched != null) {
            if (lastTouched.second.inProgress) return lastTouched.first
            val idx = show.episodes.indexOf(lastTouched.first)
            show.episodes.drop(idx + 1).firstOrNull { prog[it.path]?.watched != true }?.let { return it }
        }
        return show.episodes.firstOrNull { prog[it.path]?.watched != true } ?: show.episodes.firstOrNull()
    }
}
