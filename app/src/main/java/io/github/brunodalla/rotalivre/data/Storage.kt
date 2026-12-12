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

    fun loadSettings() = Settings(
        mapboxToken = prefs.getString("mapboxToken", "") ?: "",
        valhallaUrl = prefs.getString("valhallaUrl", Settings.DEFAULT_VALHALLA) ?: Settings.DEFAULT_VALHALLA,
        voice = prefs.getBoolean("voice", true),
        defaultCity = prefs.getString("defaultCity", "") ?: "",
        defaultUf = prefs.getString("defaultUf", "") ?: "",
        autoUpdate = prefs.getBoolean("autoUpdate", true),
    )

    fun saveSettings(s: Settings) {
        prefs.edit()
            .putString("mapboxToken", s.mapboxToken.trim())
            .putString("valhallaUrl", s.valhallaUrl.trim().trimEnd('/').ifBlank { Settings.DEFAULT_VALHALLA })
            .putBoolean("voice", s.voice)
            .putString("defaultCity", s.defaultCity.trim())
            .putString("defaultUf", s.defaultUf.trim())
            .putBoolean("autoUpdate", s.autoUpdate)
            .apply()
    }
}
