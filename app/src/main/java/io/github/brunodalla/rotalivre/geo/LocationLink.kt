package io.github.brunodalla.rotalivre.geo

import java.net.URLDecoder

/**
 * Tira a coordenada de um link de mapa: o que outro app manda quando você toca em "Como chegar",
 * "Abrir no mapa" ou "Compartilhar local". Funciona com links do Google Maps, Waze e "geo:".
 *
 * Exemplos: geo:-27.1,-52.6 · geo:0,0?q=-27.1,-52.6(Casa) · google.navigation:q=-27.1,-52.6
 * https://www.google.com/maps/dir/?api=1&destination=-27.1,-52.6 · https://waze.com/ul?ll=-27.1,-52.6
 * https://www.google.com/maps/@-27.1,-52.6,17z
 */
object LocationLink {
    private val pair = Regex("""(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""")

    fun parse(text: String): LatLon? {
        val decoded = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        for (m in pair.findAll(decoded)) {
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lon = m.groupValues[2].toDoubleOrNull() ?: continue
            if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) return LatLon(lat, lon)
        }
        return null
    }

    /** Link curto (ex.: maps.app.goo.gl/…): precisa abrir para ver o endereço completo. */
    fun isShortLink(text: String): Boolean =
        Regex("""https?://(maps\.app\.goo\.gl|goo\.gl/maps|g\.co/kgs)/\S+""").containsMatchIn(text)

    fun firstUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value
}
