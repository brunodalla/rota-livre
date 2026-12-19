package io.github.brunodalla.rotalivre.ocr

import java.text.Normalizer

/** Uma linha de texto lida do print, com a posição dela na imagem (em pixels). */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/** Um pacote lido da lista do Envios Extra (antes de juntar endereços repetidos). */
data class ParsedPackage(
    val label: String,       // número do pacote ("21") ou etiqueta ("25.1") quando o quadrado mostra "-"
    val street: String,      // "Rua Moacir Moro - E"
    val number: String,      // "572", "23E"
    val complement: String,  // "Efapi", "Condomínio Branca"
    val cep: String,         // "89809744"
    val units: Int,
)

/**
 * Lê os cartões da lista de paradas do app Envios Extra a partir das linhas de texto de um print.
 *
 * Cada cartão tem, de cima para baixo:
 *   [quadrado com o número]  Rua Fulano 123 ✓
 *                            Bairro ou condomínio, CEP 00000000
 *                            Entrega 1 unidade | ETIQUETA #A-21...
 *                            Estou chegando
 *
 * A linha "Entrega N unidade(s) | ETIQUETA" fecha o cartão. Cartões cortados no topo ou no
 * pé do print são ignorados; eles aparecem inteiros no print seguinte.
 */
object ListParser {

    private val cepRegex = Regex("""CEP\s*:?\s*(\d{5})\s*-?\s*(\d{3})""", RegexOption.IGNORE_CASE)
    private val cepWordRegex = Regex("""\bCEP\b""", RegexOption.IGNORE_CASE)
    private val packageLineRegex = Regex("""(Entrega\s+\d+\s+unidade|ETIQUETA)""", RegexOption.IGNORE_CASE)
    private val unitsRegex = Regex("""Entrega\s+(\d+)\s+unidade""", RegexOption.IGNORE_CASE)
    private val labelRegex = Regex("""#+\s*[A-Z]?\s*-?\s*(\d{1,4}(?:[.,]\d{1,2})?)""", RegexOption.IGNORE_CASE)
    private val boxRegex = Regex("""^\s*(\d{1,4}|-|–|—)\s*$""")
    private val mergedBoxRegex = Regex("""^\s*(\d{1,4})\s+(\p{L}.*)$""")
    private val timeWindowRegex = Regex("""\d{1,2}[:h]\d{2}\s*h?\s*a\s*\d{1,2}[:h]\d{2}""", RegexOption.IGNORE_CASE)

    // Linhas que separam um cartão do outro
    private val boundaryPrefixes = listOf(
        "estou chegando", "chego em", "já cheguei", "ja cheguei", "área ", "area ",
        "paradas visitadas", "unidades no veículo", "unidades no veiculo",
        "início", "inicio", "disponíveis", "disponiveis", "agendados", "entregue", "não entregue",
    )
    // Cabeçalho do app e barra de notificação do celular: separam cartões onde quer que apareçam
    private val boundaryContains = listOf("paradas visitadas", "unidades no veículo", "unidades no veiculo")
    private val statusBarTime = Regex("""^\s*\d{1,2}:\d{2}(\s|$)""")
    // Palavras que começam um nome de rua
    private val streetStart = Regex(
        """^\s*(rua|r\.|avenida|av\.?|travessa|tv\.?|rodovia|rod\.?|estrada|est\.?|alameda|al\.?|servid[aã]o|pra[cç]a|linha|beco|largo|via|viela|caminho|loteamento|condom[ií]nio|quadra|vila|marginal|acesso)\b""",
        RegexOption.IGNORE_CASE,
    )
    // Linhas que aparecem dentro do cartão mas não interessam
    private val ignoredPrefixes = listOf("com horário", "com horario", "aberto 24", "fechado")

    fun parse(lines: List<OcrLine>, imageWidth: Int): List<ParsedPackage> {
        val sorted = lines
            .filter { it.text.isNotBlank() }
            .sortedWith(compareBy({ (it.top + it.bottom) / 2 }, { it.left }))
        val result = mutableListOf<ParsedPackage>()
        var current = mutableListOf<OcrLine>()

        for (line in sorted) {
            when {
                packageLineRegex.containsMatchIn(line.text) -> {
                    parseCard(current, line, imageWidth)?.let { result += it }
                    current = mutableListOf()
                }
                isBoundary(line.text) -> current = mutableListOf()
                isIgnored(line.text) -> Unit
                else -> current += line
            }
        }
        return result
    }

    private fun isBoundary(text: String): Boolean {
        val t = text.trim().lowercase()
        if (timeWindowRegex.containsMatchIn(t)) return true
        if (statusBarTime.containsMatchIn(t)) return true
        if (boundaryContains.any { t.contains(it) }) return true
        return boundaryPrefixes.any { t.startsWith(it) }
    }

    private fun isIgnored(text: String): Boolean {
        val t = text.trim().lowercase()
        return ignoredPrefixes.any { t.startsWith(it) }
    }

    private fun parseCard(cardLines: List<OcrLine>, packageLine: OcrLine, imageWidth: Int): ParsedPackage? {
        if (cardLines.isEmpty()) return null

        // 1. O quadrado verde com o número fica na margem esquerda.
        val boxLimit = (imageWidth * 0.20).toInt()
        var box = cardLines.firstOrNull { boxRegex.matches(it.text) && it.left < boxLimit }
        var content = cardLines.filter { it !== box }
        if (box != null) {
            // Tudo que está acima do quadrado é de outro lugar da tela (ex.: barra de notificação)
            val limit = box.top - (box.bottom - box.top)
            content = content.filter { it.bottom >= limit }
        }
        if (box == null) {
            // Às vezes a leitura junta o número do quadrado com a rua: "21 Rua Fulano 139"
            val first = content.first()
            val m = mergedBoxRegex.find(first.text)
            if (m != null && first.left < boxLimit) {
                box = first.copy(text = m.groupValues[1])
                content = listOf(first.copy(text = m.groupValues[2])) + content.drop(1)
            }
        }

        // A rua começa na linha que tem "Rua", "Avenida" etc. Linhas antes disso são lixo.
        val streetIdx = content.indexOfFirst { streetStart.containsMatchIn(it.text.trimStart('-', '–', '—', ' ')) }
        if (streetIdx > 0) content = content.drop(streetIdx)
        if (content.isEmpty()) return null

        // 2. A linha do CEP (os 8 dígitos podem ter caído na linha de baixo).
        val cepIdx = content.indexOfFirst { cepWordRegex.containsMatchIn(it.text) }
        if (cepIdx <= 0) return null // sem rua acima do CEP: cartão cortado no topo
        val cepText = content[cepIdx].text + " " + (content.getOrNull(cepIdx + 1)?.text ?: "")
        val cepMatch = cepRegex.find(cepText) ?: return null
        val cep = cepMatch.groupValues[1] + cepMatch.groupValues[2]

        // 3. Rua: da primeira linha até a linha que tem o número da casa.
        val above = content.subList(0, cepIdx).map { it.text.trim() }
        val numberLine = above.indexOfFirst { line -> line.split(Regex("\\s+")).any { tok -> tok.any(Char::isDigit) } }
        val streetEnd = if (numberLine >= 0) numberLine else above.lastIndex
        val streetRaw = above.subList(0, streetEnd + 1).joinToString(" ")
        val complementBefore = above.subList(streetEnd + 1, above.size)
        val cepLineBefore = content[cepIdx].text.substring(0, cepWordRegex.find(content[cepIdx].text)!!.range.first)
        val complement = (complementBefore + cepLineBefore)
            .joinToString(" ")
            .trim().trimEnd(',', ' ', ';', '-')
            .trim()

        val (street, number) = splitStreetNumber(cleanStreet(streetRaw))
        if (street.length < 3) return null

        // 4. Número do pacote: o do quadrado; se for "-", usa a etiqueta (ex.: 25.1).
        val tagLabel = labelRegex.find(packageLine.text)?.groupValues?.get(1)?.replace(',', '.')
        val boxText = box?.text?.trim()
        val label = when {
            boxText != null && boxText.all(Char::isDigit) -> boxText
            tagLabel != null -> tagLabel
            else -> "-"
        }
        val units = unitsRegex.find(packageLine.text)?.groupValues?.get(1)?.toIntOrNull() ?: 1

        return ParsedPackage(label, street, number, complement, cep, units)
    }

    /** Tira o selinho de "verificado" e outros restos que a leitura pega no fim da linha. */
    fun cleanStreet(raw: String): String {
        var tokens = raw.replace(Regex("""[✓✔☑©®@⊘Øø•·|]"""), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() }
        val lastDigit = tokens.indexOfLast { tok -> tok.any(Char::isDigit) }
        if (lastDigit >= 0 && lastDigit < tokens.lastIndex) {
            val tail = tokens.subList(lastDigit + 1, tokens.size)
            if (tail.all { it.length <= 2 }) tokens = tokens.subList(0, lastDigit + 1)
        }
        return tokens.joinToString(" ").trim().trimStart('-', '–', '—', ' ').trimEnd(',', '.', ';')
            .replace(Regex("""\s*-\s*([EDed])\s+(?=\d)"""), " - $1 ")
    }

    /** "Rua Moacir Moro - E 572" → ("Rua Moacir Moro - E", "572"). */
    fun splitStreetNumber(s: String): Pair<String, String> {
        val tokens = s.split(" ").filter { it.isNotBlank() }
        // "Linha Colônia Bacia SN" / "S/N": sem número
        if (tokens.size > 1 && tokens.last().replace("/", "").replace(".", "").equals("SN", ignoreCase = true)) {
            return tokens.dropLast(1).joinToString(" ").trimEnd(',', ' ', '-') to "SN"
        }
        val idx = tokens.indexOfLast { tok -> tok.first().isDigit() }
        if (idx <= 0) return s to ""
        val number = tokens.subList(idx, tokens.size).joinToString(" ")
        val street = tokens.subList(0, idx).joinToString(" ").trimEnd(',', ' ')
        return street to number
    }

    /** 0..1: quão parecidos são dois nomes de rua, ignorando acentos e pontuação. */
    fun similarity(a: String, b: String): Double {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val prev = IntArray(y.length + 1) { it }
        val cur = IntArray(y.length + 1)
        for (i in 1..x.length) {
            cur[0] = i
            for (j in 1..y.length) {
                val cost = if (x[i - 1] == y[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            cur.copyInto(prev)
        }
        return 1.0 - prev[y.length].toDouble() / maxOf(x.length, y.length)
    }

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}
