package com.example.data.repository

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.example.data.local.ScoreDao
import com.example.data.local.ScoreEntity
import com.example.music.midi.MidiCodec
import com.example.music.model.*
import com.example.music.pdf.ScorePdfExporter
import com.example.music.xml.MusicXmlParser
import com.example.music.xml.MusicXmlSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class LoadedScoreContent {
    data class Notation(val score: ScoreDocument, val entity: ScoreEntity) : LoadedScoreContent()
    data class PdfReference(val file: File, val entity: ScoreEntity) : LoadedScoreContent()
    data class ImageReference(val file: File, val entity: ScoreEntity) : LoadedScoreContent()
}

class ScoreRepository(
    private val context: Context,
    private val dao: ScoreDao
) {
    val allScores: Flow<List<ScoreEntity>> = dao.observeAllScores()

    private val libraryDir: File
        get() = File(context.filesDir, "library_files").apply { if (!exists()) mkdirs() }

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.deleteById("beethoven_sonata_ab_op26")
        val seededTemplates = listOf(
            ScoreEntity(
                id = "patchubun_sonata_ab",
                title = "Sonata in Ab Major, Op. 18 No. 1",
                composer = "Patchubun",
                genre = "Classical",
                difficulty = "Advanced",
                keyLabel = "Ab Major",
                timeLabel = "4/4",
                tempoBpm = 140,
                measureCount = 32,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/patchubun_sonata_ab.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 4_000,
                createdAt = now - 90_000
            ),
            ScoreEntity(
                id = "yiruma_river_flows",
                title = "River Flows In You",
                composer = "Yiruma",
                genre = "Piano Arrangements",
                difficulty = "Intermediate",
                keyLabel = "A Major",
                timeLabel = "4/4",
                tempoBpm = 65,
                measureCount = 45,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/river_flows_in_you.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 6_000,
                createdAt = now - 85_000
            ),
            ScoreEntity(
                id = "mozart_turkish_march",
                title = "Rondo Alla Turca (Turkish March), K.331",
                composer = "Wolfgang Amadeus Mozart",
                genre = "Classical",
                difficulty = "Intermediate",
                keyLabel = "A Minor",
                timeLabel = "2/4",
                tempoBpm = 120,
                measureCount = 135,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/turkish_march.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 8_000,
                createdAt = now - 80_000
            ),
            ScoreEntity(
                id = "beethoven_fur_elise",
                title = "Für Elise, WoO 59 (Full Urtext)",
                composer = "Ludwig van Beethoven",
                genre = "Classical",
                difficulty = "Intermediate",
                keyLabel = "A Minor",
                timeLabel = "3/8",
                tempoBpm = 80,
                measureCount = 106,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/fur_elise.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 10_000,
                createdAt = now - 75_000
            ),
            ScoreEntity(
                id = "beethoven_ode_to_joy",
                title = "Ode To Joy (Piano Arranged)",
                composer = "Ludwig van Beethoven · arr. S. Odamaki",
                genre = "Piano Arrangements",
                difficulty = "Intermediate",
                keyLabel = "D Major",
                timeLabel = "4/4",
                tempoBpm = 110,
                measureCount = 82,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/ode_to_joy_arranged.musicxml",
                isFavorite = false,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 12_000,
                createdAt = now - 70_000
            ),
            ScoreEntity(
                id = "bach_prelude_c",
                title = "Prelude in C Major, BWV 846",
                composer = "Johann Sebastian Bach",
                genre = "Classical",
                difficulty = "Intermediate",
                keyLabel = "C Major",
                timeLabel = "4/4",
                tempoBpm = 80,
                measureCount = 35,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/prelude_c_major.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 15_000,
                createdAt = now - 65_000
            ),
            ScoreEntity(
                id = "pachelbel_canon_ab",
                title = "Canon in A-flat Major",
                composer = "Johann Pachelbel (arr. in Ab Major)",
                genre = "Piano Arrangements",
                difficulty = "Intermediate",
                keyLabel = "Ab Major",
                timeLabel = "4/4",
                tempoBpm = 74,
                measureCount = 32,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/canon_in_ab_major.musicxml",
                isFavorite = true,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = now - 18_000,
                createdAt = now - 55_000
            ),
            ScoreEntity(
                id = "beethoven_moonlight",
                title = "Moonlight Sonata, Op. 27 No. 2",
                composer = "Ludwig van Beethoven",
                genre = "Classical",
                difficulty = "Intermediate",
                keyLabel = "C# Minor",
                timeLabel = "4/4",
                tempoBpm = 58,
                measureCount = 36,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/moonlight_sonata.musicxml",
                isFavorite = false,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = 0L,
                createdAt = now - 40_000
            ),
            ScoreEntity(
                id = "satie_gymnopedie_1",
                title = "Gymnopédie No. 1",
                composer = "Erik Satie",
                genre = "Ballads",
                difficulty = "Beginner",
                keyLabel = "D Major",
                timeLabel = "3/4",
                tempoBpm = 76,
                measureCount = 39,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/gymnopedie_1.musicxml",
                isFavorite = false,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = 0L,
                createdAt = now - 30_000
            ),
            ScoreEntity(
                id = "petzold_minuet_g",
                title = "Minuet in G Major, BWV Anh. 114",
                composer = "Christian Petzold / J.S. Bach",
                genre = "Classical",
                difficulty = "Beginner",
                keyLabel = "G Major",
                timeLabel = "3/4",
                tempoBpm = 112,
                measureCount = 32,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/minuet_in_g.musicxml",
                isFavorite = false,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = 0L,
                createdAt = now - 20_000
            ),
            ScoreEntity(
                id = "pachelbel_canon_d",
                title = "Canon in D (Piano Arrangement)",
                composer = "Johann Pachelbel",
                genre = "Piano Arrangements",
                difficulty = "Intermediate",
                keyLabel = "D Major",
                timeLabel = "4/4",
                tempoBpm = 76,
                measureCount = 32,
                sourceFormat = ScoreFormat.MUSIC_XML.name,
                storageType = "ASSET",
                storagePath = "scores/canon_in_d.musicxml",
                isFavorite = false,
                isPersonal = false,
                isPublicDomain = true,
                lastOpenedAt = 0L,
                createdAt = now - 10_000
            )
        )

        // Preserve user favorites/opened timestamps while ensuring new & expanded asset scores appear
        val resolved = seededTemplates.map { tpl ->
            val existing = dao.getScoreById(tpl.id)
            if (existing == null) {
                tpl
            } else if (existing.storageType == "ASSET") {
                tpl.copy(
                    isFavorite = existing.isFavorite,
                    lastOpenedAt = existing.lastOpenedAt,
                    createdAt = existing.createdAt
                )
            } else {
                existing
            }
        }
        resolved.forEach { dao.upsertScore(it) }
    }

    suspend fun toggleFavorite(id: String, current: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(id, !current)
    }

    suspend fun deletePersonalScore(id: String) = withContext(Dispatchers.IO) {
        val entity = dao.getScoreById(id) ?: return@withContext
        if (entity.storageType == "FILE") {
            runCatching { File(entity.storagePath).delete() }
        }
        dao.deleteById(id)
    }

    suspend fun loadScore(id: String): LoadedScoreContent = withContext(Dispatchers.IO) {
        val entity = dao.getScoreById(id) ?: throw IllegalArgumentException("Score not found: $id")
        dao.markOpened(id, System.currentTimeMillis())

        when (entity.sourceFormat) {
            ScoreFormat.PDF_REFERENCE.name -> {
                val file = File(entity.storagePath)
                if (!file.exists()) throw IllegalStateException("PDF file missing on disk")
                LoadedScoreContent.PdfReference(file, entity)
            }
            ScoreFormat.IMAGE_REFERENCE.name -> {
                val file = File(entity.storagePath)
                if (!file.exists()) throw IllegalStateException("Image file missing on disk")
                LoadedScoreContent.ImageReference(file, entity)
            }
            ScoreFormat.MIDI.name -> {
                val bytes = readEntityBytes(entity)
                val doc = MidiCodec.parseBytes(bytes, entity.title + ".mid", scoreId = entity.id).copy(
                    title = entity.title,
                    composer = entity.composer,
                    genre = entity.genre,
                    difficulty = entity.difficulty
                )
                LoadedScoreContent.Notation(doc, entity)
            }
            else -> {
                val bytes = readEntityBytes(entity)
                val doc = MusicXmlParser.parseBytes(
                    bytes = bytes,
                    fileName = entity.storagePath.substringAfterLast('/'),
                    scoreId = entity.id,
                    genre = entity.genre,
                    difficulty = entity.difficulty
                ).copy(
                    title = entity.title,
                    composer = entity.composer
                )
                LoadedScoreContent.Notation(doc, entity)
            }
        }
    }

    private fun readEntityBytes(entity: ScoreEntity): ByteArray {
        return if (entity.storageType == "ASSET") {
            context.assets.open(entity.storagePath).use { it.readBytes() }
        } else {
            File(entity.storagePath).readBytes()
        }
    }

    suspend fun saveEditedScore(doc: ScoreDocument): ScoreEntity = withContext(Dispatchers.IO) {
        val existing = dao.getScoreById(doc.id)
        val xmlString = MusicXmlSerializer.serialize(doc)
        val outFile = if (existing?.storageType == "FILE" && existing.sourceFormat == ScoreFormat.MUSIC_XML.name) {
            File(existing.storagePath)
        } else {
            File(libraryDir, "${doc.id}.musicxml")
        }
        outFile.writeText(xmlString, Charsets.UTF_8)

        val updated = ScoreEntity(
            id = doc.id,
            title = doc.title,
            composer = doc.composer,
            genre = doc.genre,
            difficulty = doc.difficulty,
            keyLabel = doc.keySignature.displayName,
            timeLabel = doc.timeSignature.displayName,
            tempoBpm = doc.tempoBpm,
            measureCount = doc.measures.size,
            sourceFormat = ScoreFormat.MUSIC_XML.name,
            storageType = "FILE",
            storagePath = outFile.absolutePath,
            isFavorite = existing?.isFavorite ?: false,
            isPersonal = true,
            isPublicDomain = existing?.isPublicDomain ?: false,
            lastOpenedAt = System.currentTimeMillis(),
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        dao.upsertScore(updated)
        updated
    }

    suspend fun createBlankScore(title: String = "Untitled Composition"): ScoreEntity = withContext(Dispatchers.IO) {
        val id = "custom_${UUID.randomUUID().toString().take(8)}"
        val blankMeasures = (1..4).map { num ->
            ScoreMeasure(
                number = num,
                notes = listOf(
                    ScoreNote(
                        id = "${id}_m${num}_r_rest",
                        pitch = null,
                        isRest = true,
                        hand = Hand.RIGHT,
                        staff = 1,
                        voice = 1,
                        startBeatInMeasure = 0.0,
                        durationBeats = 4.0,
                        noteType = NoteType.WHOLE
                    ),
                    ScoreNote(
                        id = "${id}_m${num}_l_rest",
                        pitch = null,
                        isRest = true,
                        hand = Hand.LEFT,
                        staff = 2,
                        voice = 2,
                        startBeatInMeasure = 0.0,
                        durationBeats = 4.0,
                        noteType = NoteType.WHOLE
                    )
                )
            )
        }
        val doc = ScoreDocument(
            id = id,
            title = title,
            composer = "Personal Studio",
            genre = "Piano Arrangements",
            difficulty = "Custom",
            keySignature = KeySignature(0, "major"),
            timeSignature = TimeSignature(4, 4),
            tempoBpm = 100,
            measures = blankMeasures,
            sourceFormat = ScoreFormat.MUSIC_XML,
            isEditable = true
        )
        saveEditedScore(doc)
    }

    suspend fun importDocumentFromUri(uri: Uri): ScoreEntity = withContext(Dispatchers.IO) {
        val fileName = resolveFileName(uri) ?: "imported_score"
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val maxBytes = 48 * 1024 * 1024
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("File exceeds maximum 48 MB import size.")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("Unable to read selected file")
        importBytes(bytes = bytes, fileName = fileName, mime = mime)
    }

    suspend fun importDownloadedBytes(
        bytes: ByteArray,
        fileName: String,
        customTitle: String? = null,
        customComposer: String? = null,
        customGenre: String? = null
    ): ScoreEntity = withContext(Dispatchers.IO) {
        if (bytes.size > 48 * 1024 * 1024) {
            throw IllegalArgumentException("Downloaded file exceeds maximum 48 MB import size.")
        }
        importBytes(
            bytes = bytes,
            fileName = fileName,
            mime = "",
            customTitle = customTitle,
            customComposer = customComposer,
            customGenre = customGenre
        )
    }

    suspend fun exportScoreToPdfBytes(doc: ScoreDocument): ByteArray = withContext(Dispatchers.IO) {
        ScorePdfExporter.exportToPdfBytes(doc, context)
    }

    private suspend fun importBytes(
        bytes: ByteArray,
        fileName: String,
        mime: String,
        customTitle: String? = null,
        customComposer: String? = null,
        customGenre: String? = null
    ): ScoreEntity {
        if (bytes.isEmpty()) throw IllegalArgumentException("Selected file is empty")
        if (bytes.size > 48 * 1024 * 1024) throw IllegalArgumentException("File exceeds 48 MB limit")

        val ext = fileName.substringAfterLast('.', "").lowercase()
        val id = "imp_${UUID.randomUUID().toString().take(8)}"
        val isPdf = ext == "pdf" || mime.contains("pdf") || isPdfBytes(bytes)
        val isImage = ext in listOf("png", "jpg", "jpeg", "webp") || mime.startsWith("image/")
        val isMidi = ext in listOf("mid", "midi") || mime.contains("midi") || isMidiBytes(bytes)
        val isXml = ext in listOf("xml", "musicxml", "mxl") || mime.contains("xml") || mime.contains("musicxml") || isMxlZipBytes(bytes, ext)

        return when {
            isPdf -> {
                val dest = File(libraryDir, "$id.pdf")
                dest.writeBytes(bytes)
                val pages = countPdfPages(dest)
                val resolvedTitle = customTitle?.takeIf { it.isNotBlank() }
                    ?: fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim().ifBlank { "PDF Sheet" }
                val entity = ScoreEntity(
                    id = id,
                    title = resolvedTitle,
                    composer = customComposer?.takeIf { it.isNotBlank() } ?: "PDF Sheet Music",
                    genre = customGenre?.takeIf { it.isNotBlank() } ?: "Personal",
                    difficulty = "Reference",
                    keyLabel = "${pages}p PDF",
                    timeLabel = "PDF",
                    tempoBpm = 100,
                    measureCount = pages,
                    sourceFormat = ScoreFormat.PDF_REFERENCE.name,
                    storageType = "FILE",
                    storagePath = dest.absolutePath,
                    isPersonal = true,
                    isPublicDomain = false,
                    lastOpenedAt = System.currentTimeMillis()
                )
                dao.upsertScore(entity)
                entity
            }
            isImage -> {
                val safeExt = if (ext in listOf("png", "jpg", "jpeg", "webp")) ext else "png"
                val dest = File(libraryDir, "$id.$safeExt")
                dest.writeBytes(bytes)
                val resolvedTitle = customTitle?.takeIf { it.isNotBlank() }
                    ?: fileName.substringBeforeLast('.').ifBlank { "Sheet Image" }
                val entity = ScoreEntity(
                    id = id,
                    title = resolvedTitle,
                    composer = customComposer?.takeIf { it.isNotBlank() } ?: "Image Sheet",
                    genre = customGenre?.takeIf { it.isNotBlank() } ?: "Personal",
                    difficulty = "Reference",
                    keyLabel = safeExt.uppercase(),
                    timeLabel = "IMG",
                    tempoBpm = 100,
                    measureCount = 1,
                    sourceFormat = ScoreFormat.IMAGE_REFERENCE.name,
                    storageType = "FILE",
                    storagePath = dest.absolutePath,
                    isPersonal = true,
                    isPublicDomain = false,
                    lastOpenedAt = System.currentTimeMillis()
                )
                dao.upsertScore(entity)
                entity
            }
            isMidi -> {
                val parsed = MidiCodec.parseBytes(bytes, fileName, scoreId = id)
                val dest = File(libraryDir, "$id.mid")
                dest.writeBytes(bytes)
                val entity = ScoreEntity(
                    id = id,
                    title = customTitle?.takeIf { it.isNotBlank() } ?: parsed.title,
                    composer = customComposer?.takeIf { it.isNotBlank() } ?: parsed.composer,
                    genre = customGenre?.takeIf { it.isNotBlank() } ?: "Piano Arrangements",
                    difficulty = "Custom",
                    keyLabel = parsed.keySignature.displayName,
                    timeLabel = parsed.timeSignature.displayName,
                    tempoBpm = parsed.tempoBpm,
                    measureCount = parsed.measures.size,
                    sourceFormat = ScoreFormat.MIDI.name,
                    storageType = "FILE",
                    storagePath = dest.absolutePath,
                    isPersonal = true,
                    isPublicDomain = false,
                    lastOpenedAt = System.currentTimeMillis()
                )
                dao.upsertScore(entity)
                entity
            }
            isXml -> {
                val parsed = MusicXmlParser.parseBytes(
                    bytes,
                    fileName,
                    scoreId = id,
                    genre = customGenre?.takeIf { it.isNotBlank() } ?: "Piano Arrangements"
                )
                val finalDoc = parsed.copy(
                    title = customTitle?.takeIf { it.isNotBlank() } ?: parsed.title,
                    composer = customComposer?.takeIf { it.isNotBlank() } ?: parsed.composer
                )
                val dest = File(libraryDir, "$id.musicxml")
                dest.writeText(MusicXmlSerializer.serialize(finalDoc), Charsets.UTF_8)
                val entity = ScoreEntity(
                    id = id,
                    title = finalDoc.title,
                    composer = finalDoc.composer,
                    genre = finalDoc.genre,
                    difficulty = finalDoc.difficulty,
                    keyLabel = finalDoc.keySignature.displayName,
                    timeLabel = finalDoc.timeSignature.displayName,
                    tempoBpm = finalDoc.tempoBpm,
                    measureCount = finalDoc.measures.size,
                    sourceFormat = ScoreFormat.MUSIC_XML.name,
                    storageType = "FILE",
                    storagePath = dest.absolutePath,
                    isPersonal = true,
                    isPublicDomain = false,
                    lastOpenedAt = System.currentTimeMillis()
                )
                dao.upsertScore(entity)
                entity
            }
            else -> throw IllegalArgumentException(
                "Unsupported file format '$ext'. Please choose MusicXML (.xml, .musicxml, .mxl), MIDI (.mid, .midi), PDF, PNG, or JPG."
            )
        }
    }

    private fun countPdfPages(file: File): Int {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { pdf ->
                    pdf.pageCount.coerceAtLeast(1)
                }
            }
        }.getOrDefault(1)
    }

    private fun isMxlZipBytes(bytes: ByteArray, ext: String): Boolean {
        if (ext == "mxl") return true
        return bytes.size >= 4 &&
            bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte()
    }

    private fun resolveFileName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun isPdfBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
    }

    private fun isMidiBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 'M'.code.toByte() &&
            bytes[1] == 'T'.code.toByte() &&
            bytes[2] == 'h'.code.toByte() &&
            bytes[3] == 'd'.code.toByte()
    }
}
