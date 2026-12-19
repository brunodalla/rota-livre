package io.github.brunodalla.rotalivre.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Encaixa um print de mapa no mapa real.
 *
 * Usa como referência as paradas que aparecem no print E que o app já localizou. Mesmo que algumas
 * estejam erradas (uma quadra fora), elas são descartadas: o encaixe escolhido é o que concorda com
 * a maioria (RANSAC). Depois, qualquer bolinha do print vira coordenada real.
 *
 * Modelo: semelhança (escala + giro pequeno + deslocamento). Os mapas do app ficam com o norte para cima.
 */
class Georef private constructor(
    private val lat0: Double,
    private val lon0: Double,
    private val ar: Double, private val ai: Double, // a = escala·giro (número complexo)
    private val br: Double, private val bi: Double, // b = deslocamento
    val inliers: Int,
    val total: Int,
    val medianErrorM: Double,
) {
    private val kx get() = cos(Math.toRadians(lat0)) * 111_320.0

    fun toLatLon(x: Double, y: Double): LatLon {
        val u = x
        val v = -y
        val e = ar * u - ai * v + br
        val n = ar * v + ai * u + bi
        return LatLon(lat0 + n / 110_540.0, lon0 + e / kx)
    }

    companion object {
        private const val INLIER_M = 70.0
        private const val MAX_ROTATION_DEG = 20.0

        /** @param pairs (x, y do print) → coordenada que o app tinha para aquela parada */
        fun fit(pairs: List<Pair<Pair<Double, Double>, LatLon>>): Georef? {
            if (pairs.size < 3) return null
            val lat0 = pairs.map { it.second.lat }.average()
            val lon0 = pairs.map { it.second.lon }.average()
            val kx = cos(Math.toRadians(lat0)) * 111_320.0
            // z = ponto no print (x, -y); w = ponto real em metros (leste, norte)
            val zr = DoubleArray(pairs.size) { pairs[it].first.first }
            val zi = DoubleArray(pairs.size) { -pairs[it].first.second }
            val wr = DoubleArray(pairs.size) { (pairs[it].second.lon - lon0) * kx }
            val wi = DoubleArray(pairs.size) { (pairs[it].second.lat - lat0) * 110_540.0 }

            fun errors(a: DoubleArray, b: DoubleArray) = DoubleArray(pairs.size) { k ->
                val er = a[0] * zr[k] - a[1] * zi[k] + b[0] - wr[k]
                val ei = a[0] * zi[k] + a[1] * zr[k] + b[1] - wi[k]
                hypot(er, ei)
            }

            var bestIn: List<Int> = emptyList()
            var bestMed = Double.MAX_VALUE
            for (i in pairs.indices) for (j in i + 1 until pairs.size) {
                val dzr = zr[i] - zr[j]; val dzi = zi[i] - zi[j]
                val den = dzr * dzr + dzi * dzi
                if (den < 400.0) continue // pontos colados no print: encaixe instável
                val dwr = wr[i] - wr[j]; val dwi = wi[i] - wi[j]
                val a = doubleArrayOf((dwr * dzr + dwi * dzi) / den, (dwi * dzr - dwr * dzi) / den)
                val rot = Math.toDegrees(atan2(a[1], a[0]))
                val scale = hypot(a[0], a[1])
                if (abs(rot) > MAX_ROTATION_DEG || scale < 0.02 || scale > 200) continue
                val b = doubleArrayOf(wr[i] - (a[0] * zr[i] - a[1] * zi[i]), wi[i] - (a[0] * zi[i] + a[1] * zr[i]))
                val err = errors(a, b)
                val ins = err.indices.filter { err[it] <= INLIER_M }
                val med = ins.map { err[it] }.sorted().let { if (it.isEmpty()) Double.MAX_VALUE else it[it.size / 2] }
                if (ins.size > bestIn.size || (ins.size == bestIn.size && med < bestMed)) {
                    bestIn = ins; bestMed = med
                }
            }
            if (bestIn.size < 3 || bestIn.size < pairs.size * 0.4) return null

            // Ajuste fino com todas as referências que concordam (mínimos quadrados)
            val mzr = bestIn.map { zr[it] }.average(); val mzi = bestIn.map { zi[it] }.average()
            val mwr = bestIn.map { wr[it] }.average(); val mwi = bestIn.map { wi[it] }.average()
            var numR = 0.0; var numI = 0.0; var den = 0.0
            for (k in bestIn) {
                val dzr = zr[k] - mzr; val dzi = zi[k] - mzi
                val dwr = wr[k] - mwr; val dwi = wi[k] - mwi
                numR += dwr * dzr + dwi * dzi
                numI += dwi * dzr - dwr * dzi
                den += dzr * dzr + dzi * dzi
            }
            if (den == 0.0) return null
            val a = doubleArrayOf(numR / den, numI / den)
            val b = doubleArrayOf(mwr - (a[0] * mzr - a[1] * mzi), mwi - (a[0] * mzi + a[1] * mzr))
            val err = errors(a, b)
            val finalIn = err.indices.filter { err[it] <= INLIER_M }
            val med = finalIn.map { err[it] }.sorted().let { if (it.isEmpty()) Double.MAX_VALUE else it[it.size / 2] }
            if (finalIn.size < 3) return null
            return Georef(lat0, lon0, a[0], a[1], b[0], b[1], finalIn.size, pairs.size, med)
        }
    }
}
