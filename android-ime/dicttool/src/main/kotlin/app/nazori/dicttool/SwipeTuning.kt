package app.nazori.dicttool

import app.nazori.engine.EngineData
import app.nazori.engine.KeyLayout
import app.nazori.engine.SwipeWeights

/**
 * Coordinate search for the weights of the swipe decoder over simulated traces.
 * Both layouts count the same, so that the result does not favour one of them.
 */
class SwipeTuning(data: EngineData, count: Int, seed: Long) {
    private val evaluation = SwipeEvaluation(data)
    private val targets = SwipeEvaluation.Kind.entries.filter { it != SwipeEvaluation.Kind.CORPUS }.map { evaluation.targets(it, count, seed) }

    /** keySigma, endSigma, lineSigma, lineWeight, lineCap, lengthSigma, lengthSlack, language */
    private var best = SwipeWeights().let { floatArrayOf(it.keySigma, it.endSigma, it.lineSigma, it.lineWeight, it.lineCap, it.lengthSigma, it.lengthSlack, it.language) }

    private fun weights(v: FloatArray) = SwipeWeights(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7])

    /** Mean of 1 / rank. */
    private fun quality(v: FloatArray): Double {
        var sum = 0.0
        var n = 0
        for (layout in listOf(KeyLayout.SWIPE, KeyLayout.QWERTY)) for (spread in listOf(0.2f, 0.3f)) for (t in targets) {
            for (r in evaluation.score(layout, spread, t, weights(v)).results) { sum += if (r.rank < 99) 1.0 / (r.rank + 1) else 0.0; n++ }
        }
        return sum / n
    }

    fun run(seconds: Int) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        var top = quality(best)
        println("%.4f ".format(top) + best.joinToString(" "))
        var step = 1.35f
        while (step > 1.05f) {
            var better = false
            for (i in best.indices) for (f in listOf(step, 1 / step)) {
                if (System.nanoTime() > end) return
                val v = best.copyOf().also { it[i] *= f }
                val q = quality(v)
                if (q > top) { top = q; best = v; better = true; println("%.4f ".format(q) + v.joinToString(" ")) }
            }
            if (!better) step = 1 + (step - 1) / 2
        }
    }
}
