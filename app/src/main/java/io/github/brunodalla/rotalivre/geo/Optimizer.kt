package io.github.brunodalla.rotalivre.geo

/**
 * Acha uma boa ordem de visita (problema do caixeiro-viajante, caminho aberto).
 * O ponto 0 é onde você está; a rota termina na última entrega, sem voltar.
 *
 * 1) começa pelo vizinho mais próximo; 2) melhora com 2-opt (desfaz cruzamentos);
 * 3) melhora com or-opt (muda trechos de 1 a 3 paradas de lugar). Para 60 paradas leva milissegundos.
 */
object Optimizer {

    /** Estimativa quando não há matriz de ruas: linha reta × 1,4, a 30 km/h. */
    fun straightLineTime(a: LatLon, b: LatLon): Double = GeoMath.distance(a, b) * 1.4 / (30_000.0 / 3600)

    fun straightLineMatrix(points: List<LatLon>): Array<DoubleArray> =
        Array(points.size) { i -> DoubleArray(points.size) { j -> if (i == j) 0.0 else straightLineTime(points[i], points[j]) } }

    /** Devolve a ordem das paradas (índices 1..n-1 da matriz), sem o ponto de partida. */
    fun solve(m: Array<DoubleArray>): List<Int> {
        val n = m.size
        if (n <= 1) return emptyList()
        if (n == 2) return listOf(1)

        // Vizinho mais próximo
        val visited = BooleanArray(n).also { it[0] = true }
        val path = IntArray(n).also { it[0] = 0 }
        for (k in 1 until n) {
            val last = path[k - 1]
            var best = -1
            var bestT = Double.MAX_VALUE
            for (j in 1 until n) if (!visited[j] && m[last][j] < bestT) { bestT = m[last][j]; best = j }
            path[k] = best
            visited[best] = true
        }

        var tour = path.toMutableList()
        var improved = true
        var rounds = 0
        while (improved && rounds < 50) {
            improved = false
            rounds++
            // 2-opt: inverte o trecho i..j
            for (i in 1 until n - 1) {
                for (j in i + 1 until n) {
                    val candidate = tour.toMutableList()
                    candidate.subList(i, j + 1).reverse()
                    if (cost(candidate, m) + 1e-6 < cost(tour, m)) {
                        tour = candidate
                        improved = true
                    }
                }
            }
            // or-opt: move um trecho de 1 a 3 paradas para outra posição
            for (segLen in 1..3) {
                var i = 1
                while (i + segLen <= n) {
                    val seg = tour.subList(i, i + segLen).toList()
                    val rest = tour.toMutableList().also { repeat(segLen) { _ -> it.removeAt(i) } }
                    var bestTour: MutableList<Int>? = null
                    var bestCost = cost(tour, m)
                    for (pos in 1..rest.size) {
                        if (pos == i) continue
                        val cand = rest.toMutableList().also { it.addAll(pos, seg) }
                        val c = cost(cand, m)
                        if (c + 1e-6 < bestCost) { bestCost = c; bestTour = cand }
                    }
                    if (bestTour != null) { tour = bestTour; improved = true }
                    i++
                }
            }
        }
        return tour.drop(1)
    }

    fun cost(tour: List<Int>, m: Array<DoubleArray>): Double {
        var c = 0.0
        for (k in 1 until tour.size) c += m[tour[k - 1]][tour[k]]
        return c
    }
}
