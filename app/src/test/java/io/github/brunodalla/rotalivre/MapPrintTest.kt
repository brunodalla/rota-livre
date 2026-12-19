package io.github.brunodalla.rotalivre

import io.github.brunodalla.rotalivre.geo.GeoMath
import io.github.brunodalla.rotalivre.geo.Georef
import io.github.brunodalla.rotalivre.geo.LatLon
import io.github.brunodalla.rotalivre.ocr.MapPins
import io.github.brunodalla.rotalivre.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class MapPrintTest {

    // "Verdade": print com 1,2 m por pixel, canto de cima à esquerda em (-27.080, -52.640)
    private val lat0 = -27.080
    private val lon0 = -52.640
    private val mPerPx = 1.2
    private fun truth(x: Double, y: Double) = LatLon(
        lat0 - y * mPerPx / 110_540.0,
        lon0 + x * mPerPx / (cos(Math.toRadians(lat0)) * 111_320.0),
    )

    @Test
    fun encaixaMesmoComParadasUmaQuadraFora() {
        val pins = listOf(100.0 to 200.0, 400.0 to 260.0, 700.0 to 900.0, 300.0 to 1200.0, 900.0 to 400.0, 550.0 to 650.0)
        val pairs = pins.mapIndexed { i, (x, y) ->
            val t = truth(x, y)
            // duas paradas o app tinha errado por ~120 m (uma quadra)
            val app = if (i == 1 || i == 4) LatLon(t.lat + 0.0011, t.lon) else LatLon(t.lat + 0.00005, t.lon - 0.00004)
            (x to y) to app
        }
        val g = Georef.fit(pairs)
        assertNotNull(g)
        // As duas erradas são corrigidas para o ponto do mapa (erro de poucos metros)
        for (i in listOf(1, 4)) {
            val (x, y) = pins[i]
            val d = GeoMath.distance(g!!.toLatLon(x, y), truth(x, y))
            assertTrue("erro de $d m", d < 15)
        }
        assertEquals(4, g!!.inliers)
    }

    @Test
    fun recusaQuandoNaoDaParaConfiar() {
        val pairs = listOf(
            (100.0 to 100.0) to LatLon(-27.08, -52.64),
            (500.0 to 500.0) to LatLon(-27.10, -52.70),
        )
        assertNull(Georef.fit(pairs)) // só 2 referências
    }

    @Test
    fun leBolinhasDoPrintDoMapa() {
        val w = 1160; val h = 2576
        fun l(t: String, x: Int, y: Int, wd: Int = 60, ht: Int = 40) = OcrLine(t, x, y, x + wd, y + ht)
        val lines = listOf(
            l("5:18", 50, 40), l("40+", 1000, 40),
            l("Entrega hasta las 19:30 | 13 pendentes", 120, 220, 700),
            l("44", 610, 680), l("38", 370, 795), l("33 31", 770, 1345, 130),
            l("R. Itália", 470, 450, 120),
            l("48", 95, 2200), l("Rua Itália - D 1594", 220, 2190, 400),
            l("Casa Casa Fundos, CEP 89812610", 220, 2250, 560),
            l("Início", 95, 2450, 100),
        )
        val words = listOf(
            l("44", 610, 680), l("38", 370, 795), l("33", 770, 1345), l("31", 830, 1345),
            l("13", 580, 220), l("48", 95, 2200), l("5:18", 50, 40),
        )
        val pins = MapPins.extract(lines, words, w, h)
        assertEquals(listOf("44", "38", "33", "31"), pins.map { it.label })
        assertTrue(MapPins.looksLikeMap(pins, 0))
    }
}
