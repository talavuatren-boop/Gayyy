package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ChampagneGoldBright
import com.example.ui.theme.ChampagneGoldContainer
import com.example.ui.theme.MuseBlueBright
import com.example.ui.theme.MuseBlueContainer
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary

/**
 * Sleek Concert Grand 3-Pedal Lyre Console + Full Pedal toggle.
 */
@Composable
fun ConcertPedalConsole(
    softDown: Boolean,
    sostenutoDown: Boolean,
    sustainDown: Boolean,
    fullPedalPiece: Boolean,
    onToggleSoft: () -> Unit,
    onToggleSostenuto: () -> Unit,
    onToggleSustain: () -> Unit,
    onToggleFullPedalPiece: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Surface(
        color = StudioSurface,
        border = BorderStroke(0.8.dp, StudioBorder.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF141824), Color(0xFF0C0F17))
                    )
                )
                .padding(horizontal = 8.dp, vertical = if (compact) 4.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ConcertGrandPedalItem(
                title = "Soft",
                notationMark = "una c.",
                active = softDown,
                accent = MuseBlueBright,
                compact = compact,
                onClick = onToggleSoft,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pedal_soft")
            )
            ConcertGrandPedalItem(
                title = "Sost.",
                notationMark = "CC66",
                active = sostenutoDown,
                accent = MuseBlueBright,
                compact = compact,
                onClick = onToggleSostenuto,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pedal_sostenuto")
            )
            ConcertGrandPedalItem(
                title = "Sustain",
                notationMark = "Ped.",
                active = sustainDown,
                accent = ChampagneGoldBright,
                compact = compact,
                onClick = onToggleSustain,
                modifier = Modifier
                    .weight(1.08f)
                    .testTag("pedal_sustain")
            )

            val fullBg by animateColorAsState(
                targetValue = if (fullPedalPiece) ChampagneGoldContainer else StudioSurfaceElevated,
                animationSpec = tween(200),
                label = "fullPedalBg"
            )
            val fullBorder by animateColorAsState(
                targetValue = if (fullPedalPiece) ChampagneGold.copy(alpha = 0.8f) else StudioBorder.copy(alpha = 0.55f),
                animationSpec = tween(200),
                label = "fullPedalBorder"
            )
            val fullScale by animateFloatAsState(
                targetValue = if (fullPedalPiece) 1.02f else 1f,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "fullPedalScale"
            )
            Surface(
                color = fullBg,
                border = BorderStroke(0.8.dp, fullBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = fullScale
                        scaleY = fullScale
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onToggleFullPedalPiece)
                    .testTag("full_pedal_piece_btn")
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = if (compact) 9.dp else 11.dp,
                        vertical = if (compact) 7.dp else 9.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AllInclusive,
                        contentDescription = "Full Pedal nguyên bài",
                        tint = if (fullPedalPiece) ChampagneGoldBright else StudioTextSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (fullPedalPiece) "Full ON" else "Full Ped",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (fullPedalPiece) ChampagneGoldBright else StudioTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ConcertGrandPedalItem(
    title: String,
    notationMark: String,
    active: Boolean,
    accent: Color,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pressProgress by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "pedalPress"
    )
    val pedalDropY by animateDpAsState(
        targetValue = if (active) 2.5.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "pedalDropY"
    )
    val bg by animateColorAsState(
        targetValue = if (active) {
            if (accent == ChampagneGoldBright) ChampagneGoldContainer else MuseBlueContainer
        } else {
            StudioSurfaceElevated.copy(alpha = 0.8f)
        },
        animationSpec = tween(180),
        label = "pedalBg"
    )
    val border by animateColorAsState(
        targetValue = if (active) accent.copy(alpha = 0.75f) else Color.Transparent,
        animationSpec = tween(180),
        label = "pedalBorder"
    )

    Surface(
        color = bg,
        border = BorderStroke(0.8.dp, border),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 10.dp,
                vertical = if (compact) 5.dp else 7.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(14.dp)
                    .height(if (compact) 21.dp else 26.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .width(10.dp)
                        .height(if (compact) 18.dp else 22.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFF07090D))
                )
                Box(
                    modifier = Modifier
                        .offset(y = pedalDropY)
                        .width(12.dp)
                        .height(if (compact) 17.dp else 21.dp)
                        .graphicsLayer { scaleY = 1f - 0.10f * pressProgress }
                        .clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, topEnd = 2.dp))
                        .background(
                            Brush.verticalGradient(
                                if (active) {
                                    listOf(Color(0xFFF6DF9F), Color(0xFFD6B26E), Color(0xFFA8833D))
                                } else {
                                    listOf(Color(0xFFB39864), Color(0xFF8C7242), Color(0xFF634E29))
                                }
                            )
                        )
                        .border(
                            0.6.dp,
                            if (active) Color(0xFFFFEEBD) else Color(0xFF4F3E20),
                            RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, topEnd = 2.dp)
                        )
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (active) accent else StudioTextMuted.copy(alpha = 0.45f))
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) accent else StudioTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!compact) {
                    Text(
                        text = notationMark,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        color = if (active) accent.copy(alpha = 0.85f) else StudioTextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun CompactPedalStatusStrip(
    softDown: Boolean,
    sostenutoDown: Boolean,
    sustainDown: Boolean,
    fullPedalPiece: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        PedalDotChip("Soft", softDown, MuseBlueBright)
        PedalDotChip("Sost", sostenutoDown, MuseBlueBright)
        PedalDotChip(if (fullPedalPiece) "Full Ped" else "Ped", sustainDown || fullPedalPiece, ChampagneGoldBright)
    }
}

@Composable
private fun PedalDotChip(
    label: String,
    active: Boolean,
    activeColor: Color
) {
    val bg by animateColorAsState(
        targetValue = if (active) activeColor.copy(alpha = 0.16f) else StudioSurfaceElevated,
        animationSpec = tween(160),
        label = "chipBg"
    )
    Surface(
        color = bg,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = if (active) activeColor else StudioTextMuted,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}
