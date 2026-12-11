package com.example.ui.piano

import com.example.music.model.isBlackMidiKey

enum class KeyboardRangePreset(val label: String, val minMidi: Int, val maxMidi: Int) {
    FULL_88("88 Keys", 21, 108),
    CENTER_61("61 Keys", 36, 96),
    COMPACT_49("49 Keys", 36, 84),
    PRACTICE_37("37 Keys", 48, 84)
}

data class KeyRect(
    val midi: Int,
    val isBlack: Boolean,
    val xFraction: Float,
    val widthFraction: Float
)

object PianoKeyboardGeometry {

    fun buildKeys(minMidi: Int, maxMidi: Int): List<KeyRect> {
        val whiteMidis = (minMidi..maxMidi).filter { !isBlackMidiKey(it) }
        val whiteCount = whiteMidis.size.coerceAtLeast(1)
        val whiteWidth = 1f / whiteCount
        val blackWidth = whiteWidth * 0.62f

        val whiteIndexByMidi = mutableMapOf<Int, Int>()
        whiteMidis.forEachIndexed { idx, midi -> whiteIndexByMidi[midi] = idx }

        val rects = mutableListOf<KeyRect>()
        for (midi in minMidi..maxMidi) {
            if (!isBlackMidiKey(midi)) {
                val wIdx = whiteIndexByMidi[midi] ?: continue
                rects.add(
                    KeyRect(
                        midi = midi,
                        isBlack = false,
                        xFraction = wIdx * whiteWidth,
                        widthFraction = whiteWidth
                    )
                )
            } else {
                // Anchor black key relative to preceding white key
                val leftWhiteIdx = whiteIndexByMidi[midi - 1]
                val xFrac = if (leftWhiteIdx != null) {
                    (leftWhiteIdx + 1) * whiteWidth - blackWidth * 0.5f
                } else {
                    0f
                }
                rects.add(
                    KeyRect(
                        midi = midi,
                        isBlack = true,
                        xFraction = xFrac.coerceIn(0f, 1f - blackWidth),
                        widthFraction = blackWidth
                    )
                )
            }
        }
        return rects
    }

    fun findKeyAtPosition(
        keys: List<KeyRect>,
        xPx: Float,
        yPx: Float,
        totalWidthPx: Float,
        totalHeightPx: Float
    ): Int? {
        if (totalWidthPx <= 0f || totalHeightPx <= 0f) return null
        val xFrac = xPx / totalWidthPx
        val yFrac = yPx / totalHeightPx
        // Check black keys first when in upper 62% of keyboard
        if (yFrac <= 0.64f) {
            val blackHit = keys.firstOrNull {
                it.isBlack && xFrac >= it.xFraction && xFrac <= (it.xFraction + it.widthFraction)
            }
            if (blackHit != null) return blackHit.midi
        }
        return keys.firstOrNull {
            !it.isBlack && xFrac >= it.xFraction && xFrac <= (it.xFraction + it.widthFraction)
        }?.midi
    }
}
