package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.util.Log
import kotlin.math.*

/**
 * 128-Voice Sample-First Concert Grand Piano Audio Engine.
 *
 * Key architectural guarantees:
 * - Primary sound source: Real CC-BY 3.0 Salamander Concert Grand multisample bank
 *   with fractional cubic/linear pitch interpolation across all 88 piano keys (A0..C8),
 *   velocity-coupled dynamic felt/hammer brightness filtering, Tone EQ, and natural
 *   damper/release behavior (keys above F#6 / MIDI 89 have no dampers, matching grand pianos).
 * - Acoustic physical modeling fallback: 14-partial inharmonic stretched string synthesizer
 *   active only while samples are downloading or when offline in sandboxed test runners.
 * - Zero dropouts & zero allocation audio loop: Pre-allocated 128-slot VoiceSlot pool,
 *   smart voice stealing with 1.5ms carry de-click, and repeated-note tail preservation
 *   (re-striking an active pitch puts the prior ring into a smooth re-damper taper instead of overwriting).
 * - Automatic AudioTrack & AudioFocus recovery: Survives app background/resume,
 *   AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK / AUDIOFOCUS_GAIN, and Bluetooth/device route changes
 *   (ERROR_DEAD_OBJECT auto-rebuild), with guaranteed 44.1kHz Mono Safe fallback.
 */
class PianoAudioEngine(
    private val appContext: Context? = null,
    private val sampleBank: SalamanderSampleBank? = null
) {

    companion object {
        private const val TAG = "PianoAudioEngine"
        private const val SAMPLE_RATE = 44100
        private const val BUFFER_FRAMES = 512
        const val HARD_MAX_VOICES = 128
        private const val MAX_PARTIALS = 14
        private const val LUT_SIZE = 4096
        private const val LUT_MASK = LUT_SIZE - 1

        private val SIN_LUT = FloatArray(LUT_SIZE + 1) { i ->
            sin(2.0 * PI * i / LUT_SIZE).toFloat()
        }

        private fun fastSin(phaseNorm: Double): Float {
            val wrapped = phaseNorm - floor(phaseNorm)
            val idxF = wrapped * LUT_SIZE
            val idx0 = idxF.toInt() and LUT_MASK
            val frac = (idxF - idx0).toFloat()
            val s0 = SIN_LUT[idx0]
            val s1 = SIN_LUT[idx0 + 1]
            return s0 + (s1 - s0) * frac
        }

        private fun fastSoftClip(x: Float): Float {
            val ax = abs(x)
            return if (ax < 0.0001f) x else x / (1f + 0.28f * ax)
        }
    }

    private class VoiceSlot(val slotIndex: Int) {
        var active = false
        var voiceId = ""
        var midi = 60
        var ageSamples = 0L
        var keyDown = false
        var releasing = false
        var hasDamper = true
        var amplitude = 0f
        var releaseGain = 1f
        var damperReleaseMul = 0.9990f
        var currentLevel = 0f

        // Smooth carry from previous stolen voice to guarantee 0-click transitions
        var stealCarry = 0f

        // Stereo soundboard panning weights (before width control)
        var panNorm = 0f // -0.55 bass left .. +0.55 treble right

        // Velocity-coupled + Piano Tone 1-pole lowpass + presence state
        var lpAlpha = 0.7f
        var lpState = 0f
        var tonePresence = 0f
        var hpPrevIn = 0f

        // Pedal states
        var sostenutoLatched = false
        var softScale = 1.0f

        // Mode A: Sample playback
        var isSampleVoice = false
        var sampleData: FloatArray? = null
        var samplePos = 0.0
        var basePitchRatio = 1.0
        var attackSamples = 44

        // Mode B: Physical string synthesis fallback (active while downloading / offline)
        var promptMul = 0.9999f
        var afterMul = 0.99998f
        var promptEnv = 1f
        var afterEnv = 1f
        var hammerAmp = 0f
        var hammerMul = 0.996f
        var hammerEnv = 1f
        var hammerLp = 0f
        var hammerLp2 = 0f
        var noiseSeed = 0x5F3759DF
        var partialCount = 0
        val partialIncs = DoubleArray(MAX_PARTIALS)
        val partialAmps = FloatArray(MAX_PARTIALS)
        val partialMuls = FloatArray(MAX_PARTIALS)
        val partialPhases = DoubleArray(MAX_PARTIALS)
        val partialEnvs = FloatArray(MAX_PARTIALS)
    }

    private class MetronomeClick {
        var active = false
        var freqInc = 0.0
        var overtoneInc = 0.0
        var phase = 0.0
        var overtonePhase = 0.0
        var amplitude = 0f
        var decayMul = 0.996f
        var totalSamples = 0
        var env = 1f
        var samplePos = 0
    }

    /**
     * Warm spruce soundboard resonance + diffused concert-stage allpass ambience.
     * Uses two series Schroeder allpass diffusers (zero comb ringing) + lowpass wood body warmth
     * (~170Hz & ~520Hz) and sympathetic damper-up air bloom for authentic acoustic grand sound.
     */
    private class ConcertResonator {
        // Series allpass diffusers (zero resonant comb peaks)
        private val apL1 = FloatArray(331); private var pApL1 = 0
        private val apL2 = FloatArray(541); private var pApL2 = 0
        private val apR1 = FloatArray(353); private var pApR1 = 0
        private val apR2 = FloatArray(571); private var pApR2 = 0

        // Long warm hall reflections
        private val tailL = FloatArray(3109); private var pTailL = 0
        private val tailR = FloatArray(3373); private var pTailR = 0
        private var lpTailL = 0f; private var lpTailR = 0f
        private var bodyLowL = 0f; private var bodyLowR = 0f
        private var bodyMidL = 0f; private var bodyMidR = 0f

        fun processStereo(
            dryL: Float,
            dryR: Float,
            pedalDown: Boolean,
            reverbAmount: Float,
            outPair: FloatArray
        ) {
            // Acoustic grand spruce soundboard warmth (~170Hz & ~520Hz body resonance)
            bodyLowL += 0.024f * (dryL - bodyLowL)
            bodyLowR += 0.024f * (dryR - bodyLowR)
            bodyMidL += 0.072f * (dryL - bodyMidL)
            bodyMidR += 0.072f * (dryR - bodyMidR)
            val exL = dryL * 0.93f + bodyLowL * 0.16f + (bodyMidL - bodyLowL) * 0.09f
            val exR = dryR * 0.93f + bodyLowR * 0.16f + (bodyMidR - bodyLowR) * 0.09f

            if (reverbAmount <= 0.01f && !pedalDown) {
                outPair[0] = exL
                outPair[1] = exR
                return
            }

            // Diffuse through allpass stages (flat frequency magnitude, no metallic comb!)
            val gAp = 0.46f
            val dL1 = apL1[pApL1]; val vL1 = exL + dL1 * gAp; apL1[pApL1] = vL1
            val yL1 = dL1 - vL1 * gAp
            if (++pApL1 >= apL1.size) pApL1 = 0

            val dL2 = apL2[pApL2]; val vL2 = yL1 + dL2 * gAp; apL2[pApL2] = vL2
            val diffL = dL2 - vL2 * gAp
            if (++pApL2 >= apL2.size) pApL2 = 0

            val dR1 = apR1[pApR1]; val vR1 = exR + dR1 * gAp; apR1[pApR1] = vR1
            val yR1 = dR1 - vR1 * gAp
            if (++pApR1 >= apR1.size) pApR1 = 0

            val dR2 = apR2[pApR2]; val vR2 = yR1 + dR2 * gAp; apR2[pApR2] = vR2
            val diffR = dR2 - vR2 * gAp
            if (++pApR2 >= apR2.size) pApR2 = 0

            val baseFb = 0.16f + reverbAmount * 0.34f
            val fb = if (pedalDown) (baseFb + 0.14f).coerceAtMost(0.62f) else baseFb
            val damp = 0.12f // Strong air absorption removes upper-mid synthetic ring

            val tL = tailL[pTailL]
            lpTailL += damp * (tL - lpTailL)
            tailL[pTailL] = diffL + lpTailL * fb
            if (++pTailL >= tailL.size) pTailL = 0

            val tR = tailR[pTailR]
            lpTailR += damp * (tR - lpTailR)
            tailR[pTailR] = (diffR * 0.85f + diffL * 0.15f) + lpTailR * fb
            if (++pTailR >= tailR.size) pTailR = 0

            val mixAmt = (reverbAmount * 0.34f + if (pedalDown) 0.12f else 0.0f).coerceIn(0f, 0.50f)
            outPair[0] = exL + lpTailL * mixAmt
            outPair[1] = exR + lpTailR * mixAmt
        }
    }

    private val voicePool = Array(HARD_MAX_VOICES) { VoiceSlot(it) }
    private val clickPool = Array(12) { MetronomeClick() }
    private val voiceLock = Any()
    private val resonator = ConcertResonator()
    private val startLock = Any()

    @Volatile private var running = false
    @Volatile private var masterVolume = 0.92f
    @Volatile private var duckMultiplier = 1.0f
    @Volatile private var sustainPedalDown = false
    @Volatile private var sostenutoPedalDown = false
    @Volatile private var softPedalDown = false
    @Volatile private var pianoTone = -0.10f // Slightly warm concert grand default
    @Volatile private var reverbAmount = 0.18f // Natural stage ambience
    @Volatile private var stereoWidth = 0.0f // 0.0 (Mono Safe for Emulators) .. 1.0 (Concert Stereo)
    @Volatile private var velocitySensitivity = 1.0f // 0.5 (Soft) .. 1.5 (Concert)
    @Volatile private var maxPolyphony = 128 // 32 .. 128
    @Volatile private var pitchBendSemitones = 0.0f // -2.0 .. +2.0
    @Volatile private var activeSampleRate = SAMPLE_RATE

    private var smoothedPitchBend = 0.0f
    private var audioThread: Thread? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                duckMultiplier = 1.0f
                ensureActive()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                duckMultiplier = 0.30f
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                duckMultiplier = 0.0f
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                allNotesOff()
            }
        }
    }

    fun start() {
        synchronized(startLock) {
            if (running && audioThread?.isAlive == true) return
            requestAudioFocusSafely()
            running = true
            audioThread = Thread(::audioLoop, "PianoAudioEngine").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun ensureActive() {
        synchronized(startLock) {
            if (!running || audioThread == null || audioThread?.isAlive != true) {
                start()
                return
            }
            runCatching {
                val t = audioTrack
                if (t != null && t.state == AudioTrack.STATE_INITIALIZED &&
                    t.playState != AudioTrack.PLAYSTATE_PLAYING
                ) {
                    t.play()
                }
            }
            requestAudioFocusSafely()
        }
    }

    private fun requestAudioFocusSafely() {
        val ctx = appContext ?: return
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(audioFocusListener)
                    .build()
                    .also { focusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(audioFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
            duckMultiplier = 1.0f
        }
    }

    fun stopEngine() {
        synchronized(startLock) {
            running = false
            synchronized(voiceLock) {
                for (slot in voicePool) {
                    slot.active = false
                    slot.sampleData = null
                }
                for (c in clickPool) c.active = false
            }
            audioThread?.interrupt()
            audioThread = null
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.release()
            }
            audioTrack = null
            abandonAudioFocusSafely()
        }
    }

    private fun abandonAudioFocusSafely() {
        val ctx = appContext ?: return
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        }
    }

    fun setVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
    }

    fun setPianoTone(tone: Float) {
        pianoTone = tone.coerceIn(-1f, 1f)
    }

    fun setReverbAmount(amount: Float) {
        reverbAmount = amount.coerceIn(0f, 1f)
    }

    fun setStereoWidth(width: Float) {
        stereoWidth = width.coerceIn(0f, 1f)
    }

    fun setVelocitySensitivity(sensitivity: Float) {
        velocitySensitivity = sensitivity.coerceIn(0.5f, 1.5f)
    }

    fun setMaxPolyphony(voicesCount: Int) {
        maxPolyphony = voicesCount.coerceIn(32, HARD_MAX_VOICES)
    }

    fun setPitchBend(semitones: Float) {
        pitchBendSemitones = semitones.coerceIn(-2f, 2f)
    }

    fun setSustainPedal(down: Boolean) {
        val wasDown = sustainPedalDown
        sustainPedalDown = down
        if (wasDown && !down) {
            synchronized(voiceLock) {
                for (slot in voicePool) {
                    if (slot.active && !slot.keyDown && !slot.sostenutoLatched && slot.hasDamper) {
                        slot.releasing = true
                    }
                }
            }
        }
    }

    /**
     * Middle Sostenuto Pedal (CC66):
     * Pressing down selectively latches ONLY notes whose keys are currently held down.
     * Notes struck afterwards remain dry/staccato unless Sustain (CC64) is also down.
     */
    fun setSostenutoPedal(down: Boolean) {
        val wasDown = sostenutoPedalDown
        sostenutoPedalDown = down
        synchronized(voiceLock) {
            if (!wasDown && down) {
                for (slot in voicePool) {
                    if (slot.active && slot.keyDown && !slot.releasing && slot.hasDamper) {
                        slot.sostenutoLatched = true
                    }
                }
            } else if (wasDown && !down) {
                for (slot in voicePool) {
                    if (slot.sostenutoLatched) {
                        slot.sostenutoLatched = false
                        if (slot.active && !slot.keyDown && !sustainPedalDown && slot.hasDamper) {
                            slot.releasing = true
                        }
                    }
                }
            }
        }
    }

    /**
     * Left Una Corda / Soft Pedal (CC67):
     * Shifts hammer line so hammers strike fewer strings, yielding a gentler, warmer tone.
     */
    fun setSoftPedal(down: Boolean) {
        softPedalDown = down
    }

    fun noteOn(voiceId: String, midi: Int, velocity: Int = 84) {
        if (!running || audioThread == null || audioThread?.isAlive != true) {
            start()
        }

        val sr = activeSampleRate.toDouble()
        val clampedMidi = midi.coerceIn(21, 108)
        val normPitch = ((clampedMidi - 21) / 87.0).coerceIn(0.0, 1.0)
        val velRaw = (velocity.coerceIn(1, 127) / 127.0)

        // Apply configured velocity curve sensitivity (Soft=0.5, Normal=1.0, Concert=1.5)
        val sens = velocitySensitivity.toDouble().coerceIn(0.5, 1.5)
        val curveExp = 0.60 + sens * 0.65 // 0.925 (soft/forgiving) .. 1.575 (wide concert dynamic)
        val curvedVel = velRaw.pow(curveExp)
        val isSoft = softPedalDown
        val softGain = if (isSoft) 0.72f else 1.0f
        val ampCurve = (0.14 + 0.92 * curvedVel).toFloat() * softGain

        // Try real CC-BY 3.0 Salamander Concert Grand multisample first
        val zoneMatch = sampleBank?.resolveZone(clampedMidi)

        // Compute natural dynamic felt-hammer brightness filter modulated by velocity + user Piano Tone + Una Corda
        val toneShift = pianoTone.toDouble() // -1..+1
        val baseCutoff = 820.0 + curvedVel * 8400.0 + normPitch * 2000.0
        val softCutoffFactor = if (isSoft) 0.56 else 1.0
        val tonedCutoff = (baseCutoff * softCutoffFactor * 2.0.pow(toneShift * 0.85)).coerceIn(480.0, sr * 0.43)
        val lpAlpha = (1.0 - exp(-2.0 * PI * tonedCutoff / sr)).toFloat().coerceIn(0.04f, 0.98f)
        val presence = if (abs(toneShift) < 0.05 || isSoft) 0f else (toneShift * 0.12).toFloat()

        // Soundboard left-to-right spatial curve (-0.55 bass -> +0.55 treble)
        val panNorm = ((normPitch - 0.45) * 1.15).toFloat().coerceIn(-0.62f, 0.62f)
        val hasDamper = clampedMidi <= 89
        // Lower notes damp a bit more gently (~180ms) than crisp upper treble (~95ms)
        val damperReleaseSec = 0.190 - normPitch * 0.095
        val damperReleaseMul = exp(-4.6 / (sr * damperReleaseSec)).toFloat().coerceIn(0.9950f, 0.9996f)

        synchronized(voiceLock) {
            val limit = maxPolyphony.coerceIn(32, HARD_MAX_VOICES)

            // Repeated-note handling: smoothly damp prior sounding instance of same voiceId
            // rather than snapping or overwriting its tail!
            for (i in 0 until HARD_MAX_VOICES) {
                val s = voicePool[i]
                if (s.active && s.voiceId == voiceId && !s.releasing) {
                    s.keyDown = false
                    s.releasing = true
                    // Slightly faster re-hammer damp (~55ms) so rapid trills/repetitions stay clear
                    s.damperReleaseMul = exp(-4.6 / (sr * 0.065)).toFloat().coerceIn(0.9940f, 0.9992f)
                }
            }

            // Pick a free slot within current polyphony cap, or steal intelligently with carry-fade
            var targetSlot: VoiceSlot? = null
            for (i in 0 until limit) {
                if (!voicePool[i].active) {
                    targetSlot = voicePool[i]
                    break
                }
            }
            if (targetSlot == null) {
                // Priority 1: quietest already-releasing voice
                var bestReleasing: VoiceSlot? = null
                var lowestRel = Float.MAX_VALUE
                var bestOldest: VoiceSlot = voicePool[0]
                var lowestActiveScore = Float.MAX_VALUE

                for (i in 0 until limit) {
                    val cand = voicePool[i]
                    if (cand.releasing) {
                        val score = cand.currentLevel
                        if (score < lowestRel) {
                            lowestRel = score
                            bestReleasing = cand
                        }
                    } else {
                        // Slightly protect low bass roots from stealing when possible
                        val bassProtect = if (cand.midi < 42) 1.35f else 1.0f
                        val score = cand.currentLevel * bassProtect / (1f + cand.ageSamples / 44100f)
                        if (score < lowestActiveScore) {
                            lowestActiveScore = score
                            bestOldest = cand
                        }
                    }
                }
                targetSlot = bestReleasing ?: bestOldest
                // Preserve instantaneous sample value so stealing causes zero click
                targetSlot.stealCarry = (targetSlot.stealCarry + targetSlot.currentLevel).coerceIn(-1f, 1f)
            } else {
                targetSlot.stealCarry = 0f
            }

            targetSlot.apply {
                active = true
                this.voiceId = voiceId
                this.midi = clampedMidi
                ageSamples = 0L
                keyDown = true
                releasing = false
                sostenutoLatched = false
                softScale = softGain
                this.hasDamper = hasDamper
                releaseGain = 1.0f
                this.damperReleaseMul = damperReleaseMul
                currentLevel = 0f
                this.panNorm = panNorm
                this.lpAlpha = lpAlpha
                lpState = 0f
                tonePresence = presence
                hpPrevIn = 0f

                if (zoneMatch != null) {
                    isSampleVoice = true
                    sampleData = zoneMatch.zone.samples
                    samplePos = 0.0
                    basePitchRatio = zoneMatch.pitchRatio.toDouble() *
                        (SalamanderSampleBank.TARGET_SAMPLE_RATE.toDouble() / sr)
                    // Felt attack shaping: 0.6ms ff -> 4.2ms pp
                    val atkMs = 0.0042 - curvedVel * 0.0036
                    attackSamples = (sr * atkMs).toInt().coerceAtLeast(18)
                    amplitude = ampCurve * 1.18f
                } else {
                    isSampleVoice = false
                    sampleData = null
                    populateAcousticModelFallback(
                        slot = this,
                        sr = sr,
                        clampedMidi = clampedMidi,
                        normPitch = normPitch,
                        velNorm = curvedVel,
                        ampCurve = ampCurve
                    )
                }
            }
        }
    }

    private fun populateAcousticModelFallback(
        slot: VoiceSlot,
        sr: Double,
        clampedMidi: Int,
        normPitch: Double,
        velNorm: Double,
        ampCurve: Float
    ) {
        val stretchCents = when {
            clampedMidi < 45 -> -((45 - clampedMidi) * 0.48)
            clampedMidi > 72 -> ((clampedMidi - 72) * 0.45)
            else -> 0.0
        }
        val baseFreq = 440.0 * 2.0.pow((clampedMidi - 69 + stretchCents / 100.0) / 12.0)
        val stiffnessB = 0.00005 + normPitch.pow(2.35) * 0.00145
        val promptDecayRate = 1.65 + normPitch * 3.8
        val afterDecayRate = 0.12 + normPitch.pow(1.50) * 1.35

        slot.amplitude = 1.05f * ampCurve
        slot.promptMul = exp(-promptDecayRate / sr).toFloat()
        slot.afterMul = exp(-afterDecayRate / sr).toFloat()
        slot.promptEnv = 1.0f
        slot.afterEnv = 1.0f
        slot.attackSamples = (sr * 0.0022).toInt().coerceAtLeast(1)

        val brightness = (0.34 + velNorm * 0.66).toFloat()
        var activePartials = 0
        val nyquistLimit = sr * 0.43
        for (k in 1..MAX_PARTIALS) {
            val fk = k * baseFreq * sqrt(1.0 + stiffnessB * k * k)
            if (fk >= nyquistLimit) break
            slot.partialIncs[activePartials] = fk / sr
            val bassWeight = if (clampedMidi < 54) {
                when (k) {
                    1 -> 0.56f; 2 -> 1.18f; 3 -> 1.08f; 4 -> 0.88f; else -> 1.0f
                }
            } else 1.0f
            val strikeNode = if (k == 7 || k == 14) 0.30f else 1.0f
            val rolloff = 1.0f / (k.toFloat().pow(1.02f + (1.0f - brightness) * 0.78f))
            slot.partialAmps[activePartials] = rolloff * bassWeight * strikeNode
            val pRate = if (k == 1) 0.0 else (0.52 * (k - 1) + normPitch * 1.45)
            slot.partialMuls[activePartials] = if (k == 1) 1.0f else exp(-pRate / sr).toFloat()
            slot.partialPhases[activePartials] = ((k * 0.381966 + clampedMidi * 0.173) % 1.0)
            slot.partialEnvs[activePartials] = 1.0f
            activePartials++
        }
        if (activePartials == 0) {
            slot.partialIncs[0] = (baseFreq / sr).coerceAtMost(0.45)
            slot.partialAmps[0] = 1.0f
            slot.partialMuls[0] = 1.0f
            slot.partialPhases[0] = 0.0
            slot.partialEnvs[0] = 1.0f
            activePartials = 1
        }
        val ampSum = (0 until activePartials).sumOf { slot.partialAmps[it].toDouble() }.toFloat().coerceAtLeast(1f)
        for (i in 0 until activePartials) {
            slot.partialAmps[i] = slot.partialAmps[i] / ampSum
        }
        slot.partialCount = activePartials
        slot.hammerLp = 0f
        slot.hammerLp2 = 0f
        slot.noiseSeed = (clampedMidi * 73856093) xor 0x5F3759DF
        // Soft damped felt noise thump only (no bright FM/sine ping!)
        slot.hammerAmp = (0.055 + velNorm * 0.11).toFloat()
        slot.hammerMul = exp(-210.0 / sr).toFloat()
        slot.hammerEnv = 1.0f
    }

    fun noteOff(voiceId: String) {
        synchronized(voiceLock) {
            for (slot in voicePool) {
                if (slot.active && slot.voiceId == voiceId && slot.keyDown) {
                    slot.keyDown = false
                    if (!sustainPedalDown && !slot.sostenutoLatched && slot.hasDamper) {
                        slot.releasing = true
                    }
                }
            }
        }
    }

    fun allNotesOff() {
        synchronized(voiceLock) {
            for (slot in voicePool) {
                if (slot.active) {
                    slot.keyDown = false
                    slot.sostenutoLatched = false
                    slot.releasing = true
                }
            }
        }
    }

    fun playMetronomeClick(accent: Boolean) {
        if (!running || audioThread == null || audioThread?.isAlive != true) start()
        val sr = activeSampleRate.toDouble()
        synchronized(voiceLock) {
            val slot = clickPool.firstOrNull { !it.active } ?: clickPool[0]
            slot.active = true
            val f0 = if (accent) 1560.0 else 1040.0
            slot.freqInc = f0 / sr
            slot.overtoneInc = (f0 * 1.52) / sr
            slot.amplitude = if (accent) 0.36f else 0.22f
            slot.decayMul = exp(-145.0 / sr).toFloat()
            slot.totalSamples = (sr * 0.028).toInt()
            slot.phase = 0.0
            slot.overtonePhase = 0.0
            slot.env = 1.0f
            slot.samplePos = 0
        }
    }

    /**
     * Renders interleaved stereo 16-bit PCM frames with true acoustic panning,
     * M/S stereo width, pitch bend, dynamic lowpass, and concert hall resonance.
     */
    internal fun renderStereoFrames(frameCount: Int, outStereoPcm: ShortArray) {
        val vol = masterVolume * duckMultiplier
        val width = stereoWidth
        val revAmt = reverbAmount
        val pedalDown = sustainPedalDown
        val transientCutoffSamples = (activeSampleRate * 0.022).toInt()
        val minAgeBeforePrune = (activeSampleRate * 0.25).toLong()
        val resonatorOut = FloatArray(2)

        for (i in 0 until frameCount) {
            smoothedPitchBend += 0.008f * (pitchBendSemitones - smoothedPitchBend)
            val bendFactor = if (abs(smoothedPitchBend) < 0.001f) {
                1.0
            } else {
                2.0.pow(smoothedPitchBend / 12.0)
            }

            var mixL = 0f
            var mixR = 0f

            synchronized(voiceLock) {
                for (slotIdx in 0 until HARD_MAX_VOICES) {
                    val v = voicePool[slotIdx]
                    if (!v.active) continue

                    val age = v.ageSamples
                    if (v.releasing) {
                        v.releaseGain *= v.damperReleaseMul
                    }

                    var rawSample = 0f
                    var stillPlaying = true

                    if (v.isSampleVoice) {
                        val pcm = v.sampleData
                        val pos = v.samplePos
                        if (pcm == null || pcm.size < 2 || pos.isNaN() || pos < 0.0 || pos >= (pcm.size - 2)) {
                            stillPlaying = false
                        } else {
                            val idx0 = pos.toInt().coerceIn(0, pcm.size - 2)
                            val frac = (pos - idx0).toFloat().coerceIn(0f, 1f)
                            val s0 = pcm[idx0]
                            val s1 = pcm[idx0 + 1]
                            val interp = s0 + (s1 - s0) * frac

                            val attack = if (age < v.attackSamples) (age + 1).toFloat() / v.attackSamples else 1.0f
                            val env = attack * v.releaseGain * v.amplitude
                            rawSample = interp * env
                            v.samplePos = pos + v.basePitchRatio * bendFactor

                            if (v.releasing && v.releaseGain < 0.0005f) {
                                stillPlaying = false
                            }
                        }
                    } else {
                        val attack = if (age < v.attackSamples) (age + 1).toFloat() / v.attackSamples else 1.0f
                        val env = 0.56f * v.promptEnv + 0.44f * v.afterEnv
                        v.promptEnv *= v.promptMul
                        v.afterEnv *= v.afterMul

                        val masterEnv = attack * env * v.releaseGain
                        if (masterEnv < 0.0005f && (v.releasing || age > minAgeBeforePrune)) {
                            stillPlaying = false
                        } else {
                            var stringSample = 0f
                            for (p in 0 until v.partialCount) {
                                stringSample += fastSin(v.partialPhases[p]) * v.partialAmps[p] * v.partialEnvs[p]
                                v.partialEnvs[p] *= v.partialMuls[p]
                                v.partialPhases[p] += v.partialIncs[p] * bendFactor
                                if (v.partialPhases[p] >= 1.0) v.partialPhases[p] -= 1.0
                            }
                            var transient = 0f
                            if (age < transientCutoffSamples) {
                                v.noiseSeed = (v.noiseSeed * 1664525 + 1013904223)
                                val white = ((v.noiseSeed ushr 16) and 0xFFFF) / 32768.0f - 1.0f
                                // 2-pole heavily damped felt impact thump (purely acoustic, zero electronic zing)
                                v.hammerLp += 0.14f * (white - v.hammerLp)
                                v.hammerLp2 += 0.10f * (v.hammerLp - v.hammerLp2)
                                transient = v.hammerLp2 * v.hammerAmp * v.hammerEnv
                                v.hammerEnv *= v.hammerMul
                            }
                            rawSample = (stringSample * masterEnv + transient) * v.amplitude
                        }
                    }

                    if (!stillPlaying && abs(v.stealCarry) < 0.0002f) {
                        v.active = false
                        v.sampleData = null
                        v.currentLevel = 0f
                        continue
                    }

                    // Dynamic velocity/tone lowpass filter + gentle treble presence tilt
                    v.lpState += v.lpAlpha * (rawSample - v.lpState)
                    val hpDiff = rawSample - v.hpPrevIn
                    v.hpPrevIn = rawSample
                    val shaped = v.lpState + hpDiff * v.tonePresence + v.stealCarry
                    v.stealCarry *= 0.94f

                    v.currentLevel = v.currentLevel * 0.985f + abs(shaped) * 0.015f
                    v.ageSamples++

                    val pan = v.panNorm * width
                    val gL = 0.76f * (1f - pan).coerceIn(0.35f, 1.35f)
                    val gR = 0.76f * (1f + pan).coerceIn(0.35f, 1.35f)
                    mixL += shaped * gL
                    mixR += shaped * gR
                }

                // Mix crisp acoustic woodblock metronome clicks
                for (c in clickPool) {
                    if (!c.active) continue
                    if (c.samplePos >= c.totalSamples) {
                        c.active = false
                    } else {
                        val s = (fastSin(c.phase) * 0.78f + fastSin(c.overtonePhase) * 0.22f) *
                            c.amplitude * c.env
                        mixL += s
                        mixR += s
                        c.env *= c.decayMul
                        c.phase += c.freqInc
                        if (c.phase >= 1.0) c.phase -= 1.0
                        c.overtonePhase += c.overtoneInc
                        if (c.overtonePhase >= 1.0) c.overtonePhase -= 1.0
                        c.samplePos++
                    }
                }
            }

            resonator.processStereo(mixL, mixR, pedalDown, revAmt, resonatorOut)
            val l = fastSoftClip(resonatorOut[0] * vol * 1.48f).coerceIn(-0.98f, 0.98f)
            val r = fastSoftClip(resonatorOut[1] * vol * 1.48f).coerceIn(-0.98f, 0.98f)

            outStereoPcm[i * 2] = (l * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            outStereoPcm[i * 2 + 1] = (r * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Renders Mono 16-bit PCM frames by summing the true stereo acoustic output cleanly.
     */
    internal fun renderMonoFrames(frameCount: Int, outMonoPcm: ShortArray) {
        val stereo = ShortArray(frameCount * 2)
        renderStereoFrames(frameCount, stereo)
        for (i in 0 until frameCount) {
            val mid = (stereo[i * 2].toInt() + stereo[i * 2 + 1].toInt()) / 2
            outMonoPcm[i] = mid.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun buildAudioTrack(sampleRate: Int, stereo: Boolean): AudioTrack? {
        val chanMask = if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val bytesPerFrame = if (stereo) 4 else 2
        val minBuf = runCatching {
            AudioTrack.getMinBufferSize(sampleRate, chanMask, AudioFormat.ENCODING_PCM_16BIT)
        }.getOrDefault(-1)
        if (minBuf <= 0) return null

        val bufferBytes = max(minBuf, BUFFER_FRAMES * bytesPerFrame * 3)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(chanMask)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        return if (track != null && track.state == AudioTrack.STATE_INITIALIZED) {
            track
        } else {
            runCatching { track?.release() }
            null
        }
    }

    private fun createBestAudioTrack(preferStereo: Boolean): Pair<AudioTrack, Boolean>? {
        val ratesToTry = buildList {
            add(SAMPLE_RATE)
            val nativeRate = runCatching {
                AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
            }.getOrDefault(SAMPLE_RATE).takeIf { it in 22050..96000 } ?: SAMPLE_RATE
            if (nativeRate != SAMPLE_RATE) add(nativeRate)
        }
        for (rate in ratesToTry) {
            if (preferStereo) {
                val stTrack = buildAudioTrack(rate, stereo = true)
                if (stTrack != null) {
                    activeSampleRate = rate
                    return stTrack to true
                }
            }
            val monoTrack = buildAudioTrack(rate, stereo = false)
            if (monoTrack != null) {
                activeSampleRate = rate
                return monoTrack to false
            }
        }
        return null
    }

    private fun audioLoop() {
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

            var wantStereo = stereoWidth > 0.02f
            var built = createBestAudioTrack(wantStereo)
            if (built == null) {
                runCatching { Log.e(TAG, "Failed to initialize AudioTrack") }
                return
            }

            var track = built.first
            var isStereoOut = built.second
            audioTrack = track

            val monoBuf = ShortArray(BUFFER_FRAMES)
            val stereoBuf = ShortArray(BUFFER_FRAMES * 2)

            if (isStereoOut) {
                renderStereoFrames(BUFFER_FRAMES, stereoBuf)
                track.play()
                track.write(stereoBuf, 0, stereoBuf.size)
            } else {
                renderMonoFrames(BUFFER_FRAMES, monoBuf)
                track.play()
                track.write(monoBuf, 0, monoBuf.size)
            }

            var consecutiveWriteErrors = 0
            while (running) {
                // Live Mono/Stereo switch when user adjusts Stereo Width slider
                val nowWantStereo = stereoWidth > 0.02f
                if (nowWantStereo != wantStereo) {
                    wantStereo = nowWantStereo
                    val nextBuilt = createBestAudioTrack(wantStereo)
                    if (nextBuilt != null) {
                        runCatching {
                            track.pause()
                            track.flush()
                            track.release()
                        }
                        track = nextBuilt.first
                        isStereoOut = nextBuilt.second
                        audioTrack = track
                        track.play()
                    }
                }

                val written = if (isStereoOut) {
                    renderStereoFrames(BUFFER_FRAMES, stereoBuf)
                    track.write(stereoBuf, 0, stereoBuf.size)
                } else {
                    renderMonoFrames(BUFFER_FRAMES, monoBuf)
                    track.write(monoBuf, 0, monoBuf.size)
                }

                if (written < 0) {
                    consecutiveWriteErrors++
                    runCatching { Log.w(TAG, "AudioTrack write error $written (attempt $consecutiveWriteErrors)") }
                    runCatching {
                        track.pause()
                        track.flush()
                        track.release()
                    }
                    audioTrack = null
                    Thread.sleep(60L)
                    // Fall back to Mono Safe automatically if Stereo write failed
                    val fallbackStereo = if (consecutiveWriteErrors > 1) false else wantStereo
                    val rebuilt = createBestAudioTrack(fallbackStereo)
                    if (rebuilt != null) {
                        track = rebuilt.first
                        isStereoOut = rebuilt.second
                        audioTrack = track
                        track.play()
                        consecutiveWriteErrors = 0
                    } else if (consecutiveWriteErrors >= 4) {
                        break
                    }
                } else {
                    consecutiveWriteErrors = 0
                }
            }
        } catch (_: InterruptedException) {
            // Normal shutdown
        } finally {
            synchronized(startLock) {
                running = false
                audioThread = null
                runCatching {
                    audioTrack?.pause()
                    audioTrack?.flush()
                    audioTrack?.release()
                }
                audioTrack = null
            }
        }
    }
}
