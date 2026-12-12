package io.github.brunodalla.rotalivre

import io.github.brunodalla.rotalivre.ocr.ListParser
import io.github.brunodalla.rotalivre.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListParserTest {

    private var y = 0
    private fun line(text: String, left: Int = 115, height: Int = 30): OcrLine {
        val l = OcrLine(text, left, y, left + 400, y + height)
        y += height + 12
        return l
    }

    @Test
    fun leCartoesDoPrint() {
        y = 0
        val lines = listOf(
            line("08:15h a 13:00h", left = 460),
            OcrLine("21", 55, y, 75, y + 25),
            line("Rua Ernesta Guarani Graciani Zanrosso 139 ©"),
            line("Efapi, CEP 89809742"),
            line("Com horário comercial"),
            line("Entrega 1 unidade | ETIQUETA #A-21..."),
            line("Estou chegando"),
            line("08:15h a 13:00h", left = 460),
        ) + run {
            val boxTop = y
            listOf(
                OcrLine("19", 55, boxTop, 75, boxTop + 25),
                line("Rua Arlindo Debus 23E ⊘"),
                line("Condomínio Tri Hotel Smart Chapecó, CEP"),
                line("89809744"),
                line("Entrega 1 unidade | ETIQUETA #A-19..."),
                line("Estou chegando"),
            )
        } + run {
            val boxTop = y
            listOf(
                OcrLine("7", 55, boxTop, 75, boxTop + 25),
                line("Avenida Deputado Federal Ernesto de"),
                line("Marco - E 772 @"),
                line("Efapi, CEP 89809720"),
                line("Entrega 2 unidades | ETIQUETA #A-7..."),
                line("Chego em 30 minutos"),
            )
        } + run {
            val boxTop = y
            listOf(
                OcrLine("-", 55, boxTop, 75, boxTop + 25),
                line("Rua Angelo Mulinari - E 783"),
                line("Casa Sim Nome, CEP 89809723"),
                line("Entrega 1 unidade | ETIQUETA ##A-25.1..."),
                line("Chego em 30 minutos"),
            )
        } + listOf(
            // cartão cortado no pé do print: sem CEP, deve ser ignorado
            line("08:15h a 13:00h", left = 460),
            line("Rua Angelo Mulinari - E 591"),
        )

        val result = ListParser.parse(lines, imageWidth = 610)
        assertEquals(4, result.size)

        assertEquals("21", result[0].label)
        assertEquals("Rua Ernesta Guarani Graciani Zanrosso", result[0].street)
        assertEquals("139", result[0].number)
        assertEquals("Efapi", result[0].complement)
        assertEquals("89809742", result[0].cep)

        assertEquals("19", result[1].label)
        assertEquals("Rua Arlindo Debus", result[1].street)
        assertEquals("23E", result[1].number)
        assertEquals("Condomínio Tri Hotel Smart Chapecó", result[1].complement)
        assertEquals("89809744", result[1].cep)

        assertEquals("7", result[2].label)
        assertEquals("Avenida Deputado Federal Ernesto de Marco - E", result[2].street)
        assertEquals("772", result[2].number)
        assertEquals(2, result[2].units)

        assertEquals("25.1", result[3].label)
        assertEquals("Rua Angelo Mulinari - E", result[3].street)
        assertEquals("783", result[3].number)
    }

    @Test
    fun separaRuaENumero() {
        assertEquals("Rua Moacir Moro - D" to "121D", ListParser.splitStreetNumber("Rua Moacir Moro - D 121D"))
        assertEquals("Rua Izêo Rosa - E" to "890", ListParser.splitStreetNumber("Rua Izêo Rosa - E 890"))
    }

    @Test
    fun arrumaTracoColado() {
        assertEquals(
            "Avenida Deputado Federal Ernesto de Marco - E 772",
            ListParser.cleanStreet("Avenida Deputado Federal Ernesto de Marco -E 772 ©"),
        )
    }

    @Test
    fun reconheceNomeOficialParecido() {
        assertTrue(ListParser.similarity("Rua Izêo Rosa - E", "Rua Izêẽo Rosa - E") >= 0.75)
        assertTrue(ListParser.similarity("Rua Izêo Rosa - E", "Rua Moacir Moro - E") < 0.75)
    }

    @Test
    fun pacoteComTracoUsaEtiqueta() {
        y = 0
        val lines = listOf(
            line("08:15h a 13:00h", left = 460),
            line("— Rua Angelo Mulinari - E 783", left = 50),
            line("Casa Sim Nome, CEP 89809723"),
            line("Entrega 1 unidade | ETIQUETA ##A-25.1…"),
            line("Chego em 30 minutos"),
        )
        val r = ListParser.parse(lines, 610)
        assertEquals(1, r.size)
        assertEquals("25.1", r[0].label)
        assertEquals("Rua Angelo Mulinari - E", r[0].street)
    }

    @Test
    fun ignoraBarraDeNotificacaoECabecalho() {
        y = 0
        val statusTop = y
        val lines = listOf(
            OcrLine("9:26", 25, statusTop, 70, statusTop + 20),
            OcrLine("Vo 50,tl 51", 420, statusTop, 580, statusTop + 20),
        ).also { y += 40 } + listOf(
            line("11 de 52 paradas visitadas", left = 22),
            line("44 unidades no veículo", left = 22),
        ) + run {
            val boxTop = y
            listOf(
                OcrLine("22", 55, boxTop, 75, boxTop + 25),
                line("Rua Moacir Moro - E 572 ©"),
                line("Efapi, CEP 89809725"),
                line("Entrega 1 unidade | ETIQUETA #A-22..."),
                line("Estou chegando"),
            )
        }
        val r = ListParser.parse(lines, 610)
        assertEquals(1, r.size)
        assertEquals("22", r[0].label)
        assertEquals("Rua Moacir Moro - E", r[0].street)
        assertEquals("572", r[0].number)
        assertEquals("Efapi", r[0].complement)
    }

    @Test
    fun ignoraLixoSemCabecalho() {
        // Mesmo se a barra de status não for reconhecida, o lixo acima do quadrado é descartado
        y = 0
        val lines = listOf(line("Vo 50,tl 51", left = 420), line("algo 12 qualquer", left = 300)) + run {
            val boxTop = y
            listOf(
                OcrLine("22", 55, boxTop, 75, boxTop + 25),
                line("Rua Moacir Moro - E 572"),
                line("Efapi, CEP 89809725"),
                line("Entrega 1 unidade | ETIQUETA #A-22..."),
            )
        }
        val r = ListParser.parse(lines, 610)
        assertEquals("Rua Moacir Moro - E", r.single().street)
        assertEquals("Efapi", r.single().complement)
    }
}
