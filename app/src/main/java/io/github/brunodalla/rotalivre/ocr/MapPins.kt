package io.github.brunodalla.rotalivre.ocr

/** Uma bolinha numerada lida do print do mapa do app de entregas: número e ponta do marcador (pixels). */
data class MapPin(val label: String, val x: Double, val y: Double)

/**
 * Lê as bolinhas numeradas de um print do MAPA do Envios Extra.
 *
 * Os marcadores têm só o número da parada dentro. A ponta de baixo do marcador é o local exato.
 * Ignora a barra de cima (hora, "13 pendentes"), o cartão de baixo (endereço) e a barra de navegação.
 */
object MapPins {
    private val numberToken = Regex("""^\d{1,3}(?:[.,]\d{1,2})?$""")
    private val sheetWords = Regex("""\b(CEP|ETIQUETA|Entrega|In[ií]cio|Dispon[ií]veis|Agendados)\b""", RegexOption.IGNORE_CASE)

    /**
     * @param lines linhas inteiras (para saber se um número está sozinho ou no meio de um texto)
     * @param words palavras soltas com a posição de cada uma
     */
    fun extract(lines: List<OcrLine>, words: List<OcrLine>, imageWidth: Int, imageHeight: Int): List<MapPin> {
        // Começo do cartão de baixo (endereço da parada selecionada)
        val sheetLines = lines.filter { sheetWords.containsMatchIn(it.text) && it.top > imageHeight * 0.55 }
        val lineH = lines.map { it.bottom - it.top }.sorted().let { if (it.isEmpty()) 40 else it[it.size / 2] }
        val bottomCut = sheetLines.minOfOrNull { it.top }?.let { it - lineH * 3 } ?: (imageHeight * 0.86).toInt()
        val topCut = (imageHeight * 0.09).toInt()

        // Só números que estão "sozinhos" (a linha inteira é feita de números)
        val numericLines = lines.filter { l -> l.text.trim().split(Regex("\\s+")).all { numberToken.matches(it) } }
        fun insideNumericLine(w: OcrLine) = numericLines.any { l ->
            w.left >= l.left - 4 && w.right <= l.right + 4 && w.top >= l.top - 4 && w.bottom <= l.bottom + 4
        }

        val pins = words
            .filter { numberToken.matches(it.text.trim()) && insideNumericLine(it) }
            .filter { it.top > topCut && it.bottom < bottomCut }
            .map { w ->
                val h = (w.bottom - w.top).toDouble()
                MapPin(
                    label = w.text.trim().replace(',', '.'),
                    x = (w.left + w.right) / 2.0,
                    y = w.bottom + h * 0.6, // a ponta do marcador fica logo abaixo do número
                )
            }
        // Mesmo número lido duas vezes: fica o primeiro
        return pins.distinctBy { it.label }
    }

    /** Um print é "de mapa" se tem várias bolinhas numeradas e nenhum cartão de lista. */
    fun looksLikeMap(pins: List<MapPin>, listPackages: Int): Boolean = listPackages == 0 && pins.size >= 3
}
