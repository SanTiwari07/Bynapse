package com.bynapse.core

/** What the camera found. */
sealed interface Look {
    class Text(val scene: SceneText) : Look

    /** No readable text, with the likely reason, so the assistant never guesses at a bad picture. */
    class Nothing(val tooDark: Boolean, val blurry: Boolean) : Look

    companion object {
        private const val DARK = 35.0
        private const val BLURRY = 60.0

        /** [luma] is brightness from 0 to 255, row by row. */
        fun nothing(luma: IntArray, width: Int): Nothing {
            val height = luma.size / width
            val brightness = luma.average()
            var sum = 0.0
            var squares = 0.0
            var count = 0
            for (y in 1 until height - 1) for (x in 1 until width - 1) {
                val i = y * width + x
                val edge = (4 * luma[i] - luma[i - 1] - luma[i + 1] - luma[i - width] - luma[i + width]).toDouble()
                sum += edge
                squares += edge * edge
                count++
            }
            val sharpness = if (count == 0) 0.0 else squares / count - (sum / count) * (sum / count)
            return Nothing(tooDark = brightness < DARK, blurry = sharpness < BLURRY)
        }
    }
}
