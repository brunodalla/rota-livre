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

/** Frases de manobra em português, montadas a partir do tipo da manobra do Valhalla. */
object PtBr {
    private val englishWords = Regex("""\b(the|onto|turn|continue|keep|bear|make|head|enter|exit|take|arrive|destination|roundabout|left|right|straight|ramp|merge)\b""", RegexOption.IGNORE_CASE)

    fun looksEnglish(s: String): Boolean = englishWords.findAll(s).count() >= 2

    /** Devolve (frase completa, frase curta para falar de longe) ou null se o tipo não for conhecido. */
    fun build(type: Int, m: JSONObject): Pair<String, String>? {
        val streets = m.optJSONArray("street_names")
        val street = if (streets != null && streets.length() > 0) streets.optString(0) else ""
        val para = if (street.isNotBlank()) " para $street" else ""
        val pela = if (street.isNotBlank()) " pela $street" else ""
        val exit = m.optInt("roundabout_exit_count", 0)
        val short: String
        val full: String
        when (type) {
            1, 2, 3 -> { short = "Siga em frente"; full = "Siga em frente$pela." }
            4, 5, 6 -> { short = "Você vai chegar ao destino"; full = "Você chegou ao destino." }
            7, 8 -> { short = "Continue em frente"; full = "Continue$pela." }
            9 -> { short = "Vire levemente à direita"; full = "Vire levemente à direita$para." }
            10 -> { short = "Vire à direita"; full = "Vire à direita$para." }
            11 -> { short = "Vire fechado à direita"; full = "Vire fechado à direita$para." }
            12 -> { short = "Faça o retorno pela direita"; full = "Faça o retorno pela direita$para." }
            13 -> { short = "Faça o retorno pela esquerda"; full = "Faça o retorno pela esquerda$para." }
            14 -> { short = "Vire fechado à esquerda"; full = "Vire fechado à esquerda$para." }
            15 -> { short = "Vire à esquerda"; full = "Vire à esquerda$para." }
            16 -> { short = "Vire levemente à esquerda"; full = "Vire levemente à esquerda$para." }
            17 -> { short = "Pegue o acesso em frente"; full = "Pegue o acesso em frente$para." }
            18 -> { short = "Pegue o acesso à direita"; full = "Pegue o acesso à direita$para." }
            19 -> { short = "Pegue o acesso à esquerda"; full = "Pegue o acesso à esquerda$para." }
            20 -> { short = "Pegue a saída à direita"; full = "Pegue a saída à direita$para." }
            21 -> { short = "Pegue a saída à esquerda"; full = "Pegue a saída à esquerda$para." }
            22 -> { short = "Siga em frente"; full = "Siga em frente$pela." }
            23 -> { short = "Mantenha-se à direita"; full = "Mantenha-se à direita$pela." }
            24 -> { short = "Mantenha-se à esquerda"; full = "Mantenha-se à esquerda$pela." }
            25 -> { short = "Entre na via"; full = "Entre na via$para." }
            26 -> {
                short = if (exit > 0) "Na rotatória, pegue a ${exit}ª saída" else "Entre na rotatória"
                full = if (exit > 0) "Na rotatória, pegue a ${exit}ª saída$para." else "Entre na rotatória$para."
            }
            27 -> { short = "Saia da rotatória"; full = "Saia da rotatória$para." }
            else -> return null
        }
        return full to short
    }
}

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
    /**
     * O servidor público aceita no máximo 100 pares por consulta, então pede em blocos de 10×10.
     * Devolve a matriz e quantos blocos falharam (esses usam estimativa em linha reta).
     */
    suspend fun timeMatrix(
        points: List<LatLon>,
        block: Int = 10,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Pair<Array<DoubleArray>, Int> {
        val n = points.size
        val m = Array(n) { DoubleArray(n) { Double.NaN } }
        val blocks = ((n + block - 1) / block).let { it * it }
        var done = 0
        var failed = 0
        for (s0 in 0 until n step block) {
            for (t0 in 0 until n step block) {
                onProgress(++done, blocks)
                val sources = points.subList(s0, minOf(n, s0 + block))
                val targets = points.subList(t0, minOf(n, t0 + block))
                val body = JSONObject()
                    .put("sources", toJson(sources))
                    .put("targets", toJson(targets))
                    .put("costing", "auto")
                var ok = false
                for (attempt in 1..3) {
                    try {
                        val resp = JSONObject(Http.postJson("$baseUrl/sources_to_targets", body.toString()))
                        val rows = resp.getJSONArray("sources_to_targets")
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONArray(i)
                            for (j in 0 until row.length()) {
                                val cell = row.getJSONObject(j)
                                m[s0 + i][t0 + j] = if (cell.isNull("time")) Double.NaN else cell.getDouble("time")
                            }
                        }
                        ok = true
                        break
                    } catch (e: Exception) {
                        kotlinx.coroutines.delay(1500L * attempt)
                    }
                }
                if (!ok) failed++
                kotlinx.coroutines.delay(250)
            }
        }
        // Pares sem rota encontrada: estimativa pela distância em linha reta.
        for (i in 0 until n) for (j in 0 until n) {
            if (i == j) m[i][j] = 0.0
            else if (m[i][j].isNaN()) m[i][j] = Optimizer.straightLineTime(points[i], points[j])
        }
        return m to failed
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
                val type = m.optInt("type")
                var instruction = m.optString("instruction")
                var alert = m.optString("verbal_transition_alert_instruction").ifBlank { instruction }
                var pre = m.optString("verbal_pre_transition_instruction").ifBlank { instruction }
                // O servidor não tem tradução de algumas frases (ex.: rotatória) e manda em inglês.
                // Nesses casos o app monta a frase em português.
                val local = PtBr.build(type, m)
                if (local != null && (type == 26 || type == 27 || PtBr.looksEnglish(instruction))) instruction = local.first
                if (local != null && (type == 26 || type == 27 || PtBr.looksEnglish(alert))) alert = local.second
                if (local != null && (type == 26 || type == 27 || PtBr.looksEnglish(pre))) pre = local.first
                Maneuver(
                    type = type,
                    instruction = instruction,
                    alertText = alert,
                    preText = pre,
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
