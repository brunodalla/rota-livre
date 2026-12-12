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
class Importer(private val context: Context) {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun readImages(uris: List<Uri>, onProgress: (Int, Int) -> Unit): List<ParsedPackage> {
        val all = mutableListOf<ParsedPackage>()
        uris.forEachIndexed { i, uri ->
            onProgress(i + 1, uris.size)
            all += readImage(uri)
        }
        return all
    }

    private suspend fun readImage(uri: Uri): List<ParsedPackage> = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return@withContext emptyList()

        // Print longo (com rolagem): corta em pedaços que se sobrepõem, para a leitura não perder detalhe.
        val chunkH = (w * 1.8).toInt()
        val overlap = (w * 0.7).toInt()
        if (h <= chunkH + overlap / 2) {
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@withContext emptyList()
            return@withContext recognize(bmp)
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
                result += recognize(region)
                region.recycle()
                if (bottom >= h) break
                top = bottom - overlap
            }
            decoder.recycle()
        }
        result
    }

    private suspend fun recognize(bitmap: Bitmap): List<ParsedPackage> {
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
        return ListParser.parse(lines, bitmap.width)
    }

    companion object {
        /**
         * Junta os pacotes lidos em paradas:
         * - o mesmo pacote lido em dois prints conta uma vez só;
         * - pacotes diferentes no mesmo endereço viram uma parada só.
         */
        fun mergeIntoStops(packages: List<ParsedPackage>, existing: List<Stop> = emptyList()): List<Stop> {
            val stops = existing.toMutableList()
            val seenLabels = existing.flatMap { it.labels }.filter { it != "-" }.toMutableSet()

            fun addressKey(street: String, number: String, cep: String) =
                ListParser.normalize("$street $number") + "|" + cep.filter(Char::isDigit)

            for (p in packages) {
                if (p.label != "-" && p.label in seenLabels) continue
                val key = addressKey(p.street, p.number, p.cep)
                val idx = stops.indexOfFirst { addressKey(it.street, it.number, it.cep) == key }
                if (idx >= 0) {
                    val s = stops[idx]
                    if (p.label == "-" && "-" in s.labels) continue
                    stops[idx] = s.copy(labels = s.labels + p.label, units = s.units + p.units)
                } else {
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
                if (p.label != "-") seenLabels += p.label
            }
            return stops.sortedWith(compareBy({ labelSortKey(it.mainLabel) }, { it.mainLabel }))
        }

        fun labelSortKey(label: String): Double = label.replace(',', '.').toDoubleOrNull() ?: Double.MAX_VALUE
    }
}
