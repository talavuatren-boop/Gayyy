package com.example.audio

import com.example.music.fingering.FingeringAnalyzer
import com.example.music.model.Hand
import com.example.music.model.PedalEvent
import com.example.music.model.PlaybackNoteEvent
import com.example.music.model.ScoreDocument
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

enum class HandPlaybackMode(val label: String) {
    BOTH("Both Hands"),
    RIGHT_ONLY("Right Hand"),
    LEFT_ONLY("Left Hand")
}

data class PlaybackState(
    val scoreId: String? = null,
    val isPlaying: Boolean = false,
    val currentBeat: Double = 0.0,
    val totalBeats: Double = 4.0,
    val currentMeasureIndex: Int = 0,
    val measureCount: Int = 1,
    val baseBpm: Int = 100,
    val bpmOverride: Int? = null,
    val speedMultiplier: Float = 1.0f,
    val handMode: HandPlaybackMode = HandPlaybackMode.BOTH,
    val loopEnabled: Boolean = false,
    val loopStartMeasure: Int = 0,
    val loopEndMeasure: Int = 0,
    val metronomeEnabled: Boolean = false,
    val sustainPedal: Boolean = false,
    val transposeSemitones: Int = 0,
    val octaveShift: Int = 0,
    val volume: Float = 0.92f,
    val pianoTone: Float = 0.0f,
    val reverbAmount: Float = 0.20f,
    val stereoWidth: Float = 0.0f,
    val velocitySensitivity: Float = 1.0f,
    val maxPolyphony: Int = 128,
    val pitchBendSemitones: Float = 0.0f,
    val waterfallSpeed: Float = 1.0f,
    val activeNoteIds: Set<String> = emptySet(),
    val activeMidiHands: Map<Int, Hand> = emptyMap(),
    val manualMidiKeys: Set<Int> = emptySet(),
    val activeFingers: Map<String, Int> = emptyMap()
) {
    val effectiveBpm: Int
        get() = ((bpmOverride ?: baseBpm) * speedMultiplier).toInt().coerceIn(15, 320)
}

/**
 * Single synchronized playback clock driving Score Studio cursor,
 * Waterfall Piano Player, Virtual Hands, hardware MIDI input, and PianoAudioEngine.
 */
class PlaybackEngine(
    private val audioEngine: PianoAudioEngine,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var currentScore: ScoreDocument? = null
    private var events: List<PlaybackNoteEvent> = emptyList()
    private var pedalEvents: List<PedalEvent> = emptyList()
    private var manualSustainDown = false
    private var scoreSustainDown = false
    private val soundingScoreVoices = ConcurrentHashMap<String, Int>() // noteId -> transposed midi
    private var tickerJob: Job? = null
    private var lastMetronomeBeatSlot: Int = -1

    fun loadScore(score: ScoreDocument) {
        stop()
        currentScore = score
        events = score.playbackEvents
        pedalEvents = score.pedalEvents
        scoreSustainDown = false
        val fingerMap = FingeringAnalyzer.assignFingers(events)
        val total = score.totalBeats
        val mCount = score.measures.size.coerceAtLeast(1)
        _state.update {
            it.copy(
                scoreId = score.id,
                currentBeat = 0.0,
                totalBeats = total,
                currentMeasureIndex = 0,
                measureCount = mCount,
                baseBpm = score.tempoBpm,
                bpmOverride = null,
                loopStartMeasure = 0,
                loopEndMeasure = (mCount - 1).coerceAtLeast(0),
                sustainPedal = manualSustainDown,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap(),
                activeFingers = fingerMap
            )
        }
        audioEngine.setSustainPedal(manualSustainDown)
    }

    fun ensureAudioActive() {
        audioEngine.ensureActive()
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else play()
    }

    fun play() {
        val score = currentScore ?: return
        if (_state.value.isPlaying) return
        if (_state.value.currentBeat >= score.totalBeats - 0.02) {
            seekToBeat(0.0)
        }
        audioEngine.start()
        audioEngine.ensureActive()
        applyAllAudioSettings()
        lastMetronomeBeatSlot = floor(_state.value.currentBeat).toInt() - 1
        _state.update { it.copy(isPlaying = true) }

        tickerJob?.cancel()
        tickerJob = scope.launch(Dispatchers.Default) {
            var lastNs = System.nanoTime()
            while (isActive && _state.value.isPlaying) {
                delay(16L)
                val nowNs = System.nanoTime()
                val dtSec = ((nowNs - lastNs) / 1_000_000_000.0).coerceIn(0.0, 0.08)
                lastNs = nowNs
                advanceFrame(dtSec)
            }
        }
    }

    fun pause() {
        tickerJob?.cancel()
        tickerJob = null
        releaseAllScoreVoices()
        scoreSustainDown = false
        val effectiveSustain = manualSustainDown
        audioEngine.setSustainPedal(effectiveSustain)
        _state.update {
            it.copy(
                isPlaying = false,
                sustainPedal = effectiveSustain,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap()
            )
        }
    }

    fun stop() {
        pause()
        seekToBeat(0.0)
    }

    fun rewind() {
        val wasPlaying = _state.value.isPlaying
        releaseAllScoreVoices()
        val targetBeat = if (_state.value.loopEnabled) {
            measureStartBeat(_state.value.loopStartMeasure)
        } else 0.0
        scoreSustainDown = computeScoreSustainAtBeat(targetBeat)
        val effSustain = manualSustainDown || scoreSustainDown
        audioEngine.setSustainPedal(effSustain)
        _state.update {
            it.copy(
                currentBeat = targetBeat,
                currentMeasureIndex = currentScore?.measureIndexAtBeat(targetBeat) ?: 0,
                sustainPedal = effSustain,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap()
            )
        }
        lastMetronomeBeatSlot = floor(targetBeat).toInt() - 1
        if (wasPlaying) syncNotesAtBeat(targetBeat)
    }

    fun seekToBeat(beat: Double) {
        val total = currentScore?.totalBeats ?: 4.0
        val clamped = beat.coerceIn(0.0, total)
        releaseAllScoreVoices()
        lastMetronomeBeatSlot = floor(clamped).toInt() - 1
        val mIdx = currentScore?.measureIndexAtBeat(clamped) ?: 0
        scoreSustainDown = if (_state.value.isPlaying) computeScoreSustainAtBeat(clamped) else false
        val effSustain = manualSustainDown || scoreSustainDown
        audioEngine.setSustainPedal(effSustain)
        _state.update {
            it.copy(
                currentBeat = clamped,
                currentMeasureIndex = mIdx,
                sustainPedal = effSustain,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap()
            )
        }
        if (_state.value.isPlaying) {
            syncNotesAtBeat(clamped)
        } else {
            updateVisualHighlightsOnly(clamped)
        }
    }

    fun seekToMeasure(measureIndex: Int) {
        seekToBeat(measureStartBeat(measureIndex))
    }

    fun setSpeed(multiplier: Float) {
        _state.update { it.copy(speedMultiplier = multiplier.coerceIn(0.25f, 1.5f)) }
    }

    fun setBpmOverride(bpm: Int?) {
        _state.update { it.copy(bpmOverride = bpm?.coerceIn(30, 260)) }
    }

    fun setHandMode(mode: HandPlaybackMode) {
        releaseAllScoreVoices()
        _state.update { it.copy(handMode = mode) }
        if (_state.value.isPlaying) syncNotesAtBeat(_state.value.currentBeat)
    }

    fun setLoop(
        enabled: Boolean,
        startMeasure: Int = _state.value.loopStartMeasure,
        endMeasure: Int = _state.value.loopEndMeasure
    ) {
        val maxIdx = (_state.value.measureCount - 1).coerceAtLeast(0)
        val s = startMeasure.coerceIn(0, maxIdx)
        val e = endMeasure.coerceIn(s, maxIdx)
        _state.update { it.copy(loopEnabled = enabled, loopStartMeasure = s, loopEndMeasure = e) }
    }

    fun setMetronomeEnabled(enabled: Boolean) {
        _state.update { it.copy(metronomeEnabled = enabled) }
    }

    fun setSustainPedal(down: Boolean) {
        manualSustainDown = down
        val effective = manualSustainDown || scoreSustainDown
        audioEngine.setSustainPedal(effective)
        _state.update { it.copy(sustainPedal = effective) }
    }

    fun setTranspose(semitones: Int) {
        releaseAllScoreVoices()
        _state.update { it.copy(transposeSemitones = semitones.coerceIn(-12, 12)) }
    }

    fun setOctaveShift(octaves: Int) {
        releaseAllScoreVoices()
        _state.update { it.copy(octaveShift = octaves.coerceIn(-2, 2)) }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        audioEngine.setVolume(clamped)
        _state.update { it.copy(volume = clamped) }
    }

    fun setPianoTone(tone: Float) {
        val clamped = tone.coerceIn(-1f, 1f)
        audioEngine.setPianoTone(clamped)
        _state.update { it.copy(pianoTone = clamped) }
    }

    fun setReverbAmount(amount: Float) {
        val clamped = amount.coerceIn(0f, 1f)
        audioEngine.setReverbAmount(clamped)
        _state.update { it.copy(reverbAmount = clamped) }
    }

    fun setStereoWidth(width: Float) {
        val clamped = width.coerceIn(0f, 1f)
        audioEngine.setStereoWidth(clamped)
        _state.update { it.copy(stereoWidth = clamped) }
    }

    fun setVelocitySensitivity(sensitivity: Float) {
        val clamped = sensitivity.coerceIn(0.5f, 1.5f)
        audioEngine.setVelocitySensitivity(clamped)
        _state.update { it.copy(velocitySensitivity = clamped) }
    }

    fun setMaxPolyphony(voicesCount: Int) {
        val clamped = voicesCount.coerceIn(32, PianoAudioEngine.HARD_MAX_VOICES)
        audioEngine.setMaxPolyphony(clamped)
        _state.update { it.copy(maxPolyphony = clamped) }
    }

    fun setPitchBend(semitones: Float) {
        val clamped = semitones.coerceIn(-2f, 2f)
        audioEngine.setPitchBend(clamped)
        _state.update { it.copy(pitchBendSemitones = clamped) }
    }

    fun setWaterfallSpeed(speed: Float) {
        _state.update { it.copy(waterfallSpeed = speed.coerceIn(0.5f, 2.0f)) }
    }

    fun triggerManualKeyDown(midi: Int, velocity: Int = 94) {
        val clamped = midi.coerceIn(21, 108)
        audioEngine.start()
        audioEngine.ensureActive()
        applyAllAudioSettings()
        audioEngine.noteOn("manual_$clamped", clamped, velocity = velocity.coerceIn(1, 127))
        _state.update { it.copy(manualMidiKeys = it.manualMidiKeys + clamped) }
    }

    fun triggerManualKeyUp(midi: Int) {
        val clamped = midi.coerceIn(21, 108)
        audioEngine.noteOff("manual_$clamped")
        _state.update { it.copy(manualMidiKeys = it.manualMidiKeys - clamped) }
    }

    fun triggerMidiNoteOn(midi: Int, velocity: Int) {
        val clamped = midi.coerceIn(21, 108)
        audioEngine.start()
        audioEngine.ensureActive()
        applyAllAudioSettings()
        audioEngine.noteOn("midi_$clamped", clamped, velocity = velocity.coerceIn(1, 127))
        _state.update { it.copy(manualMidiKeys = it.manualMidiKeys + clamped) }
    }

    fun triggerMidiNoteOff(midi: Int) {
        val clamped = midi.coerceIn(21, 108)
        audioEngine.noteOff("midi_$clamped")
        _state.update { it.copy(manualMidiKeys = it.manualMidiKeys - clamped) }
    }

    fun releaseAllExternalMidiNotes() {
        for (m in 21..108) {
            audioEngine.noteOff("midi_$m")
            audioEngine.noteOff("manual_$m")
        }
        _state.update { it.copy(manualMidiKeys = emptySet()) }
    }

    private fun applyAllAudioSettings() {
        val st = _state.value
        audioEngine.setVolume(st.volume)
        audioEngine.setPianoTone(st.pianoTone)
        audioEngine.setReverbAmount(st.reverbAmount)
        audioEngine.setStereoWidth(st.stereoWidth)
        audioEngine.setVelocitySensitivity(st.velocitySensitivity)
        audioEngine.setMaxPolyphony(st.maxPolyphony)
        audioEngine.setPitchBend(st.pitchBendSemitones)
        audioEngine.setSustainPedal(manualSustainDown || scoreSustainDown)
    }

    private fun computeScoreSustainAtBeat(beat: Double): Boolean {
        if (pedalEvents.isEmpty()) return false
        return pedalEvents.lastOrNull { it.beatGlobal <= beat + 1e-6 }?.isDown ?: false
    }

    private fun advanceFrame(dtSec: Double) {
        val score = currentScore ?: return
        val st = _state.value
        val activeBpm = (st.bpmOverride ?: score.effectiveTempoAtBeat(st.currentBeat)) * st.speedMultiplier
        val beatsPerSec = activeBpm / 60.0
        var nextBeat = st.currentBeat + beatsPerSec * dtSec

        // Check loop bounds
        if (st.loopEnabled) {
            val loopStartBeat = measureStartBeat(st.loopStartMeasure)
            val loopEndBeat = measureEndBeat(st.loopEndMeasure)
            if (nextBeat >= loopEndBeat) {
                releaseAllScoreVoices()
                nextBeat = loopStartBeat + (nextBeat - loopEndBeat).coerceIn(0.0, 0.25)
                lastMetronomeBeatSlot = floor(nextBeat).toInt() - 1
            }
        } else if (nextBeat >= score.totalBeats) {
            releaseAllScoreVoices()
            scoreSustainDown = false
            audioEngine.setSustainPedal(manualSustainDown)
            _state.update {
                it.copy(
                    isPlaying = false,
                    currentBeat = score.totalBeats,
                    currentMeasureIndex = (score.measures.size - 1).coerceAtLeast(0),
                    sustainPedal = manualSustainDown,
                    activeNoteIds = emptySet(),
                    activeMidiHands = emptyMap()
                )
            }
            tickerJob?.cancel()
            return
        }

        // Metronome click on integer beat crossings
        if (st.metronomeEnabled) {
            val beatSlot = floor(nextBeat).toInt()
            if (beatSlot > lastMetronomeBeatSlot) {
                lastMetronomeBeatSlot = beatSlot
                val mIdx = score.measureIndexAtBeat(nextBeat)
                val tl = score.measureTimelines.getOrNull(mIdx)
                val beatInMeasure = if (tl != null) floor(nextBeat - tl.startBeatGlobal).toInt() else 0
                audioEngine.playMetronomeClick(accent = beatInMeasure == 0)
            }
        }

        syncNotesAtBeat(nextBeat)
    }

    private fun syncNotesAtBeat(beat: Double) {
        val score = currentScore ?: return
        val st = _state.value
        val pitchOffset = st.transposeSemitones + st.octaveShift * 12

        // Update score CC64 damper pedal before triggering new/ended notes on this beat
        val nextScoreSustain = computeScoreSustainAtBeat(beat)
        if (nextScoreSustain != scoreSustainDown) {
            scoreSustainDown = nextScoreSustain
            audioEngine.setSustainPedal(manualSustainDown || scoreSustainDown)
        }
        val effSustain = manualSustainDown || scoreSustainDown

        val shouldSoundIds = mutableSetOf<String>()
        val midiHands = mutableMapOf<Int, Hand>()
        val activeEvents = mutableListOf<PlaybackNoteEvent>()

        for (ev in events) {
            if (ev.startBeatGlobal > beat) break
            if (ev.startBeatGlobal + ev.durationBeats > beat) {
                val allowed = when (st.handMode) {
                    HandPlaybackMode.BOTH -> true
                    HandPlaybackMode.RIGHT_ONLY -> ev.hand == Hand.RIGHT
                    HandPlaybackMode.LEFT_ONLY -> ev.hand == Hand.LEFT
                }
                if (allowed) {
                    shouldSoundIds.add(ev.noteId)
                    activeEvents.add(ev)
                    val transposed = (ev.midiNumber + pitchOffset).coerceIn(21, 108)
                    midiHands[transposed] = ev.hand
                }
            }
        }

        // Stop voices that ended
        val endedIds = soundingScoreVoices.keys.filter { it !in shouldSoundIds }
        for (id in endedIds) {
            audioEngine.noteOff("score_$id")
            soundingScoreVoices.remove(id)
        }

        // Start newly active voices
        for (ev in activeEvents) {
            if (!soundingScoreVoices.containsKey(ev.noteId)) {
                val transposed = (ev.midiNumber + pitchOffset).coerceIn(21, 108)
                soundingScoreVoices[ev.noteId] = transposed
                audioEngine.noteOn("score_${ev.noteId}", transposed, ev.velocity)
            }
        }

        val mIdx = score.measureIndexAtBeat(beat)
        _state.update {
            it.copy(
                currentBeat = beat,
                currentMeasureIndex = mIdx,
                sustainPedal = effSustain,
                activeNoteIds = shouldSoundIds,
                activeMidiHands = midiHands
            )
        }
    }

    private fun updateVisualHighlightsOnly(beat: Double) {
        val st = _state.value
        val pitchOffset = st.transposeSemitones + st.octaveShift * 12
        val ids = mutableSetOf<String>()
        val midiHands = mutableMapOf<Int, Hand>()
        for (ev in events) {
            if (ev.startBeatGlobal <= beat && ev.startBeatGlobal + ev.durationBeats > beat) {
                val allowed = when (st.handMode) {
                    HandPlaybackMode.BOTH -> true
                    HandPlaybackMode.RIGHT_ONLY -> ev.hand == Hand.RIGHT
                    HandPlaybackMode.LEFT_ONLY -> ev.hand == Hand.LEFT
                }
                if (allowed) {
                    ids.add(ev.noteId)
                    midiHands[(ev.midiNumber + pitchOffset).coerceIn(21, 108)] = ev.hand
                }
            }
        }
        _state.update { it.copy(activeNoteIds = ids, activeMidiHands = midiHands) }
    }

    private fun releaseAllScoreVoices() {
        soundingScoreVoices.keys.forEach { id ->
            audioEngine.noteOff("score_$id")
        }
        soundingScoreVoices.clear()
    }

    private fun measureStartBeat(measureIndex: Int): Double {
        val tls = currentScore?.measureTimelines ?: return 0.0
        return tls.getOrNull(measureIndex.coerceIn(0, (tls.size - 1).coerceAtLeast(0)))?.startBeatGlobal ?: 0.0
    }

    private fun measureEndBeat(measureIndex: Int): Double {
        val tls = currentScore?.measureTimelines ?: return 4.0
        val tl = tls.getOrNull(measureIndex.coerceIn(0, (tls.size - 1).coerceAtLeast(0))) ?: return 4.0
        return tl.startBeatGlobal + tl.durationBeats
    }

    fun release() {
        pause()
        audioEngine.stopEngine()
    }
}
