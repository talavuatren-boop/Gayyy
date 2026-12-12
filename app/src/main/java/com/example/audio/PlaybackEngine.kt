package com.example.audio

import com.example.music.fingering.FingeringAnalyzer
import com.example.music.model.Hand
import com.example.music.model.PedalEvent
import com.example.music.model.PedalType
import com.example.music.model.PlaybackNoteEvent
import com.example.music.model.ScoreDocument
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

enum class HandPlaybackMode(val label: String) {
    BOTH("Both Hands"),
    RIGHT_ONLY("Right Hand"),
    LEFT_ONLY("Left Hand")
}

data class PlaybackState(
    val scoreId: String? = null,
    val isPlaying: Boolean = false,
    val currentBeat: Double = 0.0,
    val beatUpdatedAtNs: Long = 0L,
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
    val sostenutoPedal: Boolean = false,
    val softPedal: Boolean = false,
    val fullPedalPiece: Boolean = false,
    val transposeSemitones: Int = 0,
    val octaveShift: Int = 0,
    val volume: Float = 0.92f,
    val pianoTone: Float = -0.10f,
    val reverbAmount: Float = 0.18f,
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
 * Single zero-drift monotonic clock driving Score Studio cursor, Waterfall Piano Player,
 * Virtual Hands kinematics, hardware MIDI input, metronome beat grid, and PianoAudioEngine.
 *
 * Visualizers read [interpolatedBeat] lock-free inside `withFrameNanos` while StateFlow emissions
 * fire only on discrete musical events (or ~8Hz for transport sliders) to keep UI at 60–120fps.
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
    private var manualSostenutoDown = false
    private var scoreSostenutoDown = false
    private var manualSoftDown = false
    private var scoreSoftDown = false
    private var fullPedalLocked = false

    private val soundingScoreVoices = ConcurrentHashMap<String, Int>()
    private var tickerJob: Job? = null
    private var lastMetronomeTickSlot: Int = -1
    private var lastUiBeatEmitNs: Long = 0L

    // Lock-free monotonic clock anchor for VSync 60-120fps queries without recomposition
    @Volatile private var anchorBeat: Double = 0.0
    @Volatile private var anchorNs: Long = 0L
    @Volatile private var anchorBeatsPerSec: Double = 100.0 / 60.0
    @Volatile private var anchorTotalBeats: Double = 4.0
    @Volatile private var clockRunning: Boolean = false
    @Volatile private var activeBaseTempoAtAnchor: Int = 100

    fun interpolatedBeat(nowNs: Long = System.nanoTime()): Double {
        if (!clockRunning) return anchorBeat
        val dtSec = ((nowNs - anchorNs) / 1_000_000_000.0).coerceAtLeast(0.0)
        return (anchorBeat + anchorBeatsPerSec * dtSec).coerceIn(0.0, anchorTotalBeats)
    }

    private fun stampAnchor(beat: Double, nowNs: Long = System.nanoTime(), running: Boolean = clockRunning) {
        val score = currentScore
        val st = _state.value
        val scoreTempo = score?.effectiveTempoAtBeat(beat) ?: st.baseBpm
        activeBaseTempoAtAnchor = st.bpmOverride ?: scoreTempo
        val effBpm = (activeBaseTempoAtAnchor * st.speedMultiplier).toDouble().coerceIn(15.0, 320.0)
        anchorBeat = beat.coerceIn(0.0, anchorTotalBeats)
        anchorNs = nowNs
        anchorBeatsPerSec = effBpm / 60.0
        clockRunning = running
    }

    fun loadScore(score: ScoreDocument) {
        stop()
        currentScore = score
        events = score.playbackEvents
        pedalEvents = score.pedalEvents
        scoreSustainDown = false
        scoreSostenutoDown = false
        scoreSoftDown = false
        anchorTotalBeats = score.totalBeats
        val now = System.nanoTime()
        stampAnchor(0.0, now, running = false)

        val fingerMap = FingeringAnalyzer.assignFingers(events)
        val mCount = score.measures.size.coerceAtLeast(1)
        val effSustain = manualSustainDown || fullPedalLocked
        val effSostenuto = manualSostenutoDown
        val effSoft = manualSoftDown
        _state.update {
            it.copy(
                scoreId = score.id,
                currentBeat = 0.0,
                beatUpdatedAtNs = now,
                totalBeats = anchorTotalBeats,
                currentMeasureIndex = 0,
                measureCount = mCount,
                baseBpm = score.tempoBpm,
                bpmOverride = null,
                loopStartMeasure = 0,
                loopEndMeasure = (mCount - 1).coerceAtLeast(0),
                sustainPedal = effSustain,
                sostenutoPedal = effSostenuto,
                softPedal = effSoft,
                fullPedalPiece = fullPedalLocked,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap(),
                activeFingers = fingerMap
            )
        }
        audioEngine.setSustainPedal(effSustain)
        audioEngine.setSostenutoPedal(effSostenuto)
        audioEngine.setSoftPedal(effSoft)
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
        if (interpolatedBeat() >= score.totalBeats - 0.02) {
            seekToBeat(0.0)
        }
        audioEngine.start()
        audioEngine.ensureActive()
        applyAllAudioSettings()

        val now = System.nanoTime()
        val startBeat = anchorBeat
        stampAnchor(startBeat, now, running = true)
        lastMetronomeTickSlot = -1
        lastUiBeatEmitNs = 0L

        _state.update {
            it.copy(
                isPlaying = true,
                currentBeat = startBeat,
                beatUpdatedAtNs = now
            )
        }

        // Fire downbeat/current slot click immediately at start if metronome is enabled
        if (_state.value.metronomeEnabled) {
            val (tickSlot, beatInBar) = score.metronomeTickAtBeat(startBeat)
            lastMetronomeTickSlot = tickSlot
            audioEngine.playMetronomeClick(accent = beatInBar == 0)
        }
        syncNotesAtBeat(startBeat, now, forceStateEmit = true)

        tickerJob?.cancel()
        tickerJob = scope.launch(Dispatchers.Default) {
            try {
                while (isActive && clockRunning) {
                    delay(4L)
                    val tickNow = System.nanoTime()
                    advanceClock(tickNow)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                clockRunning = false
                _state.update { it.copy(isPlaying = false) }
            }
        }
    }

    fun pause() {
        val now = System.nanoTime()
        val cur = interpolatedBeat(now)
        clockRunning = false
        stampAnchor(cur, now, running = false)
        tickerJob?.cancel()
        tickerJob = null
        releaseAllScoreVoices()
        scoreSustainDown = false
        scoreSostenutoDown = false
        scoreSoftDown = false
        val effSustain = manualSustainDown || fullPedalLocked
        val effSostenuto = manualSostenutoDown
        val effSoft = manualSoftDown
        audioEngine.setSustainPedal(effSustain)
        audioEngine.setSostenutoPedal(effSostenuto)
        audioEngine.setSoftPedal(effSoft)
        _state.update {
            it.copy(
                isPlaying = false,
                currentBeat = cur,
                beatUpdatedAtNs = now,
                sustainPedal = effSustain,
                sostenutoPedal = effSostenuto,
                softPedal = effSoft,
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
        val st = _state.value
        val targetBeat = if (st.loopEnabled) {
            measureStartBeat(st.loopStartMeasure)
        } else 0.0
        seekToBeat(targetBeat)
    }

    fun seekToBeat(beat: Double) {
        val score = currentScore
        val total = score?.totalBeats ?: 4.0
        val clamped = beat.coerceIn(0.0, total)
        val now = System.nanoTime()
        val playing = _state.value.isPlaying
        releaseAllScoreVoices()
        stampAnchor(clamped, now, running = playing)
        lastMetronomeTickSlot = if (score != null) score.metronomeTickAtBeat(clamped).first - 1 else -1
        lastUiBeatEmitNs = now

        val mIdx = score?.measureIndexAtBeat(clamped) ?: 0
        scoreSustainDown = if (playing) computeScorePedalAtBeat(clamped, PedalType.SUSTAIN) else false
        scoreSostenutoDown = if (playing) computeScorePedalAtBeat(clamped, PedalType.SOSTENUTO) else false
        scoreSoftDown = if (playing) computeScorePedalAtBeat(clamped, PedalType.UNA_CORDA) else false
        val effSustain = manualSustainDown || scoreSustainDown || fullPedalLocked
        val effSostenuto = manualSostenutoDown || scoreSostenutoDown
        val effSoft = manualSoftDown || scoreSoftDown
        audioEngine.setSustainPedal(effSustain)
        audioEngine.setSostenutoPedal(effSostenuto)
        audioEngine.setSoftPedal(effSoft)

        _state.update {
            it.copy(
                currentBeat = clamped,
                beatUpdatedAtNs = now,
                currentMeasureIndex = mIdx,
                sustainPedal = effSustain,
                sostenutoPedal = effSostenuto,
                softPedal = effSoft,
                activeNoteIds = emptySet(),
                activeMidiHands = emptyMap()
            )
        }
        if (playing) {
            syncNotesAtBeat(clamped, now, forceStateEmit = true)
        } else {
            updateVisualHighlightsOnly(clamped)
        }
    }

    fun seekToMeasure(measureIndex: Int) {
        seekToBeat(measureStartBeat(measureIndex))
    }

    fun setSpeed(multiplier: Float) {
        val now = System.nanoTime()
        val cur = interpolatedBeat(now)
        val clamped = multiplier.coerceIn(0.25f, 1.5f)
        _state.update { it.copy(speedMultiplier = clamped, currentBeat = cur, beatUpdatedAtNs = now) }
        stampAnchor(cur, now, running = clockRunning)
    }

    fun setBpmOverride(bpm: Int?) {
        val now = System.nanoTime()
        val cur = interpolatedBeat(now)
        val clamped = bpm?.coerceIn(30, 260)
        _state.update { it.copy(bpmOverride = clamped, currentBeat = cur, beatUpdatedAtNs = now) }
        stampAnchor(cur, now, running = clockRunning)
    }

    fun setHandMode(mode: HandPlaybackMode) {
        releaseAllScoreVoices()
        _state.update { it.copy(handMode = mode) }
        if (_state.value.isPlaying) syncNotesAtBeat(interpolatedBeat(), System.nanoTime(), forceStateEmit = true)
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
        if (enabled && _state.value.isPlaying) {
            val score = currentScore
            lastMetronomeTickSlot = if (score != null) {
                score.metronomeTickAtBeat(interpolatedBeat()).first - 1
            } else -1
        }
        _state.update { it.copy(metronomeEnabled = enabled) }
    }

    fun setSustainPedal(down: Boolean) {
        manualSustainDown = down
        val effective = manualSustainDown || scoreSustainDown || fullPedalLocked
        audioEngine.setSustainPedal(effective)
        _state.update { it.copy(sustainPedal = effective) }
    }

    fun setSostenutoPedal(down: Boolean) {
        manualSostenutoDown = down
        val effective = manualSostenutoDown || scoreSostenutoDown
        audioEngine.setSostenutoPedal(effective)
        _state.update { it.copy(sostenutoPedal = effective) }
    }

    fun setSoftPedal(down: Boolean) {
        manualSoftDown = down
        val effective = manualSoftDown || scoreSoftDown
        audioEngine.setSoftPedal(effective)
        _state.update { it.copy(softPedal = effective) }
    }

    fun setFullPedalPiece(enabled: Boolean) {
        fullPedalLocked = enabled
        val effective = manualSustainDown || scoreSustainDown || fullPedalLocked
        audioEngine.setSustainPedal(effective)
        _state.update {
            it.copy(
                fullPedalPiece = enabled,
                sustainPedal = effective
            )
        }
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
        audioEngine.setSustainPedal(manualSustainDown || scoreSustainDown || fullPedalLocked)
        audioEngine.setSostenutoPedal(manualSostenutoDown || scoreSostenutoDown)
        audioEngine.setSoftPedal(manualSoftDown || scoreSoftDown)
    }

    private fun computeScorePedalAtBeat(beat: Double, type: PedalType): Boolean {
        if (pedalEvents.isEmpty()) return false
        return pedalEvents.lastOrNull { it.pedalType == type && it.beatGlobal <= beat + 1e-6 }?.isDown ?: false
    }

    private fun advanceClock(nowNs: Long) {
        val score = currentScore ?: return
        val st = _state.value
        val dtSec = ((nowNs - anchorNs) / 1_000_000_000.0).coerceAtLeast(0.0)
        var nextBeat = anchorBeat + anchorBeatsPerSec * dtSec

        // Re-anchor smoothly if score contains an automated measure tempo change
        val scoreTempoNow = score.effectiveTempoAtBeat(nextBeat)
        val desiredBase = st.bpmOverride ?: scoreTempoNow
        if (desiredBase != activeBaseTempoAtAnchor) {
            stampAnchor(nextBeat, nowNs, running = true)
        }

        // Check loop bounds
        if (st.loopEnabled) {
            val loopStartBeat = measureStartBeat(st.loopStartMeasure)
            val loopEndBeat = measureEndBeat(st.loopEndMeasure)
            if (nextBeat >= loopEndBeat) {
                releaseAllScoreVoices()
                nextBeat = loopStartBeat + (nextBeat - loopEndBeat).coerceIn(0.0, 0.08)
                stampAnchor(nextBeat, nowNs, running = true)
                lastMetronomeTickSlot = score.metronomeTickAtBeat(nextBeat).first - 1
            }
        } else if (nextBeat >= score.totalBeats) {
            clockRunning = false
            stampAnchor(score.totalBeats, nowNs, running = false)
            releaseAllScoreVoices()
            scoreSustainDown = false
            scoreSostenutoDown = false
            scoreSoftDown = false
            val effSustain = manualSustainDown || fullPedalLocked
            audioEngine.setSustainPedal(effSustain)
            audioEngine.setSostenutoPedal(manualSostenutoDown)
            audioEngine.setSoftPedal(manualSoftDown)
            _state.update {
                it.copy(
                    isPlaying = false,
                    currentBeat = score.totalBeats,
                    beatUpdatedAtNs = nowNs,
                    currentMeasureIndex = (score.measures.size - 1).coerceAtLeast(0),
                    sustainPedal = effSustain,
                    sostenutoPedal = manualSostenutoDown,
                    softPedal = manualSoftDown,
                    activeNoteIds = emptySet(),
                    activeMidiHands = emptyMap()
                )
            }
            tickerJob?.cancel()
            return
        }

        // Time-signature-aware metronome tick detection (handles 4/4, 3/4, 3/8, 6/8 accurately)
        if (st.metronomeEnabled) {
            val (tickSlot, beatInBar) = score.metronomeTickAtBeat(nextBeat)
            if (tickSlot > lastMetronomeTickSlot) {
                lastMetronomeTickSlot = tickSlot
                audioEngine.playMetronomeClick(accent = beatInBar == 0)
            }
        }

        syncNotesAtBeat(nextBeat, nowNs, forceStateEmit = false)
    }

    private fun syncNotesAtBeat(beat: Double, nowNs: Long = System.nanoTime(), forceStateEmit: Boolean = false) {
        val score = currentScore ?: return
        val st = _state.value
        val pitchOffset = st.transposeSemitones + st.octaveShift * 12

        val nextScoreSustain = computeScorePedalAtBeat(beat, PedalType.SUSTAIN)
        if (nextScoreSustain != scoreSustainDown) {
            scoreSustainDown = nextScoreSustain
            audioEngine.setSustainPedal(manualSustainDown || scoreSustainDown || fullPedalLocked)
        }
        val nextScoreSoft = computeScorePedalAtBeat(beat, PedalType.UNA_CORDA)
        if (nextScoreSoft != scoreSoftDown) {
            scoreSoftDown = nextScoreSoft
            audioEngine.setSoftPedal(manualSoftDown || scoreSoftDown)
        }
        val nextScoreSostenuto = computeScorePedalAtBeat(beat, PedalType.SOSTENUTO)
        if (!nextScoreSostenuto && scoreSostenutoDown) {
            scoreSostenutoDown = false
            audioEngine.setSostenutoPedal(manualSostenutoDown)
        }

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

        val endedIds = soundingScoreVoices.keys.filter { it !in shouldSoundIds }
        for (id in endedIds) {
            audioEngine.noteOff("score_$id")
            soundingScoreVoices.remove(id)
        }

        for (ev in activeEvents) {
            if (!soundingScoreVoices.containsKey(ev.noteId)) {
                val transposed = (ev.midiNumber + pitchOffset).coerceIn(21, 108)
                soundingScoreVoices[ev.noteId] = transposed
                audioEngine.noteOn("score_${ev.noteId}", transposed, ev.velocity)
            }
        }

        if (nextScoreSostenuto && !scoreSostenutoDown) {
            scoreSostenutoDown = true
            audioEngine.setSostenutoPedal(true)
        }

        val effSustain = manualSustainDown || scoreSustainDown || fullPedalLocked
        val effSostenuto = manualSostenutoDown || scoreSostenutoDown
        val effSoft = manualSoftDown || scoreSoftDown
        val mIdx = score.measureIndexAtBeat(beat)

        val discreteChanged = forceStateEmit ||
            mIdx != st.currentMeasureIndex ||
            effSustain != st.sustainPedal ||
            effSostenuto != st.sostenutoPedal ||
            effSoft != st.softPedal ||
            shouldSoundIds != st.activeNoteIds ||
            midiHands != st.activeMidiHands
        val timeForScrubberTick = (nowNs - lastUiBeatEmitNs) >= 120_000_000L

        if (discreteChanged || timeForScrubberTick) {
            lastUiBeatEmitNs = nowNs
            _state.update {
                it.copy(
                    currentBeat = beat,
                    beatUpdatedAtNs = nowNs,
                    currentMeasureIndex = mIdx,
                    sustainPedal = effSustain,
                    sostenutoPedal = effSostenuto,
                    softPedal = effSoft,
                    activeNoteIds = shouldSoundIds,
                    activeMidiHands = midiHands
                )
            }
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
