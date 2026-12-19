package io.github.brunodalla.rotalivre.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.brunodalla.rotalivre.data.Stop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Lê prints da lista do Envios Extra (um print normal, vários, ou um print longo com rolagem)
 * e devolve os pacotes encontrados. Tudo roda no celular, sem internet.
 */
/** O que veio dos prints: pacotes da lista e, se houver, prints do mapa com as bolinhas numeradas. */
data class ImportResult(val packages: List<ParsedPackage>, val maps: List<List<MapPin>>)

class Importer(private val context: Context) {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun readImages(uris: List<Uri>, onProgress: (Int, Int) -> Unit): ImportResult {
        val all = mutableListOf<ParsedPackage>()
        val maps = mutableListOf<List<MapPin>>()
        uris.forEachIndexed { i, uri ->
            onProgress(i + 1, uris.size)
            val (pkgs, pins) = readImage(uri)
            all += pkgs
            if (MapPins.looksLikeMap(pins, pkgs.size)) maps += pins
        }
        return ImportResult(all, maps)
    }

    private suspend fun readImage(uri: Uri): Pair<List<ParsedPackage>, List<MapPin>> = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return@withContext emptyList<ParsedPackage>() to emptyList<MapPin>()

        // Print longo (com rolagem): corta em pedaços que se sobrepõem, para a leitura não perder detalhe.
        val chunkH = (w * 1.8).toInt()
        val overlap = (w * 0.7).toInt()
        if (h <= chunkH + overlap / 2) {
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@withContext emptyList<ParsedPackage>() to emptyList<MapPin>()
            return@withContext recognize(bmp, withPins = true)
        }

        val result = mutableListOf<ParsedPackage>()
        context.contentResolver.openInputStream(uri)?.use { input ->
            @Suppress("DEPRECATION")
            val decoder = if (android.os.Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(input)
            else BitmapRegionDecoder.newInstance(input, false)
            decoder ?: return@use
            var top = 0
            while (top < h) {
                val bottom = minOf(h, top + chunkH)
                val region = decoder.decodeRegion(Rect(0, top, w, bottom), null)
                result += recognize(region, withPins = false).first
                region.recycle()
                if (bottom >= h) break
                top = bottom - overlap
            }
            decoder.recycle()
        }
        result to emptyList<MapPin>()
    }

    private suspend fun recognize(bitmap: Bitmap, withPins: Boolean): Pair<List<ParsedPackage>, List<MapPin>> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val text = suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        val lines = text.textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                OcrLine(line.text, box.left, box.top, box.right, box.bottom)
            }
        }
        val packages = ListParser.parse(lines, bitmap.width)
        if (!withPins || packages.isNotEmpty()) return packages to emptyList()
        val words = text.textBlocks.flatMap { block ->
            block.lines.flatMap { line ->
                line.elements.mapNotNull { el ->
                    val box = el.boundingBox ?: return@mapNotNull null
                    OcrLine(el.text, box.left, box.top, box.right, box.bottom)
                }
            }
        }
        return packages to MapPins.extract(lines, words, bitmap.width, bitmap.height)
    }

    companion object {
        /**
         * Transforma os pacotes lidos em paradas, seguindo o print: cada pacote é uma parada
         * (o 25 e o 25.1 podem ficar em lugares diferentes, mesmo com endereço parecido).
         * O mesmo pacote lido em dois prints conta uma vez só.
         */
        fun mergeIntoStops(packages: List<ParsedPackage>, existing: List<Stop> = emptyList()): List<Stop> {
            val stops = existing.toMutableList()
            val seen = existing.map { identity(it.mainLabel, it.street, it.number, it.cep) }.toMutableSet()

            for (p in packages) {
                val key = identity(p.label, p.street, p.number, p.cep)
                if (key in seen) continue
                seen += key
                run {
                    stops += Stop(
                        id = UUID.randomUUID().toString(),
                        labels = listOf(p.label),
                        street = p.street,
                        number = p.number,
                        complement = p.complement,
                        cep = p.cep,
                        units = p.units,
                    )
                }
            }
            return stops.sortedWith(compareBy({ labelSortKey(it.mainLabel) }, { it.mainLabel }))
        }

        /** Pacote com número: o número identifica. Sem número ("-"): o endereço identifica. */
        private fun identity(label: String, street: String, number: String, cep: String): String =
            if (label != "-") "L:$label"
            else "A:" + ListParser.normalize("$street $number") + "|" + cep.filter(Char::isDigit)

        fun labelSortKey(label: String): Double = label.replace(',', '.').toDoubleOrNull() ?: Double.MAX_VALUE
    }
}
