package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.UnconfiguredBackendRegistry
import com.example.ui.theme.*
import com.example.ui.viewmodel.AudioImportInfo

@Composable
fun AiMusicLabScreen(
    audioImportInfo: AudioImportInfo?,
    onImportAudioClick: () -> Unit,
    onToggleAudioPreview: () -> Unit
) {
    val registry = remember { UnconfiguredBackendRegistry() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Audio & Score Tools",
                    style = MaterialTheme.typography.headlineSmall,
                    color = StudioTextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Inspect local audio recordings (MP3, WAV, M4A) and view external backend module status.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary
                )
            }
        }

        // Local Audio File Inspector & Previewer (MediaMetadataRetriever + MediaExtractor + MediaPlayer)
        item {
            Surface(
                color = StudioSurface,
                border = BorderStroke(1.dp, StudioBorder),
                shape = RoundedCornerShape(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.AudioFile, null, tint = MuseBlueBright)
                            Text(
                                text = "Local Audio Inspector",
                                style = MaterialTheme.typography.titleMedium,
                                color = StudioTextPrimary
                            )
                        }
                        Button(
                            onClick = onImportAudioClick,
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MuseBlue, contentColor = StudioTextPrimary),
                            modifier = Modifier.testTag("import_audio_lab_button")
                        ) {
                            Text("Load Audio", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (audioImportInfo == null) {
                        Text(
                            text = "Select an MP3, WAV, or M4A recording to inspect sample rate, channels, duration, and audition playback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                    } else {
                        val secs = audioImportInfo.durationMs / 1000
                        val durStr = "%d:%02d".format(secs / 60, secs % 60)
                        Surface(
                            color = StudioSurfaceElevated,
                            border = BorderStroke(1.dp, StudioBorder),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = audioImportInfo.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StudioTextPrimary
                                    )
                                    Text(
                                        text = "$durStr · ${audioImportInfo.sampleRateHz} Hz · ${audioImportInfo.channelCount}ch · ${audioImportInfo.mimeType}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MuseBlueBright
                                    )
                                }
                                FilledIconButton(
                                    onClick = onToggleAudioPreview,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MuseBlue,
                                        contentColor = StudioTextPrimary
                                    )
                                ) {
                                    Icon(
                                        if (audioImportInfo.isPlayingPreview) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = "Preview imported audio"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // External Service Requirement Cards
        item {
            BackendIntegrationCard(
                title = "PDF Optical Music Recognition (OMR)",
                subtitle = "PDF / Sheet Image -> Editable MusicXML",
                icon = Icons.Outlined.DocumentScanner,
                isConfigured = registry.pdfOmr.isConfigured,
                requirement = registry.pdfOmr.requiredBackendDescription,
                credentialsNeeded = "OMR worker endpoint (Audiveris / Oemer) returning MusicXML 3.1."
            )
        }
        item {
            BackendIntegrationCard(
                title = "Audio-to-MIDI Transcription",
                subtitle = "Polyphonic Pitch · BPM · Key Detection",
                icon = Icons.Outlined.GraphicEq,
                isConfigured = registry.audioTranscription.isConfigured,
                requirement = registry.audioTranscription.requiredBackendDescription,
                credentialsNeeded = "Transcription service URL + API key for BasicPitch/MT3 pipeline."
            )
        }
        item {
            BackendIntegrationCard(
                title = "Stem Separation",
                subtitle = "Vocals · Piano · Bass · Drums",
                icon = Icons.Outlined.Tune,
                isConfigured = registry.stemSeparation.isConfigured,
                requirement = registry.stemSeparation.requiredBackendDescription,
                credentialsNeeded = "Backend endpoint URL + Bearer API token for Demucs worker."
            )
        }
    }
}

@Composable
private fun BackendIntegrationCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isConfigured: Boolean,
    requirement: String,
    credentialsNeeded: String
) {
    Surface(
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(icon, null, tint = StudioTextSecondary)
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = StudioTextPrimary)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
                    }
                }
                Surface(
                    color = if (isConfigured) StudioSuccess.copy(alpha = 0.2f) else StudioSurfaceHighest,
                    border = BorderStroke(1.dp, if (isConfigured) StudioSuccess else StudioBorder),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = if (isConfigured) "Connected" else "Offline",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isConfigured) StudioSuccess else StudioTextSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(requirement, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
            Text(
                text = "Endpoint: $credentialsNeeded",
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextMuted
            )
        }
    }
}
