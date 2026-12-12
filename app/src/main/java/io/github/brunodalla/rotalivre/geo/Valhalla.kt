package io.github.brunodalla.rotalivre.geo

import org.json.JSONArray
import org.json.JSONObject

data class Maneuver(
    val type: Int,
    val instruction: String,
    val alertText: String,     // versão curta para falar de longe
    val preText: String,       // o que falar logo antes da manobra
    val beginIndex: Int,       // índice no traçado onde a manobra acontece
    val lengthM: Double,
)

data class NavRoute(
    val shape: List<LatLon>,
    val maneuvers: List<Maneuver>,
    val lengthM: Double,
    val timeS: Double,
)

/**
 * Cliente do Valhalla (motor de rotas de código aberto). Por padrão usa o servidor público
 * da FOSSGIS (OpenStreetMap Alemanha). As instruções já vêm em português.
 */
class Valhalla(private val baseUrl: String) {

    suspend fun route(from: LatLon, to: LatLon, heading: Double? = null): NavRoute {
        val start = JSONObject().put("lat", from.lat).put("lon", from.lon).put("type", "break")
        if (heading != null) start.put("heading", heading.toInt()).put("heading_tolerance", 60)
        val body = JSONObject()
            .put("locations", JSONArray().put(start).put(JSONObject().put("lat", to.lat).put("lon", to.lon).put("type", "break")))
            .put("costing", "auto")
            .put("directions_options", JSONObject().put("language", "pt-BR").put("units", "kilometers"))
        val resp = JSONObject(Http.postJson("$baseUrl/route", body.toString()))
        return parseRoute(resp)
    }

    /** Tempo de viagem (segundos) entre cada par de pontos. Pede em blocos para respeitar os limites do servidor. */
    suspend fun timeMatrix(points: List<LatLon>, block: Int = 25): Array<DoubleArray> {
        val n = points.size
        val m = Array(n) { DoubleArray(n) }
        for (s0 in 0 until n step block) {
            for (t0 in 0 until n step block) {
                val sources = points.subList(s0, minOf(n, s0 + block))
                val targets = points.subList(t0, minOf(n, t0 + block))
                val body = JSONObject()
                    .put("sources", toJson(sources))
                    .put("targets", toJson(targets))
                    .put("costing", "auto")
                val resp = JSONObject(Http.postJson("$baseUrl/sources_to_targets", body.toString()))
                val rows = resp.getJSONArray("sources_to_targets")
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONArray(i)
                    for (j in 0 until row.length()) {
                        val cell = row.getJSONObject(j)
                        val t = if (cell.isNull("time")) Double.NaN else cell.getDouble("time")
                        m[s0 + i][t0 + j] = t
                    }
                }
            }
        }
        // Pares sem rota encontrada: estimativa pela distância em linha reta.
        for (i in 0 until n) for (j in 0 until n) {
            if (i == j) m[i][j] = 0.0
            else if (m[i][j].isNaN()) m[i][j] = Optimizer.straightLineTime(points[i], points[j])
        }
        return m
    }

    private fun toJson(points: List<LatLon>) = JSONArray().apply {
        points.forEach { put(JSONObject().put("lat", it.lat).put("lon", it.lon)) }
    }

    companion object {
        fun parseRoute(resp: JSONObject): NavRoute {
            val trip = resp.getJSONObject("trip")
            val leg = trip.getJSONArray("legs").getJSONObject(0)
            val shape = GeoMath.decodePolyline6(leg.getString("shape"))
            val arr = leg.getJSONArray("maneuvers")
            val maneuvers = (0 until arr.length()).map { i ->
                val m = arr.getJSONObject(i)
                val instruction = m.optString("instruction")
                Maneuver(
                    type = m.optInt("type"),
                    instruction = instruction,
                    alertText = m.optString("verbal_transition_alert_instruction").ifBlank { instruction },
                    preText = m.optString("verbal_pre_transition_instruction").ifBlank { instruction },
                    beginIndex = m.optInt("begin_shape_index"),
                    lengthM = m.optDouble("length", 0.0) * 1000,
                )
            }
            val summary = trip.optJSONObject("summary") ?: JSONObject()
            return NavRoute(
                shape = shape,
                maneuvers = maneuvers,
                lengthM = summary.optDouble("length", 0.0) * 1000,
                timeS = summary.optDouble("time", 0.0),
            )
        }
    }
}
