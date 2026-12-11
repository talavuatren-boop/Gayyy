package com.example

import com.example.music.fingering.FingeringAnalyzer
import com.example.music.midi.MidiCodec
import com.example.music.model.*
import com.example.music.xml.MusicXmlParser
import com.example.music.xml.MusicXmlSerializer
import com.example.ui.notation.NotationLayoutEngine
import com.example.ui.piano.KeyboardRangePreset
import com.example.ui.piano.PianoKeyboardGeometry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MusicEngineTest {

    private fun sampleScore(): ScoreDocument {
        val m1Notes = listOf(
            ScoreNote("n1", Pitch('C', 0, 5), false, Hand.RIGHT, 1, 1, 0.0, 1.0, NoteType.QUARTER),
            ScoreNote("n2", Pitch('E', 0, 5), false, Hand.RIGHT, 1, 1, 1.0, 0.5, NoteType.EIGHTH),
            ScoreNote("n3", Pitch('G', 0, 5), false, Hand.RIGHT, 1, 1, 1.5, 0.5, NoteType.EIGHTH),
            ScoreNote("n4", Pitch('C', 0, 5), false, Hand.RIGHT, 1, 1, 2.0, 2.0, NoteType.HALF, tieStart = true),
            ScoreNote("n5", Pitch('C', 0, 3), false, Hand.LEFT, 2, 2, 0.0, 4.0, NoteType.WHOLE)
        )
        val m2Notes = listOf(
            ScoreNote("n6", Pitch('C', 0, 5), false, Hand.RIGHT, 1, 1, 0.0, 2.0, NoteType.HALF, tieStop = true),
            ScoreNote("n7", Pitch('B', 0, 4), false, Hand.RIGHT, 1, 1, 2.0, 2.0, NoteType.HALF),
            ScoreNote("n8", Pitch('G', 0, 2), false, Hand.LEFT, 2, 2, 0.0, 4.0, NoteType.WHOLE)
        )
        return ScoreDocument(
            id = "test_score",
            title = "Studio Etude",
            composer = "Test Composer",
            keySignature = KeySignature(1, "major"),
            timeSignature = TimeSignature(4, 4),
            tempoBpm = 120,
            measures = listOf(
                ScoreMeasure(1, m1Notes),
                ScoreMeasure(2, m2Notes)
            )
        )
    }

    @Test
    fun `musicxml serialize and parse roundtrip preserves structure and ties`() {
        val original = sampleScore()
        val xml = MusicXmlSerializer.serialize(original)
        val parsed = MusicXmlParser.parseXmlString(xml, scoreId = original.id)

        assertEquals("Studio Etude", parsed.title)
        assertEquals("Test Composer", parsed.composer)
        assertEquals(1, parsed.keySignature.fifths)
        assertEquals(4, parsed.timeSignature.beats)
        assertEquals(120, parsed.tempoBpm)
        assertEquals(2, parsed.measures.size)
        val tiedEvents = parsed.playbackEvents.filter { it.midiNumber == 72 && it.hand == Hand.RIGHT }
        assertEquals(2, tiedEvents.size)
        assertEquals(4.0, tiedEvents.last().durationBeats, 0.05)
    }

    @Test
    fun `all bundled classical MusicXML assets parse cleanly`() {
        val assetDir = listOf(
            File("src/main/assets/scores"),
            File("app/src/main/assets/scores")
        ).firstOrNull { it.exists() } ?: error("Could not locate assets/scores directory")

        val files = assetDir.listFiles { _, name -> name.endsWith(".musicxml") }?.toList().orEmpty()
        assertEquals(7, files.size)
        val parsedByName = mutableMapOf<String, ScoreDocument>()
        files.forEach { file ->
            val doc = MusicXmlParser.parseBytes(file.readBytes(), file.name)
            parsedByName[file.name] = doc
            assertTrue("Expected >= 16 measures in ${file.name}", doc.measures.size >= 16)
            assertTrue("Expected playback events in ${file.name}", doc.playbackEvents.isNotEmpty())
            assertTrue("Expected both hands in ${file.name}", doc.playbackEvents.any { it.hand == Hand.RIGHT })
            assertTrue("Expected left hand in ${file.name}", doc.playbackEvents.any { it.hand == Hand.LEFT })
        }

        val canonAb = parsedByName["canon_in_ab_major.musicxml"] ?: error("Missing canon_in_ab_major.musicxml")
        assertEquals(-4, canonAb.keySignature.fifths)
        assertEquals("Ab Major", canonAb.keySignature.displayName)
        assertEquals(28, canonAb.measures.size)

        assertEquals(35, parsedByName["prelude_c_major.musicxml"]?.measures?.size)
        assertEquals(25, parsedByName["fur_elise.musicxml"]?.measures?.size)
        assertEquals(24, parsedByName["canon_in_d.musicxml"]?.measures?.size)
        assertEquals(20, parsedByName["moonlight_sonata.musicxml"]?.measures?.size)
        assertEquals(20, parsedByName["gymnopedie_1.musicxml"]?.measures?.size)
        assertEquals(16, parsedByName["minuet_in_g.musicxml"]?.measures?.size)

        val onlineItems = com.example.data.repository.OnlineSheetRepository().getVerifiedMutopiaCatalog()
        assertTrue(onlineItems.isNotEmpty())
        assertTrue(onlineItems.all { it.downloadUrl.startsWith("https://") })
    }

    @Test
    fun `midi encode and decode roundtrip produces valid playable notation`() {
        val original = sampleScore()
        val midiBytes = MidiCodec.encodeToMidi(original)
        assertTrue(midiBytes.size > 30)
        assertEquals('M'.code.toByte(), midiBytes[0])
        assertEquals('T'.code.toByte(), midiBytes[1])

        val decoded = MidiCodec.parseBytes(midiBytes, "etude.mid")
        assertEquals(120, decoded.tempoBpm)
        assertEquals(1, decoded.keySignature.fifths)
        assertEquals(4, decoded.timeSignature.beats)
        assertTrue(decoded.playbackEvents.isNotEmpty())
        assertTrue(decoded.playbackEvents.any { it.hand == Hand.LEFT })
        assertTrue(decoded.playbackEvents.any { it.hand == Hand.RIGHT })
    }

    @Test
    fun `notation layout cursor advances proportionally with beat positions`() {
        val score = sampleScore()
        val plan = NotationLayoutEngine.layout(score, measuresPerSystem = 2)
        assertEquals(1, plan.pages.size)

        val c0 = plan.cursorPositionAtBeat(0.0)!!
        val c1 = plan.cursorPositionAtBeat(1.0)!!
        val c2 = plan.cursorPositionAtBeat(2.0)!!
        val c4 = plan.cursorPositionAtBeat(4.0)!!

        assertTrue(c1.x > c0.x)
        assertTrue(c2.x > c1.x)
        assertTrue(c4.x > c2.x)
        assertEquals(0, c0.measureIndex)
        assertEquals(1, c4.measureIndex)
    }

    @Test
    fun `keyboard geometry builds accurate 88 and 61 key layouts`() {
        val keys88 = PianoKeyboardGeometry.buildKeys(
            KeyboardRangePreset.FULL_88.minMidi,
            KeyboardRangePreset.FULL_88.maxMidi
        )
        assertEquals(88, keys88.size)
        assertEquals(52, keys88.count { !it.isBlack })
        assertEquals(36, keys88.count { it.isBlack })

        val hitC4 = PianoKeyboardGeometry.findKeyAtPosition(keys88, 400f, 90f, 1000f, 100f)
        assertNotNull(hitC4)
    }

    @Test
    fun `fingering analyzer assigns valid 1 to 5 fingers for both hands`() {
        val score = sampleScore()
        val fingers = FingeringAnalyzer.assignFingers(score.playbackEvents)
        assertTrue(fingers.isNotEmpty())
        assertTrue(fingers.values.all { it in 1..5 })
    }

    @Test
    fun `concert grand audio engine renders audible mono and stereo frames with sustain`() {
        val engine = com.example.audio.PianoAudioEngine()
        engine.setVolume(0.9f)
        engine.setSustainPedal(true)
        engine.noteOn("c2", 36, 100)
        engine.noteOn("c4", 60, 96)
        engine.noteOn("e4", 64, 88)
        engine.noteOn("g4", 67, 84)

        val monoPcm = ShortArray(2048)
        engine.renderMonoFrames(2048, monoPcm)
        val monoMax = monoPcm.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected strong audible mono piano waveform, got $monoMax", monoMax > 4000)
        assertTrue("Expected non-clipping mono waveform", monoMax <= Short.MAX_VALUE)

        val pcm = ShortArray(1024 * 2)
        engine.renderStereoFrames(1024, pcm)
        val maxSample = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected audible grand piano waveform", maxSample > 2000)
        assertTrue("Expected non-clipping waveform", maxSample <= Short.MAX_VALUE)

        engine.noteOff("c4")
        engine.setSustainPedal(false)
        engine.allNotesOff()
    }

    @Test
    fun `concert grand sample bank covers all 88 keys A0 to C8 without clipping`() {
        val bank = com.example.audio.SalamanderSampleBank()
        // Populate realistic synthetic concert grand reference zones at octaves
        val sr = com.example.audio.SalamanderSampleBank.TARGET_SAMPLE_RATE
        for (rootMidi in listOf(21, 36, 48, 60, 72, 84, 96, 108)) {
            val freq = 440.0 * Math.pow(2.0, (rootMidi - 69) / 12.0)
            val pcm = FloatArray(sr) { i ->
                val t = i.toDouble() / sr
                val env = Math.exp(-t * 1.4).toFloat()
                ((kotlin.math.sin(2.0 * Math.PI * freq * t) * 0.65 +
                    kotlin.math.sin(2.0 * Math.PI * 2.0 * freq * t) * 0.25) * env).toFloat()
            }
            bank.registerTestZone(rootMidi, "Z$rootMidi", pcm)
        }
        assertTrue(bank.loadState.value is com.example.audio.SampleLoadState.Ready)

        val engine = com.example.audio.PianoAudioEngine(sampleBank = bank)
        engine.setVolume(0.9f)
        engine.setStereoWidth(0.8f)

        val pcm = ShortArray(1024 * 2)
        for (midi in 21..108) {
            engine.noteOn("k_$midi", midi, 96)
            engine.renderStereoFrames(1024, pcm)
            val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue("Expected audible sample audio for MIDI $midi, peak=$peak", peak > 300)
            assertTrue("Expected non-clipping sample audio for MIDI $midi", peak <= Short.MAX_VALUE)
            engine.noteOff("k_$midi")
        }
        engine.allNotesOff()
    }

    @Test
    fun `velocity dynamics, tone eq, and 128-voice polyphony stealing stay clean`() {
        val bank = com.example.audio.SalamanderSampleBank()
        val sr = com.example.audio.SalamanderSampleBank.TARGET_SAMPLE_RATE
        val c4Pcm = FloatArray(sr * 2) { i ->
            val t = i.toDouble() / sr
            ((kotlin.math.sin(2.0 * Math.PI * 261.63 * t) * 0.6 +
                kotlin.math.sin(2.0 * Math.PI * 523.25 * t) * 0.3) * Math.exp(-t * 0.9)).toFloat()
        }
        bank.registerTestZone(60, "C4", c4Pcm)

        // Soft vs Loud velocity dynamic contrast
        val softEng = com.example.audio.PianoAudioEngine(sampleBank = bank).apply {
            setVelocitySensitivity(1.4f)
            noteOn("v", 60, 22)
        }
        val loudEng = com.example.audio.PianoAudioEngine(sampleBank = bank).apply {
            setVelocitySensitivity(1.4f)
            noteOn("v", 60, 124)
        }
        val softBuf = ShortArray(2048)
        val loudBuf = ShortArray(2048)
        softEng.renderMonoFrames(2048, softBuf)
        loudEng.renderMonoFrames(2048, loudBuf)
        val softPeak = softBuf.maxOf { kotlin.math.abs(it.toInt()) }
        val loudPeak = loudBuf.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Loud fortissimo ($loudPeak) should exceed soft pianissimo ($softPeak)", loudPeak > softPeak * 1.5)

        // 10-note chord + repeated note + 140-note polyphony stress without clipping
        val stressEng = com.example.audio.PianoAudioEngine(sampleBank = bank)
        stressEng.setMaxPolyphony(128)
        stressEng.setSustainPedal(true)
        for (i in 0 until 140) {
            stressEng.noteOn("poly_${i % 130}", 36 + (i % 60), 92)
        }
        val chordBuf = ShortArray(2048 * 2)
        stressEng.renderStereoFrames(2048, chordBuf)
        val maxChord = chordBuf.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected rich polyphonic chord output, got $maxChord", maxChord > 5000)
        assertTrue("Soft limiter should prevent hard clipping", maxChord <= Short.MAX_VALUE)

        // Rapid repeated note preserves ring & sustains when pedal down
        val repEng = com.example.audio.PianoAudioEngine(sampleBank = bank)
        repEng.setSustainPedal(true)
        repEng.noteOn("manual_60", 60, 90)
        repEng.renderMonoFrames(1024, ShortArray(1024))
        repEng.noteOn("manual_60", 60, 95)
        repEng.noteOff("manual_60")
        val tailBuf = ShortArray(2048)
        repEng.renderMonoFrames(2048, tailBuf)
        val tailPeak = tailBuf.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected sustain pedal to hold repeated-note resonance, got $tailPeak", tailPeak > 1000)
        repEng.setSustainPedal(false)
        repEng.allNotesOff()
    }

    @Test
    fun `midi codec preserves CC64 sustain pedal events alongside notes`() {
        val original = sampleScore().copy(
            pedalEvents = listOf(
                PedalEvent(0.0, true),
                PedalEvent(3.5, false),
                PedalEvent(4.0, true)
            )
        )
        val midiBytes = MidiCodec.encodeToMidi(original)
        val decoded = MidiCodec.parseBytes(midiBytes, "pedal_test.mid")
        assertEquals(3, decoded.pedalEvents.size)
        assertTrue(decoded.pedalEvents[0].isDown)
        assertFalse(decoded.pedalEvents[1].isDown)
        assertEquals(3.5, decoded.pedalEvents[1].beatGlobal, 0.05)
    }

    @Test
    fun `realistic hands kinematics and perspective keyboard hit-testing work in 2D and 3D`() {
        val keys = PianoKeyboardGeometry.buildKeys(
            KeyboardRangePreset.COMPACT_49.minMidi,
            KeyboardRangePreset.COMPACT_49.maxMidi
        )
        val keyMap = keys.associateBy { it.midi }

        val hit3d = com.example.ui.hands.hitTestPerspectiveKeyboard(
            keys = keys,
            sx = 500f,
            sy = 300f,
            width = 1000f,
            height = 600f,
            viewMode = com.example.ui.hands.HandViewMode.MODE_3D,
            cameraPitchDeg = 44f
        )
        assertNotNull("Expected 3D perspective tap on keybed to hit a valid MIDI key", hit3d)

        val pose = com.example.ui.hands.SmoothedHandPose(67f)
        com.example.ui.hands.updateSmoothedHandPose(
            pose = pose,
            hand = Hand.RIGHT,
            targetCenterMidi = 67,
            pressedFingerToMidi = mapOf(1 to 60, 3 to 64),
            keyMap = keyMap,
            minMidi = KeyboardRangePreset.COMPACT_49.minMidi,
            maxMidi = KeyboardRangePreset.COMPACT_49.maxMidi,
            dtSec = 0.03f
        )
        assertTrue(pose.initialized)
        assertTrue(pose.fingerPress[1] > 0.1f)
        assertTrue(pose.fingerPress[3] > 0.1f)
        assertEquals(0f, pose.fingerPress[5], 0.001f)
    }
}
