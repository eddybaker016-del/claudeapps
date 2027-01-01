package com.example.cleaner

/**
 * Finds photos where nothing is sharp. The picture is cut in tiles; one sharp tile is enough to call the photo sharp,
 * so a portrait with a soft background is not flagged.
 */
object Blur {
    /** Compares fine detail with overall contrast in the sharpest tile. [gray] holds brightness 0..255, row by row. */
    fun score(gray: IntArray, w: Int, h: Int): Double {
        val n = 5
        var best = -1.0
        for (ty in 0 until n) for (tx in 0 until n) {
            val x0 = maxOf(1, w * tx / n); val x1 = minOf(w - 1, w * (tx + 1) / n)
            val y0 = maxOf(1, h * ty / n); val y1 = minOf(h - 1, h * (ty + 1) / n)
            var sum = 0.0; var sq = 0.0; var lap = 0.0; var c = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * w + x; val v = gray[i]
                sum += v; sq += v.toDouble() * v; c++
                val l = (4 * v - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]).toDouble()
                lap += l * l
            }
            if (c == 0) continue
            val variance = sq / c - (sum / c) * (sum / c)
            if (variance < 60) continue // flat: a wall, the sky, the dark. Says nothing about focus.
            best = maxOf(best, lap / c / variance)
        }
        return best
    }

    /** A 64 bit fingerprint: for 9 by 8 blocks, is each one brighter than the next. 0 when the picture is too plain. */
    fun print(gray: IntArray, w: Int, h: Int): Long {
        val b = DoubleArray(72)
        for (y in 0 until 8) for (x in 0 until 9) {
            var sum = 0L; var c = 0
            for (yy in h * y / 8 until h * (y + 1) / 8) for (xx in w * x / 9 until w * (x + 1) / 9) { sum += gray[yy * w + xx]; c++ }
            b[y * 9 + x] = sum.toDouble() / maxOf(1, c)
        }
        val mean = b.average()
        if (b.sumOf { (it - mean) * (it - mean) } / 72 < 100) return 0
        var bits = 0L
        for (y in 0 until 8) for (x in 0 until 8) bits = bits shl 1 or if (b[y * 9 + x] > b[y * 9 + x + 1]) 1L else 0L
        return bits
    }

    /** -1 (nothing but flat areas) is not called blurry. */
    fun isBlurry(score: Double) = score >= 0 && score < LIMIT

    /**
     * Measured on 15 ordinary sample photos at [SIDE]: sharp ones score 0.2 or more, clearly blurred ones mostly under
     * 0.035. Slightly soft photos fall in between and are left alone on purpose.
     */
    const val LIMIT = 0.035
    /** Photos are shrunk to about this many pixels on the long side first. */
    const val SIDE = 640
}
