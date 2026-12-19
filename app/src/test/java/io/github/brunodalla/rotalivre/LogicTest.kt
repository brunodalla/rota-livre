package io.github.brunodalla.rotalivre

import io.github.brunodalla.rotalivre.geo.GeoMath
import io.github.brunodalla.rotalivre.geo.LatLon
import io.github.brunodalla.rotalivre.geo.Maneuver
import io.github.brunodalla.rotalivre.geo.NavRoute
import io.github.brunodalla.rotalivre.geo.Optimizer
import io.github.brunodalla.rotalivre.nav.NavEngine
import io.github.brunodalla.rotalivre.ocr.Importer
import io.github.brunodalla.rotalivre.ocr.ParsedPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    @Test
    fun cadaPacoteViraUmaParada() {
        val pkgs = listOf(
            ParsedPackage("25", "Rua Angelo Mulinari - E", "783", "Casa Sim Nome", "89809723", 1),
            ParsedPackage("23", "Rua Angelo Mulinari - E", "591", "Efapi", "89809723", 1),
            ParsedPackage("25.1", "Rua Angelo Mulinari - E", "783", "Casa Sim Nome", "89809723", 1),
            ParsedPackage("23", "Rua Angelo Mulinari - E", "591", "Efapi", "89809723", 1), // lido em outro print
        )
        val stops = Importer.mergeIntoStops(pkgs)
        assertEquals(listOf("23", "25", "25.1"), stops.map { it.mainLabel })
    }

    @Test
    fun otimizadorAchaOrdemDaLinha() {
        // Pontos em linha reta, embaralhados: a melhor ordem é seguir a linha.
        val start = LatLon(-27.10, -52.70)
        val pts = listOf(5, 2, 8, 1, 4, 7, 3, 6).map { LatLon(-27.10, -52.70 + it * 0.002) }
        val order = Optimizer.solve(Optimizer.straightLineMatrix(listOf(start) + pts))
        val visited = order.map { pts[it - 1].lon }
        assertEquals(visited.sorted(), visited)
    }

    @Test
    fun decodificaPolyline6() {
        // Exemplo da documentação do Valhalla/Google com precisão 6
        val pts = GeoMath.decodePolyline6("_izlhA~rlgdF_{geC~ywl@_kwzCn`{nI")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].lat, 1e-6)
        assertEquals(-120.2, pts[0].lon, 1e-6)
        assertEquals(43.252, pts[2].lat, 1e-6)
    }

    @Test
    fun navegacaoAvisaManobraEChegada() {
        // Rua reta para leste (~550 m) e depois vira para o norte (~330 m).
        val shape = listOf(
            LatLon(-27.1000, -52.7000), LatLon(-27.1000, -52.6950), LatLon(-27.1000, -52.6944),
            LatLon(-27.0970, -52.6944),
        )
        val route = NavRoute(
            shape,
            listOf(
                Maneuver(1, "Siga para leste.", "Siga para leste.", "Siga para leste.", 0, 550.0),
                Maneuver(15, "Vire à esquerda.", "Vire à esquerda.", "Vire à esquerda.", 2, 330.0),
                Maneuver(4, "Você chegou.", "Você chegou.", "Você chegou.", 3, 0.0),
            ),
            880.0, 120.0,
        )
        val eng = NavEngine(route, shape.last())
        val first = eng.update(LatLon(-27.1000, -52.6999), 5f, 10f)
        assertEquals("Siga para leste.", first.speak)
        assertEquals(15, first.maneuver?.type)

        val far = eng.update(LatLon(-27.1000, -52.6965), 5f, 10f)
        assertTrue(far.speak?.startsWith("Em ") == true)

        val near = eng.update(LatLon(-27.1000, -52.6947), 5f, 10f)
        assertEquals("Vire à esquerda.", near.speak)

        val notArrived = eng.update(LatLon(-27.0985, -52.6944), 5f, 10f)
        assertFalse(notArrived.arrived)
        val arrived = eng.update(LatLon(-27.0971, -52.6944), 5f, 2f)
        assertTrue(arrived.arrived)
    }

    @Test
    fun percebeQueSaiuDaRota() {
        val shape = listOf(LatLon(-27.1000, -52.7000), LatLon(-27.1000, -52.6900))
        val route = NavRoute(shape, listOf(Maneuver(1, "a", "a", "a", 0, 1000.0), Maneuver(4, "b", "b", "b", 1, 0.0)), 1000.0, 100.0)
        val eng = NavEngine(route, shape.last())
        eng.update(LatLon(-27.1000, -52.6990), 5f, 10f)
        var u = eng.update(LatLon(-27.1010, -52.6980), 5f, 10f) // ~110 m ao sul
        u = eng.update(LatLon(-27.1012, -52.6978), 5f, 10f)
        u = eng.update(LatLon(-27.1014, -52.6976), 5f, 10f)
        assertTrue(u.offRoute)
    }

    @Test
    fun comparaVersoes() {
        assertTrue(Updater.isNewer("0.1.7", "0.1.5"))
        assertTrue(Updater.isNewer("0.1.10", "0.1.9"))
        assertFalse(Updater.isNewer("0.1.5", "0.1.5"))
        assertFalse(Updater.isNewer("0.1.4", "0.1.5"))
    }

    @Test
    fun reconheceNomeDeCondominio() {
        val g = io.github.brunodalla.rotalivre.geo.Geocoder("", "", "")
        assertEquals("Condomínio Residencial Soneto", g.placeName("Condomínio Residencial Soneto", "Rua Angelo Francisco Gatto"))
        assertEquals("Condomínio Tri Hotel Smart Chapecó", g.placeName("Condomínio Tri Hotel Smart Chapecó", "Rua Arlindo Debus"))
        assertEquals(null, g.placeName("Condomínio Rua Moacir Moro D", "Rua Moacir Moro - D")) // genérico
        assertEquals(null, g.placeName("Efapi", "Rua Moacir Moro - E"))                        // só o bairro
        assertEquals(null, g.placeName("Casa Sim Nome", "Rua Angelo Mulinari - E"))
    }

    @Test
    fun rotatoriaEmPortugues() {
        val m = org.json.JSONObject()
            .put("type", 26)
            .put("instruction", "Enter the roundabout and take the 3ª exit onto Rua Aquiles Tomazelli - D.")
            .put("roundabout_exit_count", 3)
            .put("street_names", org.json.JSONArray().put("Rua Aquiles Tomazelli - D"))
        val (full, short) = io.github.brunodalla.rotalivre.geo.PtBr.build(26, m)!!
        assertEquals("Na rotatória, pegue a 3ª saída para Rua Aquiles Tomazelli - D.", full)
        assertEquals("Na rotatória, pegue a 3ª saída", short)
        assertTrue(io.github.brunodalla.rotalivre.geo.PtBr.looksEnglish(m.getString("instruction")))
        assertFalse(io.github.brunodalla.rotalivre.geo.PtBr.looksEnglish("Vire à esquerda para Rua Lions Club."))
    }

    @Test
    fun leCoordenadaDeLinksDeMapa() {
        val L = io.github.brunodalla.rotalivre.geo.LocationLink
        fun check(text: String) {
            val p = L.parse(text)!!
            assertEquals(-27.0965, p.lat, 1e-6); assertEquals(-52.6908, p.lon, 1e-6)
        }
        check("geo:-27.0965,-52.6908")
        check("geo:0,0?q=-27.0965,-52.6908(Entrega)")
        check("google.navigation:q=-27.0965,-52.6908&mode=d")
        check("https://www.google.com/maps/dir/?api=1&destination=-27.0965%2C-52.6908")
        check("https://waze.com/ul?ll=-27.0965,-52.6908&navigate=yes")
        check("Olha o local: https://www.google.com/maps/@-27.0965,-52.6908,17z")
        assertEquals(null, L.parse("geo:0,0?q=Rua+Moacir+Moro+572"))
    }

    @Test
    fun semNumero() {
        assertEquals("Linha Colônia Bacia" to "SN", io.github.brunodalla.rotalivre.ocr.ListParser.splitStreetNumber("Linha Colônia Bacia SN"))
        assertEquals("Área Rural" to "SN", io.github.brunodalla.rotalivre.ocr.ListParser.splitStreetNumber("Área Rural S/N"))
    }
}
