package io.github.brunodalla.rotalivre.nav

import io.github.brunodalla.rotalivre.geo.GeoMath
import io.github.brunodalla.rotalivre.geo.LatLon
import io.github.brunodalla.rotalivre.geo.Maneuver
import io.github.brunodalla.rotalivre.geo.NavRoute

/** O que mostrar e falar a cada posição do GPS. */
data class NavUpdate(
    val maneuver: Maneuver?,          // próxima manobra
    val distanceToManeuverM: Double,
    val remainingM: Double,
    val remainingS: Double,
    val snapped: LatLon,              // sua posição "encaixada" na rua
    val speak: String?,               // frase para falar agora (ou nada)
    val offRoute: Boolean,            // saiu da rota: pedir rota nova
    val arrived: Boolean,             // chegou na parada
    val segIndex: Int = 0,            // trecho do traçado onde você está
)

/**
 * Acompanha a viagem até UMA parada: encaixa o GPS no traçado, descobre a próxima manobra,
 * decide quando falar e percebe quando você saiu da rota ou chegou.
 */
class NavEngine(private val route: NavRoute, private val destination: LatLon) {

    private val cum = DoubleArray(route.shape.size)
    private var lastSeg = 0
    private var offCount = 0
    private val spokenFar = mutableSetOf<Int>()
    private val spokenNear = mutableSetOf<Int>()
    private var spokeStart = false

    init {
        for (i in 1 until route.shape.size) cum[i] = cum[i - 1] + GeoMath.distance(route.shape[i - 1], route.shape[i])
    }

    private val total get() = cum.lastOrNull() ?: 0.0

    fun update(pos: LatLon, accuracyM: Float, speedMps: Float): NavUpdate {
        val shape = route.shape
        if (shape.size < 2) {
            val d = GeoMath.distance(pos, destination)
            return NavUpdate(null, d, d, 0.0, pos, null, offRoute = false, arrived = d < ARRIVE_M)
        }

        // Procura o trecho mais próximo, começando perto do último (não volta muito para trás).
        var bestSeg = lastSeg
        var bestT = 0.0
        var bestD = Double.MAX_VALUE
        val from = maxOf(0, lastSeg - 5)
        for (i in from until shape.size - 1) {
            val (t, d) = GeoMath.project(pos, shape[i], shape[i + 1])
            if (d < bestD) { bestD = d; bestSeg = i; bestT = t }
            if (i > lastSeg + 60 && bestD < 30) break
        }
        lastSeg = bestSeg
        val a = shape[bestSeg]
        val b = shape[bestSeg + 1]
        val along = cum[bestSeg] + (cum[bestSeg + 1] - cum[bestSeg]) * bestT
        val snapped = LatLon(a.lat + (b.lat - a.lat) * bestT, a.lon + (b.lon - a.lon) * bestT)

        // Fora da rota? (3 leituras seguidas longe da linha)
        val limit = OFF_ROUTE_M + accuracyM.coerceAtMost(40f)
        offCount = if (bestD > limit) offCount + 1 else 0
        val offRoute = offCount >= 3

        val remaining = (total - along).coerceAtLeast(0.0)
        val destDist = GeoMath.distance(pos, destination)
        val arrived = destDist < ARRIVE_M || (remaining < ARRIVE_M && destDist < ARRIVE_M * 2)

        // Próxima manobra: a primeira que acontece depois do ponto atual.
        val idx = route.maneuvers.indexOfFirst { it.beginIndex > bestSeg }
        val maneuver = if (idx >= 0) route.maneuvers[idx] else route.maneuvers.lastOrNull()
        val distToMan = if (idx >= 0) (cum[maneuver!!.beginIndex.coerceAtMost(cum.lastIndex)] - along).coerceAtLeast(0.0) else remaining

        val remainingS = if (route.lengthM > 0) route.timeS * (remaining / route.lengthM) else 0.0

        var speak: String? = null
        if (!spokeStart) {
            spokeStart = true
            speak = route.maneuvers.firstOrNull()?.preText
        } else if (idx >= 0 && maneuver != null && !offRoute) {
            val nearAt = NEAR_M + speedMps * 4
            val farAt = if (speedMps > 16) 600.0 else 250.0
            if (distToMan <= nearAt && idx !in spokenNear) {
                spokenNear += idx
                spokenFar += idx
                speak = maneuver.preText
            } else if (distToMan <= farAt && distToMan > nearAt + 60 && idx !in spokenFar) {
                spokenFar += idx
                speak = "Em ${roundDistance(distToMan)}, ${maneuver.alertText.replaceFirstChar { it.lowercase() }}"
            }
        }

        return NavUpdate(maneuver, distToMan, remaining, remainingS, snapped, speak, offRoute, arrived, bestSeg)
    }

    companion object {
        const val ARRIVE_M = 35.0
        const val OFF_ROUTE_M = 40.0
        const val NEAR_M = 40.0

        fun roundDistance(m: Double): String = when {
            m >= 1000 -> String.format(java.util.Locale("pt", "BR"), "%.1f quilômetros", m / 1000)
            m >= 100 -> "${(m / 50).toInt() * 50} metros"
            else -> "${(m / 10).toInt() * 10} metros"
        }

        fun formatDistance(m: Double): String = when {
            m >= 1000 -> String.format(java.util.Locale("pt", "BR"), "%.1f km", m / 1000)
            m >= 100 -> "${(m / 10).toInt() * 10} m"
            else -> "${m.toInt()} m"
        }
    }
}
