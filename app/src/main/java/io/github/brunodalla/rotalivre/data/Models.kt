package io.github.brunodalla.rotalivre.data

import org.json.JSONArray
import org.json.JSONObject

enum class GeoPrecision { NONE, APPROX, EXACT, MANUAL }
enum class StopStatus { PENDING, DELIVERED, SKIPPED }

/**
 * Uma parada da rota. Um endereço pode ter mais de um pacote
 * (ex.: etiquetas 25 e 25.1 no mesmo endereço), por isso [labels] é uma lista.
 */
data class Stop(
    val id: String,
    val labels: List<String>,
    val street: String,
    val number: String,
    val complement: String = "",
    val cep: String = "",
    val city: String = "",
    val uf: String = "",
    val units: Int = 1,
    val lat: Double? = null,
    val lon: Double? = null,
    val precision: GeoPrecision = GeoPrecision.NONE,
    val status: StopStatus = StopStatus.PENDING,
    val source: String = "",   // quem achou o endereço: "Mapbox", "OpenStreetMap", "CEP", "você"
) {
    val hasLocation: Boolean get() = lat != null && lon != null
    val mainLabel: String get() = labels.firstOrNull { it != "-" } ?: labels.firstOrNull() ?: "?"
    val labelsText: String get() = labels.joinToString(" · ")
    val addressLine: String get() = listOf(street, number).filter { it.isNotBlank() }.joinToString(" ")
    val detailLine: String
        get() = listOf(complement, cep.takeIf { it.isNotBlank() }?.let { "CEP $it" })
            .filter { !it.isNullOrBlank() }.joinToString(", ")

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("labels", JSONArray(labels))
        put("street", street)
        put("number", number)
        put("complement", complement)
        put("cep", cep)
        put("city", city)
        put("uf", uf)
        put("units", units)
        lat?.let { put("lat", it) }
        lon?.let { put("lon", it) }
        put("precision", precision.name)
        put("status", status.name)
        put("source", source)
    }

    companion object {
        fun fromJson(o: JSONObject): Stop {
            val labelsArr = o.optJSONArray("labels") ?: JSONArray()
            return Stop(
                id = o.getString("id"),
                labels = (0 until labelsArr.length()).map { labelsArr.getString(it) },
                street = o.optString("street"),
                number = o.optString("number"),
                complement = o.optString("complement"),
                cep = o.optString("cep"),
                city = o.optString("city"),
                uf = o.optString("uf"),
                units = o.optInt("units", 1),
                lat = if (o.has("lat")) o.getDouble("lat") else null,
                lon = if (o.has("lon")) o.getDouble("lon") else null,
                precision = runCatching { GeoPrecision.valueOf(o.optString("precision")) }
                    .getOrDefault(GeoPrecision.NONE),
                status = runCatching { StopStatus.valueOf(o.optString("status")) }
                    .getOrDefault(StopStatus.PENDING),
                source = o.optString("source"),
            )
        }
    }
}

/** A rota atual: a lista de paradas já na ordem em que serão feitas. */
data class RouteState(
    val stops: List<Stop> = emptyList(),
    val optimized: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("optimized", optimized)
        put("stops", JSONArray().apply { stops.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): RouteState {
            val arr = o.optJSONArray("stops") ?: JSONArray()
            return RouteState(
                stops = (0 until arr.length()).map { Stop.fromJson(arr.getJSONObject(it)) },
                optimized = o.optBoolean("optimized"),
            )
        }
    }
}

data class Settings(
    val mapboxToken: String = "",
    val valhallaUrl: String = DEFAULT_VALHALLA,
    val voice: Boolean = true,
    val defaultCity: String = "",
    val defaultUf: String = "",
    val autoUpdate: Boolean = true,
    val tilt3d: Boolean = false,
) {
    companion object {
        const val DEFAULT_VALHALLA = "https://valhalla1.openstreetmap.de"
        const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"
    }
}
