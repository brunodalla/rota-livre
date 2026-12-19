package io.github.brunodalla.rotalivre.geo

import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.Stop
import io.github.brunodalla.rotalivre.ocr.ListParser
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Transforma endereço em coordenada.
 *
 * Grátis, sem chave: ViaCEP (cidade e nome oficial da rua pelo CEP) + Nominatim (OpenStreetMap).
 * Opcional: com uma chave pública do Mapbox, usa o Mapbox, que conhece mais números de casa no Brasil.
 */
class Geocoder(
    private val mapboxToken: String,
    private val defaultCity: String,
    private val defaultUf: String,
) {
    data class CepInfo(val street: String, val district: String, val city: String, val uf: String)

    private val cepCache = mutableMapOf<String, CepInfo?>()
    private var lastNominatim = 0L

    /** Primeiro erro do Mapbox (ex.: chave recusada), para mostrar na tela. */
    var mapboxError: String? = null
        private set

    suspend fun geocode(stop: Stop, near: LatLon?): Stop {
        val byAddress = geocodeAddress(stop, near)
        val place = placeName(byAddress.complement, byAddress.street) ?: return byAddress
        // O condomínio só é usado se estiver pertinho do endereço achado pela rua e número.
        // Nunca procura perto da sua posição do GPS.
        if (byAddress.lat == null || byAddress.lon == null) return byAddress
        val anchor = LatLon(byAddress.lat, byAddress.lon)
        val found = runCatching { findPlace(place, byAddress, anchor) }.getOrNull() ?: return byAddress
        return byAddress.copy(lat = found.lat, lon = found.lon, precision = GeoPrecision.EXACT, source = "$place (mapa)")
    }

    // ---------- Condomínio / residencial / edifício pelo nome ----------

    private val placeRegex = Regex(
        """^(condom[ií]nio|residencial|edif[ií]cio|ed\.|hotel|pr[eé]dio|conjunto|village|vila|torre|bloco)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "Condomínio Residencial Soneto" → nome para procurar no mapa. Nomes genéricos ("Condomínio Rua X") são ignorados. */
    fun placeName(complement: String, street: String): String? {
        val c = complement.trim()
        if (!placeRegex.containsMatchIn(c)) return null
        val n = ListParser.normalize(c)
        val streetCore = ListParser.normalize(street).removePrefix("rua ").removePrefix("avenida ").trim()
        if (streetCore.length > 3 && n.contains(streetCore)) return null
        if (n.split(" ").size < 2) return null
        return c
    }

    private fun placeVariants(name: String): List<String> {
        val stripped = name.replace(Regex("""^condom[ií]nio\s+""", RegexOption.IGNORE_CASE), "")
        return listOf(name, stripped).distinct().filter { ListParser.normalize(it).split(" ").size >= 2 }
    }

    /** Procura o condomínio perto do endereço (até 1 km). Primeiro OpenStreetMap, depois Mapbox (se tiver chave). */
    private suspend fun findPlace(name: String, stop: Stop, anchor: LatLon?): LatLon? {
        val maxDist = 400.0
        fun near(p: LatLon) = anchor == null || GeoMath.distance(anchor, p) <= maxDist

        for (v in placeVariants(name)) {
            val q = listOf(v, stop.city, stop.uf).filter { it.isNotBlank() }.joinToString(", ")
            var params = "q=" + enc(q)
            if (anchor != null) {
                val d = 0.015
                params += "&viewbox=${anchor.lon - d},${anchor.lat + d},${anchor.lon + d},${anchor.lat - d}&bounded=1"
            }
            val r = runCatching { nominatimQuery(params) }.getOrNull() ?: continue
            val p = LatLon(r.getString("lat").toDouble(), r.getString("lon").toDouble())
            if (near(p) && ListParser.similarity(r.optString("name"), v) >= 0.6) return p
        }

        if (mapboxToken.isNotBlank() && anchor != null) {
            for (v in placeVariants(name)) {
                val url = "https://api.mapbox.com/search/searchbox/v1/forward?q=" + enc("$v, ${stop.city}") +
                    "&country=BR&language=pt&limit=1&types=poi,address" +
                    "&proximity=${anchor.lon},${anchor.lat}&access_token=" + enc(mapboxToken)
                val json = runCatching { Http.get(url) }.getOrNull() ?: continue
                val features = JSONObject(json).optJSONArray("features") ?: continue
                if (features.length() == 0) continue
                val f = features.getJSONObject(0)
                val props = f.optJSONObject("properties") ?: JSONObject()
                val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                val p = LatLon(c.getDouble(1), c.getDouble(0))
                if (near(p) && ListParser.similarity(props.optString("name"), v) >= 0.6) return p
            }
        }
        return null
    }

    private suspend fun geocodeAddress(stop: Stop, near: LatLon?): Stop {
        val cepInfo = lookupCep(stop.cep)
        val city = cepInfo?.city?.ifBlank { null } ?: stop.city.ifBlank { defaultCity }
        val uf = cepInfo?.uf?.ifBlank { null } ?: stop.uf.ifBlank { defaultUf }
        // A leitura do print às vezes erra acentos ("Izêẽo" no lugar de "Izêo").
        // Se o CEP tem o nome oficial da rua e ele é parecido, usa o oficial.
        val officialStreet = cepInfo?.street?.takeIf {
            it.isNotBlank() && it != stop.street && ListParser.similarity(it, stop.street) >= 0.75
        }
        val base = stop.copy(city = city, uf = uf, street = officialStreet ?: stop.street)

        var mapboxApprox: Pair<LatLon, GeoPrecision>? = null
        if (mapboxToken.isNotBlank()) {
            val r = try {
                mapbox(base, cepInfo, near)
            } catch (e: Exception) {
                if (mapboxError == null) mapboxError = e.message?.take(120)
                null
            }
            if (r != null && r.second == GeoPrecision.EXACT) {
                return base.copy(lat = r.first.lat, lon = r.first.lon, precision = r.second, source = "Mapbox")
            }
            mapboxApprox = r
        }
        val osm = runCatching { nominatim(base, cepInfo) }.getOrNull()
        if (osm != null && osm.second == GeoPrecision.EXACT) {
            return base.copy(lat = osm.first.lat, lon = osm.first.lon, precision = osm.second, source = "OpenStreetMap")
        }
        mapboxApprox?.let { (p, prec) ->
            return base.copy(lat = p.lat, lon = p.lon, precision = prec, source = "Mapbox")
        }
        osm?.let { (p, prec) ->
            return base.copy(lat = p.lat, lon = p.lon, precision = prec, source = "OpenStreetMap")
        }
        return base.copy(lat = null, lon = null, precision = GeoPrecision.NONE, source = "")
    }

    suspend fun lookupCep(cep: String): CepInfo? {
        val digits = cep.filter(Char::isDigit)
        if (digits.length != 8) return null
        if (cepCache.containsKey(digits)) return cepCache[digits]
        val info = runCatching {
            val o = JSONObject(Http.get("https://viacep.com.br/ws/$digits/json/"))
            if (o.optBoolean("erro")) null
            else CepInfo(o.optString("logradouro"), o.optString("bairro"), o.optString("localidade"), o.optString("uf"))
        }.getOrNull()
        cepCache[digits] = info
        return info
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- Mapbox (opcional) ----------

    private suspend fun mapbox(stop: Stop, cepInfo: CepInfo?, near: LatLon?): Pair<LatLon, GeoPrecision>? {
        val digits = stop.cep.filter(Char::isDigit)
        val cepFmt = if (digits.length == 8) "${digits.take(5)}-${digits.drop(5)}" else ""
        val houseNumber = stop.number.takeWhile { it.isDigit() }
        val common = buildString {
            append("&country=br&language=pt&limit=1&types=address,street")
            append("&access_token=").append(enc(mapboxToken))
        }
        // 1) Pesquisa estruturada (campo a campo), mais precisa
        val structured = buildString {
            append("https://api.mapbox.com/search/geocode/v6/forward?")
            append("street=").append(enc(cepInfo?.street?.ifBlank { null } ?: stop.street))
            if (houseNumber.isNotBlank()) append("&address_number=").append(enc(houseNumber))
            if (cepFmt.isNotBlank()) append("&postcode=").append(enc(cepFmt))
            if (stop.city.isNotBlank()) append("&place=").append(enc(stop.city))
            if (stop.uf.isNotBlank()) append("&region=").append(enc(stop.uf))
            append(common)
        }
        val first = parseMapbox(Http.get(structured), stop)
        if (first?.second == GeoPrecision.EXACT) return first
        // 2) Texto livre
        val q = listOf("${stop.street} ${stop.number}", cepFmt, stop.city, stop.uf, "Brasil")
            .filter { it.isNotBlank() }.joinToString(", ")
        val second = parseMapbox(Http.get("https://api.mapbox.com/search/geocode/v6/forward?q=" + enc(q) + common), stop)
        return when {
            second?.second == GeoPrecision.EXACT -> second
            else -> first ?: second
        }
    }

    private fun parseMapbox(json: String, stop: Stop): Pair<LatLon, GeoPrecision>? {
        val features = JSONObject(json).optJSONArray("features") ?: return null
        if (features.length() == 0) return null
        val f = features.getJSONObject(0)
        val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
        val props = f.optJSONObject("properties") ?: JSONObject()
        val type = props.optString("feature_type")
        val confidence = props.optJSONObject("match_code")?.optString("confidence") ?: ""
        val context = props.optJSONObject("context") ?: JSONObject()

        // Cidade errada: descarta.
        val place = context.optJSONObject("place")?.optString("name").orEmpty()
        if (stop.city.isNotBlank() && place.isNotBlank() && ListParser.similarity(place, stop.city) < 0.7) return null

        // A rua do resultado tem que parecer a rua do print.
        val resultStreet = context.optJSONObject("street")?.optString("name")?.ifBlank { null }
            ?: props.optString("name")
        val streetOk = streetMatches(resultStreet, stop.street)
        if (!streetOk && type == "street") return null
        val hasNumber = stop.number.any(Char::isDigit)
        val prec = if (type == "address" && confidence != "low" && streetOk && hasNumber) GeoPrecision.EXACT else GeoPrecision.APPROX
        return LatLon(coords.getDouble(1), coords.getDouble(0)) to prec
    }

    /** Compara nomes de rua sem o "Rua/Avenida", sem o "- D/- E" e sem números. */
    private fun streetMatches(a: String, b: String): Boolean {
        fun core(s: String) = ListParser.normalize(s)
            .replace(Regex("""^(rua|r|avenida|av|travessa|tv|rodovia|estrada|alameda|servidao)\s+"""), "")
            .replace(Regex("""\s+[de]$"""), "")
            .replace(Regex("""\d+"""), "")
            .trim()
        val x = core(a)
        val y = core(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x.contains(y) || y.contains(x) || ListParser.similarity(x, y) >= 0.6
    }

    // ---------- Nominatim (OpenStreetMap, grátis) ----------

    /** Variantes do nome da rua, porque o OpenStreetMap às vezes escreve diferente ("Rua X - E", "Rua X E"). */
    fun streetVariants(street: String, cepStreet: String?): List<String> {
        val out = linkedSetOf<String>()
        out += street
        if (!cepStreet.isNullOrBlank()) out += cepStreet
        out += street.replace(" - ", " ")
        out += street.replace(Regex("""\s*-\s*[A-Za-z]$"""), "")
        return out.filter { it.isNotBlank() }
    }

    private suspend fun nominatimQuery(params: String): JSONObject? {
        // Política do Nominatim: no máximo 1 pedido por segundo.
        val wait = 1100 - (System.currentTimeMillis() - lastNominatim)
        if (wait > 0) delay(wait)
        lastNominatim = System.currentTimeMillis()
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&countrycodes=br&$params"
        val arr = JSONArray(Http.get(url))
        return if (arr.length() > 0) arr.getJSONObject(0) else null
    }

    private suspend fun nominatim(stop: Stop, cepInfo: CepInfo?): Pair<LatLon, GeoPrecision>? {
        val houseNumber = stop.number.takeWhile { it.isDigit() }
        val cityPart = buildString {
            if (stop.city.isNotBlank()) append("&city=").append(enc(stop.city))
            if (stop.uf.isNotBlank()) append("&state=").append(enc(stop.uf))
        }
        val variants = streetVariants(stop.street, cepInfo?.street)

        // 1) rua + número
        if (houseNumber.isNotBlank()) {
            for (v in variants) {
                val r = nominatimQuery("street=" + enc("$houseNumber $v") + cityPart + "&addressdetails=1") ?: continue
                val road = r.optJSONObject("address")?.optString("road").orEmpty()
                if (road.isNotBlank() && !streetMatches(road, v)) continue
                val exact = r.optString("addresstype") in setOf("building", "house", "place") ||
                    r.optString("type") in setOf("house", "building")
                return LatLon(r.getString("lat").toDouble(), r.getString("lon").toDouble()) to
                    (if (exact) GeoPrecision.EXACT else GeoPrecision.APPROX)
            }
        }
        // 2) só a rua (ponto no meio da rua: aproximado)
        for (v in variants.take(2)) {
            val r = nominatimQuery("street=" + enc(v) + cityPart) ?: continue
            return LatLon(r.getString("lat").toDouble(), r.getString("lon").toDouble()) to GeoPrecision.APPROX
        }
        // 3) só o CEP
        val digits = stop.cep.filter(Char::isDigit)
        if (digits.length == 8) {
            val r = nominatimQuery("postalcode=" + enc("${digits.take(5)}-${digits.drop(5)}") + cityPart)
            if (r != null) {
                return LatLon(r.getString("lat").toDouble(), r.getString("lon").toDouble()) to GeoPrecision.APPROX
            }
        }
        return null
    }
}
