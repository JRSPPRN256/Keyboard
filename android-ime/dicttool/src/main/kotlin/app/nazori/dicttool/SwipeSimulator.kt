package app.nazori.dicttool

import app.nazori.engine.KeyGeometry
import java.util.Random
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Draws a trace the way a finger might: it aims near each key, cuts corners, and slows down at turns.
 * This is a model, not recorded data, so results only compare settings with each other.
 */
class SwipeSimulator(private val keys: KeyGeometry, private val spread: Float, seed: Long) {
    class Trace(val x: FloatArray, val y: FloatArray)

    private val random = Random(seed)

    fun draw(letters: String): Trace {
        val u = keys.unit
        val vx = FloatArray(letters.length) { keys.x[letters[it] - 'a'] + (random.nextGaussian() * spread * u).toFloat() }
        val vy = FloatArray(letters.length) { keys.y[letters[it] - 'a'] + (random.nextGaussian() * spread * u).toFloat() }
        // Positions every 8 ms. Each stroke starts and ends slowly.
        val px = ArrayList<Float>()
        val py = ArrayList<Float>()
        px.add(vx[0]); py.add(vy[0])
        for (i in 1 until letters.length) {
            val length = hypot(vx[i] - vx[i - 1], vy[i] - vy[i - 1]) / u
            val steps = (8 + length * 9).toInt()
            for (s in 1..steps) {
                val t = s / steps.toFloat()
                val e = 0.5f * t + 0.5f * t * t * (3 - 2 * t)
                px.add(vx[i - 1] + (vx[i] - vx[i - 1]) * e)
                py.add(vy[i - 1] + (vy[i] - vy[i - 1]) * e)
            }
        }
        return Trace(smooth(px, u), smooth(py, u))
    }

    private fun smooth(v: List<Float>, unit: Float): FloatArray = FloatArray(v.size) { i ->
        var sum = 0.0
        var weight = 0.0
        for (d in -REACH..REACH) {
            val w = exp(-d * d / (2.0 * SIGMA * SIGMA))
            sum += w * v[(i + d).coerceIn(0, v.size - 1)]
            weight += w
        }
        (sum / weight + random.nextGaussian() * JITTER * unit).toFloat()
    }

    private companion object {
        const val SIGMA = 4.0
        const val REACH = 10
        const val JITTER = 0.02
    }
}
