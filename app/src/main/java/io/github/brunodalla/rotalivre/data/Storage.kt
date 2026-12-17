package io.github.brunodalla.rotalivre.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Guarda a rota e as configurações no próprio celular. Nada vai para servidor nenhum. */
class Storage(context: Context) {
    private val routeFile = File(context.filesDir, "rota.json")
    private val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)

    fun loadRoute(): RouteState = runCatching {
        if (routeFile.exists()) RouteState.fromJson(JSONObject(routeFile.readText())) else RouteState()
    }.getOrDefault(RouteState())

    fun saveRoute(route: RouteState) {
        val tmp = File(routeFile.parentFile, "rota.json.tmp")
        tmp.writeText(route.toJson().toString())
        tmp.renameTo(routeFile)
    }

    // ---- Endereços aprendidos (posição real marcada por você ou registrada na entrega)
    private val learnedFile = File(context.filesDir, "enderecos_aprendidos.json")
    private val learned: JSONObject by lazy {
        runCatching { JSONObject(learnedFile.readText()) }.getOrDefault(JSONObject())
    }

    /**
     * No Brasil o CEP já identifica a rua (ou o trecho dela), então CEP + número identifica o endereço,
     * mesmo que a leitura do print erre um acento no nome da rua.
     */
    private fun addressKey(stop: Stop): String {
        val cep = stop.cep.filter(Char::isDigit)
        val number = io.github.brunodalla.rotalivre.ocr.ListParser.normalize(stop.number).replace(" ", "")
        return if (cep.length == 8 && number.isNotBlank()) "$cep|$number"
        else io.github.brunodalla.rotalivre.ocr.ListParser.normalize("${stop.street} ${stop.number}")
    }

    fun learnedLocation(stop: Stop): Pair<Double, Double>? {
        val o = learned.optJSONObject(addressKey(stop)) ?: return null
        return o.getDouble("lat") to o.getDouble("lon")
    }

    fun learn(stop: Stop, lat: Double, lon: Double) {
        learned.put(addressKey(stop), JSONObject().put("lat", lat).put("lon", lon).put("t", System.currentTimeMillis()))
        runCatching { learnedFile.writeText(learned.toString()) }
    }

    fun learnedCount(): Int = learned.length()

    // ---- Tempos pelas ruas entre as paradas (para reotimizar na hora, sem internet)
    private val matrixFile = File(context.filesDir, "matriz.json")

    fun saveMatrix(ids: List<String>, m: Array<DoubleArray>) {
        val o = JSONObject()
        o.put("ids", org.json.JSONArray(ids))
        o.put("m", org.json.JSONArray().apply { m.forEach { row -> put(org.json.JSONArray().apply { row.forEach { put(it.toInt()) } }) } })
        runCatching { matrixFile.writeText(o.toString()) }
    }

    fun loadMatrix(): Pair<List<String>, Array<DoubleArray>>? = runCatching {
        val o = JSONObject(matrixFile.readText())
        val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
        val rows = o.getJSONArray("m")
        val m = Array(rows.length()) { i -> rows.getJSONArray(i).let { r -> DoubleArray(r.length()) { j -> r.getDouble(j) } } }
        ids to m
    }.getOrNull()

    fun loadSettings() = Settings(
        mapboxToken = prefs.getString("mapboxToken", "") ?: "",
        valhallaUrl = prefs.getString("valhallaUrl", Settings.DEFAULT_VALHALLA) ?: Settings.DEFAULT_VALHALLA,
        voice = prefs.getBoolean("voice", true),
        defaultCity = prefs.getString("defaultCity", "") ?: "",
        defaultUf = prefs.getString("defaultUf", "") ?: "",
        autoUpdate = prefs.getBoolean("autoUpdate", true),
        tilt3d = prefs.getBoolean("tilt3d", false),
    )

    fun saveSettings(s: Settings) {
        prefs.edit()
            .putString("mapboxToken", s.mapboxToken.trim())
            .putString("valhallaUrl", s.valhallaUrl.trim().trimEnd('/').ifBlank { Settings.DEFAULT_VALHALLA })
            .putBoolean("voice", s.voice)
            .putString("defaultCity", s.defaultCity.trim())
            .putString("defaultUf", s.defaultUf.trim())
            .putBoolean("autoUpdate", s.autoUpdate)
            .putBoolean("tilt3d", s.tilt3d)
            .apply()
    }
}
