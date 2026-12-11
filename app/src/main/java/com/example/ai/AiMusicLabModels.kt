package com.example.ai

import com.example.music.model.ScoreDocument
import java.io.File

/**
 * Clean service integration interfaces for Phase 4 & Phase 5 cloud/ML audio & OMR pipelines.
 * No fake or random transcription data is generated locally; real external backend services
 * are required to implement these interfaces.
 */

enum class StemType(val label: String) {
    VOCALS("Vocals"),
    PIANO("Piano"),
    BASS("Bass"),
    DRUMS("Drums"),
    OTHER("Other Instrumental")
}

data class SeparatedStemResult(
    val stemType: StemType,
    val outputFile: File,
    val sampleRateHz: Int
)

data class MusicAnalysisReport(
    val detectedKey: String,
    val mode: String,
    val estimatedBpm: Double,
    val estimatedTimeSignature: String,
    val chordProgression: List<String>,
    val confidenceScore: Float
)

data class VerificationIssue(
    val measureNumber: Int,
    val beatPosition: Double,
    val issueType: String,
    val confidence: Float,
    val detail: String
)

interface AudioStemSeparationService {
    val isConfigured: Boolean
    val requiredBackendDescription: String
    suspend fun separateStems(audioFile: File): Result<List<SeparatedStemResult>>
}

interface AudioToMidiTranscriptionService {
    val isConfigured: Boolean
    val requiredBackendDescription: String
    suspend fun transcribeToScore(audioFile: File): Result<Pair<ScoreDocument, MusicAnalysisReport>>
}

interface PdfOmrRecognitionService {
    val isConfigured: Boolean
    val requiredBackendDescription: String
    suspend fun recognizePdfToMusicXml(pdfFile: File): Result<ScoreDocument>
}

interface ScoreVerificationService {
    val isConfigured: Boolean
    val requiredBackendDescription: String
    suspend fun verifyScoreAgainstAudio(score: ScoreDocument, audioFile: File): Result<List<VerificationIssue>>
}

class UnconfiguredBackendRegistry {
    val stemSeparation = object : AudioStemSeparationService {
        override val isConfigured = false
        override val requiredBackendDescription =
            "Requires a Python/GPU stem-separation backend (e.g., Demucs v4) via authenticated HTTPS endpoint."
        override suspend fun separateStems(audioFile: File): Result<List<SeparatedStemResult>> =
            Result.failure(UnsupportedOperationException(requiredBackendDescription))
    }

    val audioTranscription = object : AudioToMidiTranscriptionService {
        override val isConfigured = false
        override val requiredBackendDescription =
            "Requires an Audio-to-MIDI neural transcription server (e.g., Spotify BasicPitch / Google MT3) with API credentials."
        override suspend fun transcribeToScore(audioFile: File): Result<Pair<ScoreDocument, MusicAnalysisReport>> =
            Result.failure(UnsupportedOperationException(requiredBackendDescription))
    }

    val pdfOmr = object : PdfOmrRecognitionService {
        override val isConfigured = false
        override val requiredBackendDescription =
            "Requires an Optical Music Recognition backend (e.g., Audiveris / Oemer) to convert PDF sheet images into MusicXML."
        override suspend fun recognizePdfToMusicXml(pdfFile: File): Result<ScoreDocument> =
            Result.failure(UnsupportedOperationException(requiredBackendDescription))
    }

    val scoreVerification = object : ScoreVerificationService {
        override val isConfigured = false
        override val requiredBackendDescription =
            "Requires dynamic time-warping audio-score alignment + Gemini/ML verification service."
        override suspend fun verifyScoreAgainstAudio(score: ScoreDocument, audioFile: File): Result<List<VerificationIssue>> =
            Result.failure(UnsupportedOperationException(requiredBackendDescription))
    }
}
