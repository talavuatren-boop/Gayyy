package com.example.music.xml

import com.example.music.model.*
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

object MusicXmlParser {

    fun parseBytes(
        bytes: ByteArray,
        fileName: String,
        scoreId: String = UUID.randomUUID().toString(),
        genre: String = "Imported",
        difficulty: String = "Custom"
    ): ScoreDocument {
        val xmlString = if (fileName.endsWith(".mxl", ignoreCase = true) || isZipHeader(bytes)) {
            extractXmlFromMxl(bytes)
        } else {
            bytes.toString(Charsets.UTF_8)
        }
        return parseXmlString(
            xml = xmlString,
            fallbackTitle = fileName.substringBeforeLast('.').replace('_', ' '),
            scoreId = scoreId,
            genre = genre,
            difficulty = difficulty
        )
    }

    private fun isZipHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    }

    private fun extractXmlFromMxl(bytes: ByteArray): String {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val containerBytes = entries["META-INF/container.xml"]
        if (containerBytes != null) {
            val containerXml = containerBytes.toString(Charsets.UTF_8)
            val match = Regex("full-path\\s*=\\s*\"([^\"]+)\"").find(containerXml)
            val rootPath = match?.groupValues?.getOrNull(1)
            if (rootPath != null && entries.containsKey(rootPath)) {
                return entries[rootPath]!!.toString(Charsets.UTF_8)
            }
        }
        val xmlEntry = entries.entries.firstOrNull {
            !it.key.startsWith("META-INF") &&
                (it.key.endsWith(".xml", ignoreCase = true) || it.key.endsWith(".musicxml", ignoreCase = true))
        } ?: throw IllegalArgumentException("No MusicXML document found inside .mxl archive")
        return xmlEntry.value.toString(Charsets.UTF_8)
    }

    fun parseStream(
        inputStream: InputStream,
        fallbackTitle: String,
        scoreId: String = UUID.randomUUID().toString(),
        genre: String = "Classical",
        difficulty: String = "Intermediate"
    ): ScoreDocument {
        return parseXmlString(
            xml = inputStream.bufferedReader(Charsets.UTF_8).readText(),
            fallbackTitle = fallbackTitle,
            scoreId = scoreId,
            genre = genre,
            difficulty = difficulty
        )
    }

    fun parseXmlString(
        xml: String,
        fallbackTitle: String = "Untitled Score",
        scoreId: String = UUID.randomUUID().toString(),
        genre: String = "Classical",
        difficulty: String = "Intermediate"
    ): ScoreDocument {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
        val doc = builder.parse(InputSource(StringReader(xml)))
        val root = doc.documentElement

        val workTitle = root.firstChildElement("work")?.firstChildElement("work-title")?.textContent?.trim()
        val movementTitle = root.firstChildElement("movement-title")?.textContent?.trim()
        var composer: String? = null
        root.firstChildElement("identification")?.childElements("creator")?.forEach { creatorEl ->
            val type = creatorEl.getAttribute("type")
            val text = creatorEl.textContent?.trim().orEmpty()
            if ((type == "composer" || composer == null) && text.isNotEmpty()) {
                composer = text
            }
        }

        var globalKey = KeySignature()
        var globalTime = TimeSignature()
        var globalTempo = 100
        var hasSetGlobalKey = false
        var hasSetGlobalTime = false
        var hasSetGlobalTempo = false

        val measureOrder = mutableListOf<Int>()
        val measureNotesMap = linkedMapOf<Int, MutableList<ScoreNote>>()
        val measureMetaMap = linkedMapOf<Int, MeasureMeta>()
        val rawPedals = mutableListOf<RawPedal>()
        var noteIdCounter = 0

        val partElements = root.childElements("part")
        partElements.forEachIndexed { partIndex, partEl ->
            var currentDivisions = 1
            var currentStaves = 1
            var activeKey = globalKey

            partEl.childElements("measure").forEachIndexed { mIdx, measureEl ->
                val numStr = measureEl.getAttribute("number")
                val measureNum = numStr.toIntOrNull() ?: (mIdx + 1)
                if (!measureNotesMap.containsKey(measureNum)) {
                    measureOrder.add(measureNum)
                    measureNotesMap[measureNum] = mutableListOf()
                    measureMetaMap[measureNum] = MeasureMeta()
                } else {
                    measureMetaMap[measureNum]?.keySignature?.let { activeKey = it }
                }

                var cursorTicks = 0
                var lastNoteStartTicks = 0

                val children = measureEl.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i)
                    if (node.nodeType != Node.ELEMENT_NODE) continue
                    val el = node as Element
                    when (el.tagName) {
                        "attributes" -> {
                            el.firstChildElement("divisions")?.textContent?.trim()?.toIntOrNull()?.let {
                                if (it > 0) currentDivisions = it
                            }
                            el.firstChildElement("staves")?.textContent?.trim()?.toIntOrNull()?.let {
                                if (it > 0) currentStaves = it
                            }
                            el.firstChildElement("key")?.let { keyEl ->
                                val fifths = keyEl.firstChildElement("fifths")?.textContent?.trim()?.toIntOrNull()
                                val mode = keyEl.firstChildElement("mode")?.textContent?.trim()?.ifEmpty { "major" } ?: "major"
                                if (fifths != null) {
                                    val k = KeySignature(fifths.coerceIn(-7, 7), mode)
                                    if (!hasSetGlobalKey) {
                                        globalKey = k
                                        hasSetGlobalKey = true
                                    }
                                    activeKey = k
                                    measureMetaMap[measureNum]?.keySignature = k
                                }
                            }
                            el.firstChildElement("time")?.let { timeEl ->
                                val beats = timeEl.firstChildElement("beats")?.textContent?.trim()?.toIntOrNull()
                                val beatType = timeEl.firstChildElement("beat-type")?.textContent?.trim()?.toIntOrNull()
                                if (beats != null && beatType != null) {
                                    val t = TimeSignature(beats, beatType)
                                    if (!hasSetGlobalTime) {
                                        globalTime = t
                                        hasSetGlobalTime = true
                                    }
                                    measureMetaMap[measureNum]?.timeSignature = t
                                }
                            }
                        }
                        "direction" -> {
                            val dirTypeEl = el.firstChildElement("direction-type")
                            val soundTempo = el.firstChildElement("sound")
                                ?.getAttribute("tempo")?.toDoubleOrNull()?.toInt()
                            val metroTempo = dirTypeEl
                                ?.firstChildElement("metronome")
                                ?.firstChildElement("per-minute")
                                ?.textContent?.trim()?.toDoubleOrNull()?.toInt()
                            val tempo = soundTempo ?: metroTempo
                            if (tempo != null && tempo in 20..300) {
                                if (!hasSetGlobalTempo) {
                                    globalTempo = tempo
                                    hasSetGlobalTempo = true
                                }
                                measureMetaMap[measureNum]?.tempoBpm = tempo
                            }

                            val offsetTicks = el.firstChildElement("offset")?.textContent?.trim()?.toIntOrNull() ?: 0
                            val div = currentDivisions.coerceAtLeast(1).toDouble()
                            val dirBeat = ((cursorTicks + offsetTicks).coerceAtLeast(0)) / div

                            // Check <pedal type="start|stop|change|continue"/>
                            val pedalEl = dirTypeEl?.firstChildElement("pedal")
                            if (pedalEl != null) {
                                val pTypeAttr = pedalEl.getAttribute("type").lowercase()
                                val attrStr = buildString {
                                    append(pedalEl.getAttribute("line"))
                                    append(' ')
                                    append(pedalEl.getAttribute("sign"))
                                    append(' ')
                                    append(pedalEl.getAttribute("sostenuto"))
                                    append(' ')
                                    append(pedalEl.getAttribute("soft"))
                                    append(' ')
                                    append(el.getAttribute("type"))
                                }.lowercase()
                                val resolvedType = when {
                                    "sost" in attrStr || pedalEl.getAttribute("sostenuto") == "yes" -> PedalType.SOSTENUTO
                                    "soft" in attrStr || "una" in attrStr || pedalEl.getAttribute("soft") == "yes" -> PedalType.UNA_CORDA
                                    else -> PedalType.SUSTAIN
                                }
                                when (pTypeAttr) {
                                    "start", "sostenuto" -> rawPedals.add(RawPedal(measureNum, dirBeat, isDown = true, resolvedType))
                                    "stop" -> rawPedals.add(RawPedal(measureNum, dirBeat, isDown = false, resolvedType))
                                    "change", "discontinue" -> {
                                        rawPedals.add(RawPedal(measureNum, (dirBeat - 0.01).coerceAtLeast(0.0), isDown = false, resolvedType))
                                        if (pTypeAttr == "change") {
                                            rawPedals.add(RawPedal(measureNum, dirBeat, isDown = true, resolvedType))
                                        }
                                    }
                                }
                            } else {
                                // Check <words> for pedal text markings (Ped., *, Sost., una corda, tre corde)
                                val wordsText = dirTypeEl?.firstChildElement("words")?.textContent?.trim()?.lowercase().orEmpty()
                                when {
                                    wordsText.contains("una corda") || wordsText.contains("con sordino") ->
                                        rawPedals.add(RawPedal(measureNum, dirBeat, isDown = true, PedalType.UNA_CORDA))
                                    wordsText.contains("tre corde") || wordsText.contains("senza sordino") ->
                                        rawPedals.add(RawPedal(measureNum, dirBeat, isDown = false, PedalType.UNA_CORDA))
                                    wordsText.contains("sost.") || wordsText.contains("sostenuto") ->
                                        rawPedals.add(RawPedal(measureNum, dirBeat, isDown = true, PedalType.SOSTENUTO))
                                    wordsText == "ped." || wordsText == "ped" ->
                                        rawPedals.add(RawPedal(measureNum, dirBeat, isDown = true, PedalType.SUSTAIN))
                                    wordsText == "*" ->
                                        rawPedals.add(RawPedal(measureNum, dirBeat, isDown = false, PedalType.SUSTAIN))
                                }
                            }
                        }
                        "sound" -> {
                            val tempo = el.getAttribute("tempo").toDoubleOrNull()?.toInt()
                            if (tempo != null && tempo in 20..300) {
                                if (!hasSetGlobalTempo) {
                                    globalTempo = tempo
                                    hasSetGlobalTempo = true
                                }
                                measureMetaMap[measureNum]?.tempoBpm = tempo
                            }
                            // MIDI damper attributes on <sound damper-pedal="yes|no"/>
                            when (el.getAttribute("damper-pedal").lowercase()) {
                                "yes", "127" -> rawPedals.add(
                                    RawPedal(measureNum, cursorTicks / currentDivisions.coerceAtLeast(1).toDouble(), true, PedalType.SUSTAIN)
                                )
                                "no", "0" -> rawPedals.add(
                                    RawPedal(measureNum, cursorTicks / currentDivisions.coerceAtLeast(1).toDouble(), false, PedalType.SUSTAIN)
                                )
                            }
                        }
                        "backup" -> {
                            val dur = el.firstChildElement("duration")?.textContent?.trim()?.toIntOrNull() ?: 0
                            cursorTicks = (cursorTicks - dur).coerceAtLeast(0)
                        }
                        "forward" -> {
                            val dur = el.firstChildElement("duration")?.textContent?.trim()?.toIntOrNull() ?: 0
                            cursorTicks += dur
                        }
                        "note" -> {
                            val isChord = el.firstChildElement("chord") != null
                            val isGrace = el.firstChildElement("grace") != null
                            val isRestAttr = el.firstChildElement("rest") != null
                            val pitchEl = el.firstChildElement("pitch")
                            val pitch = if (!isRestAttr && pitchEl != null) {
                                val step = pitchEl.firstChildElement("step")?.textContent?.trim()?.firstOrNull()
                                val alter = pitchEl.firstChildElement("alter")?.textContent?.trim()?.toDoubleOrNull()?.toInt() ?: 0
                                val octave = pitchEl.firstChildElement("octave")?.textContent?.trim()?.toIntOrNull() ?: 4
                                if (step != null) Pitch(step = step, alter = alter, octave = octave) else null
                            } else null

                            val durTicks = el.firstChildElement("duration")?.textContent?.trim()?.toIntOrNull() ?: 1
                            val voice = el.firstChildElement("voice")?.textContent?.trim()?.toIntOrNull() ?: 1
                            val staff = el.firstChildElement("staff")?.textContent?.trim()?.toIntOrNull() ?: 1
                            val typeText = el.firstChildElement("type")?.textContent?.trim()
                            val dotted = el.firstChildElement("dot") != null

                            var tieStart = false
                            var tieStop = false
                            el.childElements("tie").forEach { tieEl ->
                                when (tieEl.getAttribute("type").lowercase()) {
                                    "start" -> tieStart = true
                                    "stop" -> tieStop = true
                                }
                            }

                            val accText = el.firstChildElement("accidental")?.textContent?.trim()?.lowercase()
                            val explicitAcc = when (accText) {
                                "sharp" -> Accidental.SHARP
                                "flat" -> Accidental.FLAT
                                "natural" -> Accidental.NATURAL
                                "double-sharp", "sharp-sharp" -> Accidental.DOUBLE_SHARP
                                "flat-flat" -> Accidental.DOUBLE_FLAT
                                else -> null
                            }
                            val finger = el.firstChildElement("notations")
                                ?.firstChildElement("technical")
                                ?.firstChildElement("fingering")
                                ?.textContent?.trim()?.toIntOrNull()?.takeIf { it in 1..5 }

                            val div = currentDivisions.coerceAtLeast(1).toDouble()
                            val startTicks = if (isChord) lastNoteStartTicks else cursorTicks
                            if (!isChord) {
                                lastNoteStartTicks = startTicks
                                if (!isGrace) cursorTicks += durTicks
                            }

                            val startBeat = snapBeat(startTicks / div)
                            val durBeats = if (isGrace) 0.125 else (durTicks / div).coerceAtLeast(0.125)
                            val noteType = if (typeText != null) NoteType.fromXml(typeText) else NoteType.fromDurationBeats(durBeats).first

                            val hand = when {
                                currentStaves >= 2 -> if (staff == 2) Hand.LEFT else Hand.RIGHT
                                partIndex >= 1 -> Hand.LEFT
                                pitch != null && pitch.midiNumber < 60 -> Hand.LEFT
                                else -> Hand.RIGHT
                            }
                            val finalStaff = if (hand == Hand.RIGHT) 1 else 2
                            val acc = explicitAcc ?: inferExplicitAccidental(
                                pitch = pitch,
                                key = activeKey
                            )

                            measureNotesMap[measureNum]?.add(
                                ScoreNote(
                                    id = "${scoreId}_m${measureNum}_n${noteIdCounter++}",
                                    pitch = pitch,
                                    isRest = isRestAttr || pitch == null,
                                    hand = hand,
                                    staff = finalStaff,
                                    voice = voice,
                                    startBeatInMeasure = startBeat,
                                    durationBeats = durBeats,
                                    noteType = noteType,
                                    dotted = dotted,
                                    accidental = acc,
                                    tieStart = tieStart,
                                    tieStop = tieStop,
                                    chordWithPrevious = isChord,
                                    finger = finger
                                )
                            )
                        }
                    }
                }
            }
        }

        val measures = measureOrder.map { num ->
            val meta = measureMetaMap[num]
            val notes = (measureNotesMap[num] ?: emptyList())
                .sortedWith(compareBy({ it.startBeatInMeasure }, { it.staff }, { -(it.pitch?.midiNumber ?: 0) }))
            ScoreMeasure(
                number = num,
                notes = notes,
                keySignature = meta?.keySignature,
                timeSignature = meta?.timeSignature,
                tempoBpm = meta?.tempoBpm
            )
        }

        // Convert raw per-measure pedal cues into global beat positions using the computed timeline
        val measureStartBeats = mutableMapOf<Int, Double>()
        var beatAcc = 0.0
        var activeTs = globalTime
        for (m in measures) {
            m.timeSignature?.let { activeTs = it }
            measureStartBeats[m.number] = beatAcc
            beatAcc += activeTs.measureQuarterBeats
        }
        val pedalEvents = rawPedals.mapNotNull { rp ->
            val mStart = measureStartBeats[rp.measureNumber] ?: return@mapNotNull null
            PedalEvent(
                beatGlobal = (mStart + rp.beatInMeasure).coerceAtLeast(0.0),
                isDown = rp.isDown,
                pedalType = rp.pedalType
            )
        }.sortedWith(compareBy({ it.beatGlobal }, { if (it.isDown) 1 else 0 }))

        val finalTitle = listOfNotNull(workTitle, movementTitle)
            .firstOrNull { it.isNotBlank() } ?: fallbackTitle.ifBlank { "Untitled Score" }

        return ScoreDocument(
            id = scoreId,
            title = finalTitle,
            composer = composer?.ifBlank { "Unknown Composer" } ?: "Unknown Composer",
            genre = genre,
            difficulty = difficulty,
            keySignature = globalKey,
            timeSignature = globalTime,
            tempoBpm = globalTempo,
            measures = measures,
            pedalEvents = pedalEvents,
            sourceFormat = ScoreFormat.MUSIC_XML,
            isEditable = true,
            pageCount = ((measures.size + 11) / 12).coerceAtLeast(1)
        )
    }

    private fun inferExplicitAccidental(pitch: Pitch?, key: KeySignature): Accidental {
        if (pitch == null) return Accidental.NONE
        val keyAlter = key.keyAlterForStep(pitch.step)
        return if (pitch.alter != keyAlter) {
            when (pitch.alter) {
                1 -> Accidental.SHARP
                -1 -> Accidental.FLAT
                0 -> Accidental.NATURAL
                2 -> Accidental.DOUBLE_SHARP
                -2 -> Accidental.DOUBLE_FLAT
                else -> Accidental.NONE
            }
        } else {
            Accidental.NONE
        }
    }

    private fun Element.firstChildElement(tag: String): Element? {
        val children = childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && (n as Element).tagName == tag) return n
        }
        return null
    }

    private fun Element.childElements(tag: String): List<Element> {
        val list = mutableListOf<Element>()
        val children = childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && (n as Element).tagName == tag) list.add(n)
        }
        return list
    }

    private data class MeasureMeta(
        var keySignature: KeySignature? = null,
        var timeSignature: TimeSignature? = null,
        var tempoBpm: Int? = null
    )

    private data class RawPedal(
        val measureNumber: Int,
        val beatInMeasure: Double,
        val isDown: Boolean,
        val pedalType: PedalType
    )
}
