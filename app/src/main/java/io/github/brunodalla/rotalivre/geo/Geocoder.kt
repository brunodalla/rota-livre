package io.github.brunodalla.rotalivre.geo

import io.github.brunodalla.rotalivre.data.GeoPrecision
import io.github.brunodalla.rotalivre.data.Stop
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

    suspend fun geocode(stop: Stop, near: LatLon?): Stop {
        val cepInfo = lookupCep(stop.cep)
        val city = cepInfo?.city?.ifBlank { null } ?: stop.city.ifBlank { defaultCity }
        val uf = cepInfo?.uf?.ifBlank { null } ?: stop.uf.ifBlank { defaultUf }
        val base = stop.copy(city = city, uf = uf)

        if (mapboxToken.isNotBlank()) {
            runCatching { mapbox(base, near) }.getOrNull()?.let { (p, prec) ->
                return base.copy(lat = p.lat, lon = p.lon, precision = prec)
            }
        }
        runCatching { nominatim(base, cepInfo) }.getOrNull()?.let { (p, prec) ->
            return base.copy(lat = p.lat, lon = p.lon, precision = prec)
        }
        return base.copy(lat = null, lon = null, precision = GeoPrecision.NONE)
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

    private suspend fun mapbox(stop: Stop, near: LatLon?): Pair<LatLon, GeoPrecision>? {
        val cepFmt = stop.cep.filter(Char::isDigit).let { if (it.length == 8) "${it.take(5)}-${it.drop(5)}" else "" }
        val q = listOf("${stop.street} ${stop.number}", cepFmt, stop.city, stop.uf, "Brasil")
            .filter { it.isNotBlank() }.joinToString(", ")
        val url = buildString {
            append("https://api.mapbox.com/search/geocode/v6/forward?q=").append(enc(q))
            append("&country=br&language=pt&limit=1&types=address,street")
            if (near != null) append("&proximity=${near.lon},${near.lat}")
            append("&access_token=").append(enc(mapboxToken))
        }
        val features = JSONObject(Http.get(url)).optJSONArray("features") ?: return null
        if (features.length() == 0) return null
        val f = features.getJSONObject(0)
        val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
        val props = f.optJSONObject("properties") ?: JSONObject()
        val type = props.optString("feature_type")
        val confidence = props.optJSONObject("match_code")?.optString("confidence") ?: ""
        val prec = if (type == "address" && confidence in setOf("exact", "high")) GeoPrecision.EXACT else GeoPrecision.APPROX
        return LatLon(coords.getDouble(1), coords.getDouble(0)) to prec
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
                val r = nominatimQuery("street=" + enc("$houseNumber $v") + cityPart) ?: continue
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
