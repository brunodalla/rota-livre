package io.github.brunodalla.rotalivre

import android.app.Application
import android.location.Location
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.RouteState
import io.github.brunodalla.rotalivre.data.Settings
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.data.StopStatus
import io.github.brunodalla.rotalivre.data.Storage
import io.github.brunodalla.rotalivre.geo.Geocoder
import io.github.brunodalla.rotalivre.geo.LatLon
import io.github.brunodalla.rotalivre.geo.NavRoute
import io.github.brunodalla.rotalivre.geo.Optimizer
import io.github.brunodalla.rotalivre.geo.Valhalla
import io.github.brunodalla.rotalivre.nav.Gps
import io.github.brunodalla.rotalivre.nav.NavEngine
import io.github.brunodalla.rotalivre.nav.NavUpdate
import io.github.brunodalla.rotalivre.nav.Voice
import io.github.brunodalla.rotalivre.ocr.Importer
import io.github.brunodalla.rotalivre.ocr.ListParser
import io.github.brunodalla.rotalivre.ocr.ParsedPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class Screen { LIST, MAP, NAV, SETTINGS, PICK_LOCATION }

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val storage = Storage(app)
    private val importer = Importer(app)
    private val gps = Gps(app)
    private val voice = Voice(app)

    var route by mutableStateOf(storage.loadRoute()); private set
    var settings by mutableStateOf(storage.loadSettings()); private set
    var screen by mutableStateOf(if (route.stops.isEmpty()) Screen.LIST else Screen.LIST)
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var location by mutableStateOf<Location?>(null); private set

    // Navegação
    var navStopId by mutableStateOf<String?>(null); private set
    var navRoute by mutableStateOf<NavRoute?>(null); private set
    var navUpdate by mutableStateOf<NavUpdate?>(null); private set
    var navError by mutableStateOf<String?>(null); private set
    private var engine: NavEngine? = null
    private var routeJob: Job? = null
    private var lastReroute = 0L

    // Edição
    var editingStopId by mutableStateOf<String?>(null)
    var pickingStopId by mutableStateOf<String?>(null); private set

    // Atualizações
    private val updater = Updater(app)
    val appVersion: String get() = updater.currentVersion
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
    private var downloadedApk: java.io.File? = null

    init {
        voice.enabled = settings.voice
        if (settings.autoUpdate) checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean) {
        viewModelScope.launch {
            if (manual) busy = "Procurando versão nova…"
            val info = try {
                updater.check()
            } catch (e: Exception) {
                if (manual) message = "Não consegui verificar agora (${e.message?.take(60)})."
                null
            }
            busy = null
            if (info != null) updateInfo = info
            else if (manual && message == null) message = "Você já está na versão mais nova ($appVersion)."
        }
    }

    fun startUpdate() {
        val info = updateInfo ?: return
        if (!updater.canInstall()) {
            message = "Permita \"Instalar apps desconhecidos\" para o Rota Livre, volte e toque em Atualizar de novo."
            updater.openInstallPermissionSettings()
            return
        }
        viewModelScope.launch {
            try {
                val file = downloadedApk?.takeIf { it.exists() && it.name.contains(info.version) }
                    ?: updater.download(info) { pct -> busy = "Baixando versão ${info.version}… $pct%" }
                downloadedApk = file
                busy = null
                updateInfo = null
                updater.install(file)
            } catch (e: Exception) {
                busy = null
                message = "Falha ao baixar a atualização (${e.message?.take(60)})."
            }
        }
    }

    val navStop: Stop? get() = route.stops.firstOrNull { it.id == navStopId }
    val pendingCount: Int get() = route.stops.count { it.status == StopStatus.PENDING }
    val deliveredCount: Int get() = route.stops.count { it.status == StopStatus.DELIVERED }

    fun startGps() = gps.start { onLocation(it) }

    private fun saveRoute(r: RouteState) {
        route = r
        storage.saveRoute(r)
    }

    private fun updateStop(stop: Stop) {
        saveRoute(route.copy(stops = route.stops.map { if (it.id == stop.id) stop else it }))
    }

    // ---------------- Importar prints ----------------

    fun importImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val before = route.stops.size
            val result = try {
                importer.readImages(uris) { i, n -> busy = "Lendo print $i de $n…" }
            } catch (e: Exception) {
                busy = null
                message = "Não consegui ler os prints: ${e.message}"
                return@launch
            }
            val packages: List<ParsedPackage> = result.packages
            // Só prints do mapa (rota já importada antes): corrige os pontos e reorganiza
            if (packages.isEmpty() && result.maps.isNotEmpty()) {
                busy = null
                message = applyMapPrints(result.maps)
                if (screen != Screen.NAV) optimizeNow() else reorderFromHere()
                busy = null
                return@launch
            }
            val merged = Importer.mergeIntoStops(packages, route.stops)
            saveRoute(RouteState(merged, optimized = false))
            busy = null
            val added = merged.size - before
            message = if (packages.isEmpty()) {
                "Não achei paradas nesses prints. Use prints da lista de paradas do Envios Extra."
            } else {
                "$added paradas novas (${merged.size} no total). Confira se não faltou nenhuma."
            }
            geocodeMissingNow(autoOptimize = true, maps = result.maps)
        }
    }

    /**
     * Prints do mapa do app de entregas: encaixa cada print no mapa real usando as paradas que já
     * têm local e passa todas as bolinhas para o ponto exato. Devolve a mensagem para mostrar.
     */
    private fun applyMapPrints(maps: List<List<io.github.brunodalla.rotalivre.ocr.MapPin>>): String {
        var fixed = 0
        var failed = 0
        for (pins in maps) {
            val byLabel = route.stops.associateBy { it.mainLabel }
            val pairs = pins.mapNotNull { pin ->
                val s = byLabel[pin.label] ?: return@mapNotNull null
                if (!s.hasLocation || s.precision == GeoPrecision.NONE) return@mapNotNull null
                (pin.x to pin.y) to LatLon(s.lat!!, s.lon!!)
            }
            val g = io.github.brunodalla.rotalivre.geo.Georef.fit(pairs)
            if (g == null) { failed++; continue }
            for (pin in pins) {
                val s = route.stops.firstOrNull { it.mainLabel == pin.label } ?: continue
                if (s.precision == GeoPrecision.MANUAL && s.source == "você") continue // o que você marcou vale mais
                val p = g.toLatLon(pin.x, pin.y)
                val updated = s.copy(lat = p.lat, lon = p.lon, precision = GeoPrecision.MANUAL, source = "mapa do app de entregas")
                updateStop(updated)
                storage.learn(updated, p.lat, p.lon)
                fixed++
            }
        }
        return when {
            fixed > 0 && failed == 0 -> "$fixed paradas colocadas no ponto exato pelo print do mapa."
            fixed > 0 -> "$fixed paradas corrigidas pelo mapa. $failed print(s) do mapa não encaixaram: use um print com mais paradas visíveis."
            else -> "Não consegui encaixar o print do mapa. Tire o print com pelo menos 4 ou 5 paradas aparecendo, sem zoom muito perto."
        }
    }

    fun addManual(label: String, street: String, number: String, complement: String, cep: String) {
        val p = ParsedPackage(label.ifBlank { "-" }, street.trim(), number.trim(), complement.trim(), cep.filter(Char::isDigit), 1)
        val merged = Importer.mergeIntoStops(listOf(p), route.stops)
        val byId = merged.associateBy { it.id }
        val keptOrder = route.stops.map { byId[it.id] ?: it }
        val newOnes = merged.filter { m -> route.stops.none { it.id == m.id } }
        saveRoute(route.copy(stops = if (route.optimized) keptOrder + newOnes else merged))
        geocodeMissing()
    }

    /** Acha a coordenada das paradas que ainda não têm. */
    fun geocodeMissing(force: Boolean = false, autoOptimize: Boolean = false) {
        viewModelScope.launch { geocodeMissingNow(force, autoOptimize) }
    }

    private suspend fun geocodeMissingNow(
        force: Boolean = false,
        autoOptimize: Boolean = false,
        maps: List<List<io.github.brunodalla.rotalivre.ocr.MapPin>> = emptyList(),
    ) {
        run {
            val geocoder = Geocoder(settings.mapboxToken, settings.defaultCity, settings.defaultUf)
            val todo = route.stops.filter {
                it.precision != GeoPrecision.MANUAL && (force || !it.hasLocation)
            }
            var near: LatLon? = location?.let { LatLon(it.latitude, it.longitude) }
            todo.forEachIndexed { i, s ->
                busy = "Localizando endereços ${i + 1} de ${todo.size}…"
                val current = route.stops.firstOrNull { it.id == s.id } ?: return@forEachIndexed
                storage.learnedLocation(current)?.let { (lat, lon) ->
                    updateStop(current.copy(lat = lat, lon = lon, precision = GeoPrecision.EXACT, source = "memória do app (entrega anterior)"))
                    near = LatLon(lat, lon)
                    return@forEachIndexed
                }
                val g = withContext(Dispatchers.IO) { runCatching { geocoder.geocode(current, near) }.getOrNull() }
                if (g != null) {
                    updateStop(g)
                    if (g.lat != null && g.lon != null) near = LatLon(g.lat, g.lon)
                }
            }
            discardFarApprox()
            busy = null
            val fromMap = if (maps.isNotEmpty()) applyMapPrints(maps) else null
            if (autoOptimize && screen != Screen.NAV &&
                route.stops.count { it.status == StopStatus.PENDING && it.hasLocation } >= 2
            ) {
                optimizeNow()
                busy = null
            }
            geocoder.mapboxError?.let {
                message = "O Mapbox recusou a consulta: $it. Confira a chave em Configurações."
                return
            }
            if (fromMap != null) { message = fromMap; return }
            val missing = route.stops.count { !it.hasLocation }
            val approx = route.stops.count { it.precision == GeoPrecision.APPROX }
            if (todo.isNotEmpty()) {
                message = when {
                    missing > 0 -> "$missing endereços não foram encontrados. Toque neles para marcar no mapa."
                    approx > 0 -> "Pronto. $approx endereços estão aproximados (ícone amarelo); confira no mapa."
                    else -> "Todos os endereços localizados."
                }
            }
        }
    }

    /**
     * Um ponto "aproximado" a vários km das outras paradas quase sempre é a rua errada
     * (outra cidade, outro bairro). Melhor deixar sem local e pedir para marcar no mapa.
     */
    private fun discardFarApprox() {
        val located = route.stops.filter { it.hasLocation }
        if (located.size < 4) return
        val medLat = located.map { it.lat!! }.sorted()[located.size / 2]
        val medLon = located.map { it.lon!! }.sorted()[located.size / 2]
        val center = LatLon(medLat, medLon)
        val far = route.stops.filter {
            it.precision == GeoPrecision.APPROX && it.hasLocation &&
                io.github.brunodalla.rotalivre.geo.GeoMath.distance(center, LatLon(it.lat!!, it.lon!!)) > 6000
        }
        far.forEach { updateStop(it.copy(lat = null, lon = null, precision = GeoPrecision.NONE, source = "")) }
    }

    // ---------------- Otimizar ----------------

    fun optimize() {
        viewModelScope.launch { optimizeNow() }
    }

    private var roadMatrix: Pair<Map<String, Int>, Array<DoubleArray>>? = null

    private fun matrixCache(): Pair<Map<String, Int>, Array<DoubleArray>>? {
        roadMatrix?.let { return it }
        val loaded = storage.loadMatrix() ?: return null
        val idx = loaded.first.withIndex().associate { it.value to it.index }
        return (idx to loaded.second).also { roadMatrix = it }
    }

    /** Tempo de carro entre duas paradas: pelas ruas se já calculado, senão estimativa em linha reta. */
    private fun timeBetween(a: Stop, b: Stop): Double {
        matrixCache()?.let { (idx, m) ->
            val i = idx[a.id]; val j = idx[b.id]
            if (i != null && j != null && i < m.size && j < m[i].size) return m[i][j]
        }
        return Optimizer.straightLineTime(LatLon(a.lat!!, a.lon!!), LatLon(b.lat!!, b.lon!!))
    }

    /**
     * Reorganiza as paradas que faltam a partir de onde você está agora.
     * Roda no celular, sem internet, em milissegundos. Assim, se você passou direto por uma parada
     * ou entregou fora de ordem, a próxima é sempre a melhor a partir daqui.
     */
    private suspend fun reorderFromHere() {
        val done = route.stops.filter { it.status != StopStatus.PENDING }
        val pending = route.stops.filter { it.status == StopStatus.PENDING }
        val withLoc = pending.filter { it.hasLocation }
        val noLoc = pending.filter { !it.hasLocation }
        if (withLoc.size < 2) return
        val loc = location ?: return
        val here = LatLon(loc.latitude, loc.longitude)
        val n = withLoc.size + 1
        val m = withContext(Dispatchers.Default) {
            Array(n) { i ->
                DoubleArray(n) { j ->
                    when {
                        i == j -> 0.0
                        i == 0 -> Optimizer.straightLineTime(here, LatLon(withLoc[j - 1].lat!!, withLoc[j - 1].lon!!))
                        j == 0 -> 0.0
                        else -> timeBetween(withLoc[i - 1], withLoc[j - 1])
                    }
                }
            }
        }
        val order = withContext(Dispatchers.Default) { Optimizer.solve(m) }
        saveRoute(RouteState(done + order.map { withLoc[it - 1] } + noLoc, optimized = true))
    }

    private suspend fun optimizeNow(): Boolean {
        run {
            val done = route.stops.filter { it.status != StopStatus.PENDING }
            val pending = route.stops.filter { it.status == StopStatus.PENDING }
            val withLoc = pending.filter { it.hasLocation }
            val noLoc = pending.filter { !it.hasLocation }
            if (withLoc.size < 2) {
                message = "Preciso de pelo menos 2 paradas localizadas para otimizar."
                return false
            }
            val start = location?.let { LatLon(it.latitude, it.longitude) }
                ?: LatLon(withLoc.first().lat!!, withLoc.first().lon!!)
            val points = listOf(start) + withLoc.map { LatLon(it.lat!!, it.lon!!) }

            busy = "Calculando tempos entre as paradas…"
            val matrix = try {
                val (mtx, failed) = withContext(Dispatchers.IO) {
                    Valhalla(settings.valhallaUrl).timeMatrix(points) { i, n ->
                        busy = "Calculando tempos pelas ruas ($i de $n)…"
                    }
                }
                if (failed > 0) message = "Parte dos tempos veio por estimativa ($failed blocos sem resposta do servidor)."
                mtx
            } catch (e: Exception) {
                message = "Servidor de rotas indisponível (${e.message?.take(80)}); usei distância em linha reta."
                Optimizer.straightLineMatrix(points)
            }
            busy = "Montando a melhor ordem…"
            // Guarda os tempos entre as paradas para reotimizar durante a rota sem internet
            val sub = Array(withLoc.size) { i -> DoubleArray(withLoc.size) { j -> matrix[i + 1][j + 1] } }
            storage.saveMatrix(withLoc.map { it.id }, sub)
            roadMatrix = null
            val order = withContext(Dispatchers.Default) { Optimizer.solve(matrix) }
            val ordered = order.map { withLoc[it - 1] }
            saveRoute(RouteState(done + ordered + noLoc, optimized = true))
            busy = null
            val minutes = (Optimizer.cost(listOf(0) + order, matrix) / 60).toInt()
            if (message == null) message = "Rota otimizada: cerca de $minutes min dirigindo (sem contar as paradas)."
        }
        return true
    }

    fun moveStop(id: String, delta: Int) {
        val list = route.stops.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val s = list.removeAt(i)
        list.add(j, s)
        saveRoute(route.copy(stops = list))
    }

    // ---------------- Navegar ----------------

    fun startNavigation(stopId: String? = null) {
        viewModelScope.launch {
            if (stopId == null && !route.optimized && route.stops.count { it.status == StopStatus.PENDING && it.hasLocation } >= 2) {
                optimizeNow()
            } else if (stopId == null) {
                reorderFromHere()
            }
            val target = stopId?.let { id -> route.stops.firstOrNull { it.id == id } }
                ?: route.stops.firstOrNull { it.status == StopStatus.PENDING && it.hasLocation }
            if (target == null) {
                message = if (pendingCount == 0) "Todas as entregas feitas!" else "Nenhuma parada pendente com local no mapa."
                return@launch
            }
            if (stopId != null) moveToFrontOfPending(target.id)
            quickStopId = null
            screen = Screen.NAV
            navigateTo(target)
        }
    }

    /** "Ir agora" para uma parada: ela passa a ser a próxima da lista. */
    private fun moveToFrontOfPending(id: String) {
        val list = route.stops.toMutableList()
        val s = list.firstOrNull { it.id == id } ?: return
        list.remove(s)
        val firstPending = list.indexOfFirst { it.status == StopStatus.PENDING }.let { if (it < 0) list.size else it }
        list.add(firstPending, s)
        saveRoute(route.copy(stops = list))
    }

    private fun navigateTo(stop: Stop) {
        arrivedStopId = null
        navStopId = stop.id
        navRoute = null
        navUpdate = null
        navError = null
        engine = null
        requestRoute(stop, heading = null)
    }

    private fun requestRoute(stop: Stop, heading: Double?) {
        val dest = LatLon(stop.lat ?: return, stop.lon ?: return)
        val loc = location
        if (loc == null) {
            navError = "Esperando o GPS…"
            return
        }
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    Valhalla(settings.valhallaUrl).route(LatLon(loc.latitude, loc.longitude), dest, heading)
                }
                if (navStopId != stop.id) return@launch
                navRoute = r
                navError = null
                engine = NavEngine(r, dest)
                onLocation(location ?: loc)
            } catch (e: Exception) {
                navError = "Sem rota agora (${e.message?.take(60)}). Tentando de novo…"
                kotlinx.coroutines.delay(5000)
                if (navStopId == stop.id && screen == Screen.NAV) requestRoute(stop, heading)
            }
        }
    }

    private fun onLocation(loc: Location) {
        location = loc
        if (screen != Screen.NAV) return
        val stop = navStop ?: return
        val eng = engine
        if (eng == null) {
            if (navRoute == null && navError == "Esperando o GPS…") requestRoute(stop, null)
            return
        }
        val here = LatLon(loc.latitude, loc.longitude)
        val u = eng.update(here, loc.accuracy, loc.speed)
        val distToStop = if (stop.hasLocation)
            io.github.brunodalla.rotalivre.geo.GeoMath.distance(here, LatLon(stop.lat!!, stop.lon!!)) else Double.MAX_VALUE

        // Chegou (ou parou o carro perto e desceu a pé): fica esperando você tocar em "Entregue".
        // Não recalcula nem fala enquanto você anda entregando por ali.
        // "Parou perto": parado/a pé a menos de 120 m da parada por mais de 40 s (não confunde com sinal fechado curto)
        if (loc.speed < 1.5f) { if (slowSince == 0L) slowSince = System.currentTimeMillis() } else slowSince = 0L
        val parkedNear = distToStop < 120 && slowSince != 0L && System.currentTimeMillis() - slowSince > 40_000
        if ((u.arrived || parkedNear) && arrivedStopId != stop.id) {
            arrivedStopId = stop.id
            voice.say("Você chegou. Pacote ${stop.labels.joinToString(" e ")}.")
        }
        if (arrivedStopId == stop.id) {
            navUpdate = u.copy(arrived = true, speak = null, offRoute = false)
            return
        }

        navUpdate = u
        u.speak?.let { voice.say(it) }
        // Devagar perto da parada (procurando o número, a pé): não recalcula.
        val slowNearStop = loc.speed < 3f && distToStop < 300
        if (u.offRoute && !slowNearStop && System.currentTimeMillis() - lastReroute > 8000) {
            lastReroute = System.currentTimeMillis()
            voice.say("Recalculando.")
            requestRoute(stop, heading = if (loc.hasBearing() && loc.speed > 3) loc.bearing.toDouble() else null)
        }
    }
    private var arrivedStopId: String? = null
    private var slowSince = 0L

    fun markDelivered(alsoDelivered: Set<String> = emptySet()) = finishCurrent(StopStatus.DELIVERED, alsoDelivered)
    fun skipCurrent() = finishCurrent(StopStatus.SKIPPED)

    /** Paradas pendentes a poucos metros de uma parada (ex.: do outro lado da rua). */
    fun nearbyPending(stop: Stop, meters: Double = 60.0): List<Stop> {
        if (!stop.hasLocation) return emptyList()
        val p = LatLon(stop.lat!!, stop.lon!!)
        return route.stops.filter {
            it.id != stop.id && it.status == StopStatus.PENDING && it.hasLocation &&
                io.github.brunodalla.rotalivre.geo.GeoMath.distance(p, LatLon(it.lat!!, it.lon!!)) <= meters
        }
    }

    // ---------------- Ponto exato vindo de outro app ----------------

    /** Ponto recebido de um link de mapa, esperando você dizer de qual parada é. */
    var receivedPoint by mutableStateOf<LatLon?>(null)

    fun receiveLocationText(text: String) {
        val direct = io.github.brunodalla.rotalivre.geo.LocationLink.parse(text)
        if (direct != null) { receivedPoint = direct; return }
        val url = io.github.brunodalla.rotalivre.geo.LocationLink.firstUrl(text)
        if (url != null && io.github.brunodalla.rotalivre.geo.LocationLink.isShortLink(url)) {
            viewModelScope.launch {
                busy = "Abrindo o link do mapa…"
                val finalUrl = withContext(Dispatchers.IO) {
                    runCatching {
                        val req = okhttp3.Request.Builder().url(url).header("User-Agent", io.github.brunodalla.rotalivre.geo.Http.USER_AGENT).build()
                        io.github.brunodalla.rotalivre.geo.Http.client.newCall(req).execute().use { it.request.url.toString() + " " + (it.body?.string()?.take(4000) ?: "") }
                    }.getOrNull()
                }
                busy = null
                val p = finalUrl?.let { io.github.brunodalla.rotalivre.geo.LocationLink.parse(it) }
                if (p != null) receivedPoint = p
                else message = "Não achei uma coordenada nesse link."
            }
            return
        }
        message = "Não achei uma coordenada nesse link."
    }

    /** Paradas sugeridas para o ponto recebido: a que você está indo primeiro, depois as mais perto. */
    fun candidatesFor(p: LatLon): List<Stop> {
        val pending = route.stops.filter { it.status == StopStatus.PENDING }
        val current = pending.firstOrNull { it.id == navStopId }
        val rest = pending.filter { it.id != navStopId }.sortedBy {
            if (it.hasLocation) io.github.brunodalla.rotalivre.geo.GeoMath.distance(p, LatLon(it.lat!!, it.lon!!)) else Double.MAX_VALUE
        }
        return listOfNotNull(current) + rest.take(6)
    }

    fun assignReceivedPoint(stopId: String) {
        val p = receivedPoint ?: return
        receivedPoint = null
        val s = route.stops.firstOrNull { it.id == stopId } ?: return
        val updated = s.copy(lat = p.lat, lon = p.lon, precision = GeoPrecision.MANUAL, source = "ponto do app de entregas")
        updateStop(updated)
        storage.learn(updated, p.lat, p.lon)
        message = "Parada ${s.labelsText} agora está no ponto exato."
        if (screen == Screen.NAV && navStopId == stopId) {
            arrivedStopId = null
            requestRoute(updated, heading = null)
        }
    }

    // Cartão rápido ao tocar numa parada do mapa
    var quickStopId by mutableStateOf<String?>(null)

    fun quickDeliver(ids: Collection<String>) {
        val current = navStopId
        val others = ids.filter { it != current }.toSet()
        others.forEach { id -> route.stops.firstOrNull { it.id == id }?.let { updateStop(it.copy(status = StopStatus.DELIVERED)) } }
        quickStopId = null
        if (current != null && current in ids) {
            markDelivered()
        } else if (others.isNotEmpty()) {
            message = "${others.size} marcada(s) como entregue."
            if (screen == Screen.NAV) viewModelScope.launch {
                reorderFromHere()
                route.stops.firstOrNull { it.status == StopStatus.PENDING && it.hasLocation }
                    ?.let { if (it.id != navStopId) navigateTo(it) }
            } else viewModelScope.launch { reorderFromHere() }
        }
    }

    private fun finishCurrent(status: StopStatus, alsoDelivered: Set<String> = emptySet()) {
        val stop = navStop ?: return
        if (status == StopStatus.DELIVERED) learnFromGps(stop)
        updateStop(stop.copy(status = status))
        alsoDelivered.forEach { id -> route.stops.firstOrNull { it.id == id && it.status == StopStatus.PENDING }?.let { updateStop(it.copy(status = StopStatus.DELIVERED)) } }
        viewModelScope.launch {
            reorderFromHere()
            val next = route.stops.firstOrNull { it.status == StopStatus.PENDING && it.hasLocation }
            if (next == null) {
                stopNavigation()
                message = "Fim da rota! ${deliveredCount} entregas feitas."
                voice.say("Fim da rota.")
            } else {
                navigateTo(next)
            }
        }
    }

    /** Você tocou em "Entregue" parado na porta: guarda essa posição para a próxima vez. */
    private fun learnFromGps(stop: Stop) {
        val loc = location ?: return
        if (System.currentTimeMillis() - loc.time > 30_000) return
        if (loc.accuracy > 35f || loc.speed > 3f) return
        if (stop.hasLocation) {
            val d = io.github.brunodalla.rotalivre.geo.GeoMath.distance(LatLon(stop.lat!!, stop.lon!!), LatLon(loc.latitude, loc.longitude))
            val maxDist = if (stop.precision == GeoPrecision.APPROX || stop.precision == GeoPrecision.NONE) 600.0 else 150.0
            if (d > maxDist) return
        }
        storage.learn(stop, loc.latitude, loc.longitude)
    }

    fun stopNavigation() {
        routeJob?.cancel()
        navStopId = null
        navRoute = null
        navUpdate = null
        engine = null
        screen = Screen.LIST
    }

    fun setStatus(stopId: String, status: StopStatus) {
        route.stops.firstOrNull { it.id == stopId }?.let { updateStop(it.copy(status = status)) }
        viewModelScope.launch { reorderFromHere() }
    }

    // ---------------- Editar ----------------

    fun saveEdit(stop: Stop, regeocode: Boolean) {
        val s = if (regeocode) stop.copy(lat = null, lon = null, precision = GeoPrecision.NONE) else stop
        updateStop(s)
        editingStopId = null
        if (regeocode) geocodeMissing()
    }

    fun deleteStop(stopId: String) {
        saveRoute(route.copy(stops = route.stops.filter { it.id != stopId }))
        editingStopId = null
    }

    fun beginPickLocation(stopId: String) {
        editingStopId = null
        pickingStopId = stopId
        screen = Screen.PICK_LOCATION
    }

    fun confirmPickedLocation(p: LatLon) {
        val id = pickingStopId ?: return
        route.stops.firstOrNull { it.id == id }?.let {
            updateStop(it.copy(lat = p.lat, lon = p.lon, precision = GeoPrecision.MANUAL, source = "você"))
            storage.learn(it, p.lat, p.lon)
        }
        pickingStopId = null
        screen = Screen.LIST
    }

    fun cancelPick() {
        pickingStopId = null
        screen = Screen.LIST
    }

    fun clearRoute() {
        stopNavigation()
        saveRoute(RouteState())
    }

    fun resetStatuses() {
        saveRoute(route.copy(stops = route.stops.map { it.copy(status = StopStatus.PENDING) }))
    }

    fun saveSettings(s: Settings) {
        val old = settings
        storage.saveSettings(s)
        settings = storage.loadSettings()
        voice.enabled = settings.voice
        screen = Screen.LIST
        // Chave nova ou cidade nova: localiza tudo de novo (menos o que você marcou à mão)
        val changed = old.mapboxToken != settings.mapboxToken ||
            old.defaultCity != settings.defaultCity || old.defaultUf != settings.defaultUf
        if (changed && route.stops.isNotEmpty()) geocodeMissing(force = true)
        else message = "Configurações salvas."
    }

    fun newManualStopId(): String = UUID.randomUUID().toString()

    override fun onCleared() {
        gps.stop()
        voice.shutdown()
    }

    companion object {
        fun normalize(s: String) = ListParser.normalize(s)
    }
}
