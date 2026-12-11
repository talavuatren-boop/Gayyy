package com.example.music.fingering

import com.example.music.model.Hand
import com.example.music.model.PlaybackNoteEvent
import com.example.music.model.isBlackMidiKey
import kotlin.math.abs

/**
 * Ergonomic piano fingering analyzer assigning fingers 1 (thumb) through 5 (pinky)
 * for Right Hand and Left Hand note events based on pitch contour, chord spread,
 * and black-key thumb avoidance.
 */
object FingeringAnalyzer {

    fun assignFingers(events: List<PlaybackNoteEvent>): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        assignForHand(events.filter { it.hand == Hand.RIGHT }, Hand.RIGHT, result)
        assignForHand(events.filter { it.hand == Hand.LEFT }, Hand.LEFT, result)
        return result
    }

    private fun assignForHand(
        handEvents: List<PlaybackNoteEvent>,
        hand: Hand,
        out: MutableMap<String, Int>
    ) {
        if (handEvents.isEmpty()) return
        val groups = handEvents
            .groupBy { (it.startBeatGlobal * 16).toInt() }
            .toSortedMap()

        var handCenterMidi = if (hand == Hand.RIGHT) 67 else 48
        var prevPitch = handCenterMidi
        var prevFinger = if (hand == Hand.RIGHT) 1 else 5

        for ((_, chord) in groups) {
            val sorted = chord.sortedBy { it.midiNumber }
            if (sorted.size == 1) {
                val ev = sorted.first()
                if (ev.finger != null) {
                    out[ev.noteId] = ev.finger
                    prevPitch = ev.midiNumber
                    prevFinger = ev.finger
                    continue
                }
                val interval = ev.midiNumber - prevPitch
                var candidate = if (hand == Hand.RIGHT) {
                    when {
                        interval == 0 -> prevFinger
                        interval in 1..2 -> (prevFinger + 1).coerceAtMost(5)
                        interval in 3..5 -> (prevFinger + 2).coerceAtMost(5)
                        interval >= 6 -> 5
                        interval in -2..-1 -> (prevFinger - 1).coerceAtLeast(1)
                        interval in -5..-3 -> (prevFinger - 2).coerceAtLeast(1)
                        else -> 1
                    }
                } else {
                    when {
                        interval == 0 -> prevFinger
                        interval in 1..2 -> (prevFinger - 1).coerceAtLeast(1)
                        interval in 3..5 -> (prevFinger - 2).coerceAtLeast(1)
                        interval >= 6 -> 1
                        interval in -2..-1 -> (prevFinger + 1).coerceAtMost(5)
                        interval in -5..-3 -> (prevFinger + 2).coerceAtMost(5)
                        else -> 5
                    }
                }
                // Prefer avoiding thumb on black keys in single-note passages
                if (candidate == 1 && isBlackMidiKey(ev.midiNumber)) {
                    candidate = 2
                }
                out[ev.noteId] = candidate
                prevPitch = ev.midiNumber
                prevFinger = candidate
                handCenterMidi = (handCenterMidi * 3 + ev.midiNumber) / 4
            } else {
                // Multi-note chord: spread across 1..5
                val lowest = sorted.first().midiNumber
                val highest = sorted.last().midiNumber
                val span = (highest - lowest).coerceAtLeast(1)
                sorted.forEachIndexed { idx, ev ->
                    if (ev.finger != null) {
                        out[ev.noteId] = ev.finger
                    } else {
                        val norm = (ev.midiNumber - lowest).toFloat() / span.toFloat()
                        val finger = if (hand == Hand.RIGHT) {
                            when {
                                idx == 0 -> 1
                                idx == sorted.lastIndex -> if (span >= 9) 5 else 4.coerceAtLeast(1 + sorted.size - 1).coerceAtMost(5)
                                else -> (1 + (norm * 4).toInt()).coerceIn(2, 4)
                            }
                        } else {
                            when {
                                idx == 0 -> 5
                                idx == sorted.lastIndex -> 1
                                else -> (5 - (norm * 4).toInt()).coerceIn(2, 4)
                            }
                        }
                        out[ev.noteId] = finger
                    }
                }
                val anchor = if (hand == Hand.RIGHT) sorted.last() else sorted.first()
                prevPitch = anchor.midiNumber
                prevFinger = out[anchor.noteId] ?: 3
                handCenterMidi = (lowest + highest) / 2
            }
        }
    }
}
