package com.example.ui.viewmodel

import android.app.Application
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.HandPlaybackMode
import com.example.audio.MidiInputController
import com.example.audio.PianoAudioEngine
import com.example.audio.PlaybackEngine
import com.example.audio.PlaybackState
import com.example.audio.SalamanderSampleBank
import com.example.audio.SampleLoadState
import com.example.data.local.PianoStudioDatabase
import com.example.data.local.ScoreEntity
import com.example.data.repository.LoadedScoreContent
import com.example.data.repository.OnlineCatalogState
import com.example.data.repository.OnlineSheetItem
import com.example.data.repository.OnlineSheetRepository
import com.example.data.repository.ScoreRepository
import com.example.music.midi.MidiCodec
import com.example.music.model.*
import com.example.music.xml.MusicXmlSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class StudioDestination(val route: String, val label: String) {
    LIBRARY("home_library", "Library"),
    STUDIO("score_studio", "Score Studio"),
    PLAYER("piano_player", "Piano Player"),
    HANDS("virtual_hands", "Virtual Hands"),
    AI_LAB("ai_music_lab", "Tools")
}

enum class LibraryCollectionTab(val label: String) {
    ALL("Discover"),
    FAVORITES("Favorites"),
    RECENT("Recent"),
    PERSONAL("Personal")
}

data class AudioImportInfo(
    val uri: Uri,
    val fileName: String,
    val durationMs: Long,
    val sampleRateHz: Int,
    val channelCount: Int,
    val mimeType: String,
    val isPlayingPreview: Boolean = false
)

data class LibraryFilterState(
    val query: String = "",
    val selectedGenre: String = "All",
    val selectedDifficulty: String = "All",
    val collectionTab: LibraryCollectionTab = LibraryCollectionTab.ALL
)

class PianoStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val database = PianoStudioDatabase.getInstance(application)
    private val repository = ScoreRepository(application, database.scoreDao())
    private val onlineRepository = OnlineSheetRepository()
    private val sampleBank = SalamanderSampleBank(application)
    private val audioEngine = PianoAudioEngine(application, sampleBank)
    val playbackEngine = PlaybackEngine(audioEngine, viewModelScope)
    private val midiInputController = MidiInputController(application, playbackEngine)

    val playbackState: StateFlow<PlaybackState> = playbackEngine.state
    val sampleLoadState: StateFlow<SampleLoadState> = sampleBank.loadState
    val connectedMidiDevices: StateFlow<List<String>> = midiInputController.connectedDevices

    private val _filterState = MutableStateFlow(LibraryFilterState())
    val filterState: StateFlow<LibraryFilterState> = _filterState.asStateFlow()

    val allScores: StateFlow<List<ScoreEntity>> = repository.allScores
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredScores: StateFlow<List<ScoreEntity>> = combine(allScores, _filterState) { list, f ->
        list.filter { item ->
            val matchesCollection = when (f.collectionTab) {
                LibraryCollectionTab.ALL -> true
                LibraryCollectionTab.FAVORITES -> item.isFavorite
                LibraryCollectionTab.RECENT -> item.lastOpenedAt > 0L
                LibraryCollectionTab.PERSONAL -> item.isPersonal
            }
            val matchesGenre = f.selectedGenre == "All" ||
                item.genre.equals(f.selectedGenre, ignoreCase = true)
            val matchesDifficulty = f.selectedDifficulty == "All" ||
                item.difficulty.equals(f.selectedDifficulty, ignoreCase = true)
            val q = f.query.trim()
            val matchesQuery = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.composer.contains(q, ignoreCase = true) ||
                item.genre.contains(q, ignoreCase = true)
            matchesCollection && matchesGenre && matchesDifficulty && matchesQuery
        }.let { filtered ->
            if (f.collectionTab == LibraryCollectionTab.RECENT) {
                filtered.sortedByDescending { it.lastOpenedAt }
            } else {
                filtered
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeContent = MutableStateFlow<LoadedScoreContent?>(null)
    val activeContent: StateFlow<LoadedScoreContent?> = _activeContent.asStateFlow()

    private val _isLoadingScore = MutableStateFlow(false)
    val isLoadingScore: StateFlow<Boolean> = _isLoadingScore.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _audioImportInfo = MutableStateFlow<AudioImportInfo?>(null)
    val audioImportInfo: StateFlow<AudioImportInfo?> = _audioImportInfo.asStateFlow()

    private val _onlineCatalog = MutableStateFlow(
        OnlineCatalogState(items = onlineRepository.getVerifiedMutopiaCatalog())
    )
    val onlineCatalog: StateFlow<OnlineCatalogState> = _onlineCatalog.asStateFlow()

    private var previewPlayer: MediaPlayer? = null

    init {
        sampleBank.startLoadingAsync(viewModelScope)
        midiInputController.start()
        viewModelScope.launch {
            repository.ensureSeeded()
            val initialList = repository.allScores.first()
            val defaultScore = initialList.firstOrNull { it.id == "bach_prelude_c" } ?: initialList.firstOrNull()
            if (defaultScore != null && _activeContent.value == null) {
                openScore(defaultScore.id)
            }
        }
        refreshOnlineCatalog()
    }

    fun retrySampleDownload() {
        sampleBank.retryLoading(viewModelScope)
    }

    fun onAppResume() {
        playbackEngine.ensureAudioActive()
    }

    fun onAppPause() {
        playbackEngine.releaseAllExternalMidiNotes()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun updateSearch(query: String) {
        _filterState.update { it.copy(query = query) }
    }

    fun updateGenre(genre: String) {
        _filterState.update { it.copy(selectedGenre = genre) }
    }

    fun updateDifficulty(difficulty: String) {
        _filterState.update { it.copy(selectedDifficulty = difficulty) }
    }

    fun updateCollectionTab(tab: LibraryCollectionTab) {
        _filterState.update { it.copy(collectionTab = tab) }
    }

    fun toggleFavorite(entity: ScoreEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(entity.id, entity.isFavorite)
        }
    }

    fun deletePersonalScore(entity: ScoreEntity) {
        viewModelScope.launch {
            repository.deletePersonalScore(entity.id)
            _statusMessage.value = "Removed \"${entity.title}\" from personal library."
        }
    }

    fun openScore(scoreId: String, onLoaded: (() -> Unit)? = null) {
        viewModelScope.launch {
            _isLoadingScore.value = true
            try {
                val loaded = repository.loadScore(scoreId)
                _activeContent.value = loaded
                if (loaded is LoadedScoreContent.Notation) {
                    playbackEngine.loadScore(loaded.score)
                } else {
                    playbackEngine.pause()
                }
                onLoaded?.invoke()
            } catch (e: Exception) {
                _statusMessage.value = "Could not open score: ${e.message ?: "Unknown error"}"
            } finally {
                _isLoadingScore.value = false
            }
        }
    }

    fun createNewBlankScore(title: String, onCreated: () -> Unit) {
        viewModelScope.launch {
            try {
                val entity = repository.createBlankScore(title.ifBlank { "Untitled Composition" })
                openScore(entity.id) {
                    onCreated()
                }
            } catch (e: Exception) {
                _statusMessage.value = "Failed to create score: ${e.message}"
            }
        }
    }

    fun importScoreFile(uri: Uri, onImported: () -> Unit) {
        viewModelScope.launch {
            _isLoadingScore.value = true
            try {
                val entity = repository.importDocumentFromUri(uri)
                _statusMessage.value = "Imported \"${entity.title}\""
                openScore(entity.id) {
                    onImported()
                }
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "Unable to import selected file."
            } finally {
                _isLoadingScore.value = false
            }
        }
    }

    fun refreshOnlineCatalog() {
        if (_onlineCatalog.value.isLoading) return
        viewModelScope.launch {
            _onlineCatalog.update { it.copy(isLoading = true, error = null) }
            try {
                val live = onlineRepository.fetchLiveCatalog()
                _onlineCatalog.update {
                    it.copy(isLoading = false, items = live, error = null)
                }
            } catch (e: Exception) {
                _onlineCatalog.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Unable to fetch online sheet index"
                    )
                }
            }
        }
    }

    fun downloadAndImportOnlineItem(item: OnlineSheetItem, onImported: () -> Unit) {
        viewModelScope.launch {
            _onlineCatalog.update { it.copy(downloadingId = item.id, error = null) }
            try {
                val (bytes, fileName) = onlineRepository.downloadItemBytes(item)
                val entity = repository.importDownloadedBytes(
                    bytes = bytes,
                    fileName = fileName,
                    customTitle = item.title,
                    customComposer = item.composer,
                    customGenre = item.genre
                )
                _statusMessage.value = "Downloaded & added \"${entity.title}\""
                openScore(entity.id) {
                    onImported()
                }
            } catch (e: Exception) {
                _statusMessage.value = "Download failed: ${e.message ?: "Network error"}"
            } finally {
                _onlineCatalog.update { it.copy(downloadingId = null) }
            }
        }
    }

    fun importFromInternetUrl(
        url: String,
        customTitle: String,
        customComposer: String,
        customGenre: String,
        onImported: () -> Unit
    ) {
        viewModelScope.launch {
            _isLoadingScore.value = true
            try {
                val (bytes, fileName) = onlineRepository.downloadCustomUrlBytes(url)
                val entity = repository.importDownloadedBytes(
                    bytes = bytes,
                    fileName = fileName,
                    customTitle = customTitle,
                    customComposer = customComposer,
                    customGenre = customGenre
                )
                _statusMessage.value = "Downloaded \"${entity.title}\" to library"
                openScore(entity.id) {
                    onImported()
                }
            } catch (e: Exception) {
                _statusMessage.value = "URL download failed: ${e.message ?: "Invalid or unreachable file"}"
            } finally {
                _isLoadingScore.value = false
            }
        }
    }

    fun exportActiveScoreAsMusicXml(uri: Uri) {
        val current = _activeContent.value
        if (current !is LoadedScoreContent.Notation) {
            _statusMessage.value = "MusicXML export requires an editable notation score."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val xml = MusicXmlSerializer.serialize(current.score)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(xml.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open destination stream")
                _statusMessage.value = "Exported MusicXML: ${current.score.title}"
            } catch (e: Exception) {
                _statusMessage.value = "MusicXML export failed: ${e.message}"
            }
        }
    }

    fun exportActiveScoreAsMidi(uri: Uri) {
        val current = _activeContent.value
        if (current !is LoadedScoreContent.Notation) {
            _statusMessage.value = "MIDI export requires a notation score."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val midiBytes = MidiCodec.encodeToMidi(current.score)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(midiBytes)
                } ?: error("Cannot open destination stream")
                _statusMessage.value = "Exported MIDI: ${current.score.title}"
            } catch (e: Exception) {
                _statusMessage.value = "MIDI export failed: ${e.message}"
            }
        }
    }

    fun exportActiveScoreAsPdf(uri: Uri) {
        val current = _activeContent.value
        if (current !is LoadedScoreContent.Notation) {
            _statusMessage.value = "PDF export requires a notation score."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val pdfBytes = repository.exportScoreToPdfBytes(current.score)
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(pdfBytes)
                } ?: error("Cannot open destination stream")
                _statusMessage.value = "Exported PDF: ${current.score.title}"
            } catch (e: Exception) {
                _statusMessage.value = "PDF export failed: ${e.message}"
            }
        }
    }

    // --- Score Studio Notation Editing Operations ---

    private fun updateActiveNotation(transform: (ScoreDocument) -> ScoreDocument) {
        val current = _activeContent.value as? LoadedScoreContent.Notation ?: return
        val wasPlaying = playbackState.value.isPlaying
        if (wasPlaying) playbackEngine.pause()

        val updatedDoc = transform(current.score)
        _activeContent.value = current.copy(score = updatedDoc)
        playbackEngine.loadScore(updatedDoc)
        viewModelScope.launch {
            runCatching { repository.saveEditedScore(updatedDoc) }
        }
    }

    fun updateScoreSettings(title: String, composer: String, tempoBpm: Int, fifths: Int, timeBeats: Int, timeType: Int) {
        updateActiveNotation { doc ->
            doc.copy(
                title = title.ifBlank { doc.title },
                composer = composer.ifBlank { doc.composer },
                tempoBpm = tempoBpm.coerceIn(30, 260),
                keySignature = doc.keySignature.copy(fifths = fifths.coerceIn(-7, 7)),
                timeSignature = TimeSignature(timeBeats.coerceIn(1, 12), timeType)
            )
        }
    }

    fun addNoteToMeasure(
        measureIndex: Int,
        hand: Hand,
        pitch: Pitch?,
        noteType: NoteType,
        startBeatInMeasure: Double,
        accidental: Accidental = Accidental.NONE,
        dotted: Boolean = false
    ) {
        updateActiveNotation { doc ->
            val measures = doc.measures.toMutableList()
            val m = measures.getOrNull(measureIndex) ?: return@updateActiveNotation doc
            val dur = if (dotted) noteType.baseBeats * 1.5 else noteType.baseBeats
            val newNote = ScoreNote(
                id = "${doc.id}_edit_${UUID.randomUUID().toString().take(6)}",
                pitch = pitch,
                isRest = pitch == null,
                hand = hand,
                staff = if (hand == Hand.RIGHT) 1 else 2,
                voice = if (hand == Hand.RIGHT) 1 else 2,
                startBeatInMeasure = snapBeat(startBeatInMeasure),
                durationBeats = dur,
                noteType = noteType,
                dotted = dotted,
                accidental = accidental
            )
            // Replace rest at exact same beat/hand if present
            val cleaned = m.notes.filterNot {
                it.isRest && it.hand == hand && kotlin.math.abs(it.startBeatInMeasure - newNote.startBeatInMeasure) < 0.05
            }
            val updatedNotes = (cleaned + newNote).sortedWith(
                compareBy({ it.startBeatInMeasure }, { it.staff }, { -(it.pitch?.midiNumber ?: 0) })
            )
            measures[measureIndex] = m.copy(notes = updatedNotes)
            doc.copy(measures = measures)
        }
    }

    fun deleteNoteFromMeasure(measureIndex: Int, noteId: String) {
        updateActiveNotation { doc ->
            val measures = doc.measures.toMutableList()
            val m = measures.getOrNull(measureIndex) ?: return@updateActiveNotation doc
            measures[measureIndex] = m.copy(notes = m.notes.filterNot { it.id == noteId })
            doc.copy(measures = measures)
        }
    }

    fun transposeNoteInMeasure(measureIndex: Int, noteId: String, semitones: Int) {
        updateActiveNotation { doc ->
            val measures = doc.measures.toMutableList()
            val m = measures.getOrNull(measureIndex) ?: return@updateActiveNotation doc
            val updated = m.notes.map { n ->
                if (n.id == noteId && n.pitch != null) {
                    val newMidi = (n.pitch.midiNumber + semitones).coerceIn(21, 108)
                    val newPitch = Pitch.fromMidi(newMidi, preferFlat = doc.keySignature.fifths < 0)
                    val keyAlter = doc.keySignature.keyAlterForStep(newPitch.step)
                    val acc = if (newPitch.alter != keyAlter) {
                        when (newPitch.alter) {
                            1 -> Accidental.SHARP
                            -1 -> Accidental.FLAT
                            0 -> Accidental.NATURAL
                            else -> Accidental.NONE
                        }
                    } else Accidental.NONE
                    n.copy(pitch = newPitch, accidental = acc)
                } else n
            }
            measures[measureIndex] = m.copy(notes = updated)
            doc.copy(measures = measures)
        }
    }

    fun appendMeasure() {
        updateActiveNotation { doc ->
            val nextNum = (doc.measures.lastOrNull()?.number ?: 0) + 1
            val beatDur = doc.timeSignature.measureQuarterBeats
            val newMeasure = ScoreMeasure(
                number = nextNum,
                notes = listOf(
                    ScoreNote(
                        id = "${doc.id}_m${nextNum}_r_rest",
                        pitch = null,
                        isRest = true,
                        hand = Hand.RIGHT,
                        staff = 1,
                        voice = 1,
                        startBeatInMeasure = 0.0,
                        durationBeats = beatDur,
                        noteType = NoteType.WHOLE
                    ),
                    ScoreNote(
                        id = "${doc.id}_m${nextNum}_l_rest",
                        pitch = null,
                        isRest = true,
                        hand = Hand.LEFT,
                        staff = 2,
                        voice = 2,
                        startBeatInMeasure = 0.0,
                        durationBeats = beatDur,
                        noteType = NoteType.WHOLE
                    )
                )
            )
            doc.copy(measures = doc.measures + newMeasure)
        }
    }

    fun removeLastMeasure() {
        updateActiveNotation { doc ->
            if (doc.measures.size <= 1) return@updateActiveNotation doc
            doc.copy(measures = doc.measures.dropLast(1))
        }
    }

    fun stampPedalOnMeasure(
        measureIndex: Int,
        beatInMeasure: Double,
        pedalType: PedalType,
        isDown: Boolean
    ) {
        updateActiveNotation { doc ->
            val tl = doc.measureTimelines.getOrNull(measureIndex) ?: return@updateActiveNotation doc
            val beatGlobal = snapBeat(tl.startBeatGlobal + beatInMeasure.coerceIn(0.0, tl.durationBeats))
            val existing = doc.pedalEvents.filterNot {
                it.pedalType == pedalType && kotlin.math.abs(it.beatGlobal - beatGlobal) < 0.12
            }
            val updated = (existing + PedalEvent(beatGlobal = beatGlobal, isDown = isDown, pedalType = pedalType))
                .sortedWith(compareBy({ it.beatGlobal }, { if (it.isDown) 1 else 0 }))
            doc.copy(pedalEvents = updated)
        }
    }

    fun applyFullPedalToWholeScore() {
        val current = _activeContent.value as? LoadedScoreContent.Notation ?: return
        val newEnabled = !playbackState.value.fullPedalPiece
        playbackEngine.setFullPedalPiece(newEnabled)
        if (newEnabled) {
            val endBeat = (current.score.totalBeats - 0.25).coerceAtLeast(1.0)
            val hasFullMark = current.score.pedalEvents.any {
                it.pedalType == PedalType.SUSTAIN && it.isDown && it.beatGlobal <= 0.1
            }
            if (!hasFullMark) {
                updateActiveNotation { doc ->
                    val cleaned = doc.pedalEvents.filterNot { it.pedalType == PedalType.SUSTAIN }
                    doc.copy(
                        pedalEvents = (cleaned + listOf(
                            PedalEvent(0.0, isDown = true, pedalType = PedalType.SUSTAIN),
                            PedalEvent(endBeat, isDown = false, pedalType = PedalType.SUSTAIN)
                        )).sortedBy { it.beatGlobal }
                    )
                }
            }
            _statusMessage.value = "Full Pedal nguyên bài: BẬT (Ped. → *)"
        } else {
            _statusMessage.value = "Full Pedal nguyên bài: TẮT"
        }
    }

    fun clearPedalsFromScore() {
        playbackEngine.setFullPedalPiece(false)
        updateActiveNotation { doc ->
            doc.copy(pedalEvents = emptyList())
        }
        _statusMessage.value = "Cleared pedal markings from score"
    }

    // --- AI Music Lab Local Audio Inspection ---

    fun importAudioForInspection(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val name = resolveUriDisplayName(uri) ?: "audio_track"
                var durationMs = 0L
                var sampleRate = 44100
                var channels = 2
                val mime = app.contentResolver.getType(uri) ?: "audio/*"

                val retriever = MediaMetadataRetriever()
                runCatching {
                    retriever.setDataSource(app, uri)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                }
                runCatching { retriever.release() }

                val extractor = MediaExtractor()
                runCatching {
                    extractor.setDataSource(app, uri, null)
                    if (extractor.trackCount > 0) {
                        val fmt = extractor.getTrackFormat(0)
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
                runCatching { extractor.release() }

                stopAudioPreview()
                _audioImportInfo.value = AudioImportInfo(
                    uri = uri,
                    fileName = name,
                    durationMs = durationMs,
                    sampleRateHz = sampleRate,
                    channelCount = channels,
                    mimeType = mime,
                    isPlayingPreview = false
                )
            } catch (e: Exception) {
                _statusMessage.value = "Failed to inspect audio file: ${e.message}"
            }
        }
    }

    fun toggleAudioPreview() {
        val info = _audioImportInfo.value ?: return
        if (info.isPlayingPreview) {
            stopAudioPreview()
        } else {
            runCatching {
                previewPlayer?.release()
                previewPlayer = MediaPlayer().apply {
                    setDataSource(getApplication(), info.uri)
                    setOnCompletionListener {
                        _audioImportInfo.update { it?.copy(isPlayingPreview = false) }
                    }
                    setOnErrorListener { mp, _, _ ->
                        runCatching { mp.release() }
                        previewPlayer = null
                        _audioImportInfo.update { it?.copy(isPlayingPreview = false) }
                        true
                    }
                    prepare()
                    start()
                }
                _audioImportInfo.value = info.copy(isPlayingPreview = true)
            }.onFailure {
                runCatching { previewPlayer?.release() }
                previewPlayer = null
                _statusMessage.value = "Audio preview failed: ${it.message}"
            }
        }
    }

    fun stopAudioPreview() {
        runCatching {
            previewPlayer?.stop()
            previewPlayer?.release()
        }
        previewPlayer = null
        _audioImportInfo.update { it?.copy(isPlayingPreview = false) }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        val app = getApplication<Application>()
        if (uri.scheme == "content") {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    override fun onCleared() {
        super.onCleared()
        stopAudioPreview()
        midiInputController.stop()
        playbackEngine.release()
    }
}
