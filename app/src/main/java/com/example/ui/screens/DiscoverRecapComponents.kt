package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Track
import com.example.data.recap.MonthlyListeningRecap
import com.example.data.recap.RecapPeriod
import com.example.ui.components.ExpressiveArtworkFrame
import com.example.ui.components.FAST_THUMBNAIL_DECODE_PX
import com.example.ui.components.rememberBlurredSheetContainerColor
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.opaqueOver

/**
 * Prominent Weekly / Monthly Listening Recap card displayed on the Discover page.
 * Tapping anywhere on the card opens the unified [ListeningRecapPreviewSheet].
 */
@Composable
internal fun DiscoverRecapHighlightCard(
    selectedPeriod: RecapPeriod,
    weeklyRecap: MonthlyListeningRecap,
    monthlyRecap: MonthlyListeningRecap,
    allTracks: List<Track>,
    artworkShape: ExpressiveArtworkShape,
    onSelectPeriod: (RecapPeriod) -> Unit,
    onOpenPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeRecap = if (selectedPeriod == RecapPeriod.WEEKLY) weeklyRecap else monthlyRecap
    val featuredTrack = remember(activeRecap.topTrackTitle, activeRecap.topArtworkPath, allTracks) {
        findRecapFeaturedTrack(activeRecap, allTracks)
    }

    val colorScheme = MaterialTheme.colorScheme
    val bg = colorScheme.background
    val cardTop = colorScheme.primaryContainer.opaqueOver(colorScheme.surfaceContainerHigh, 0.34f)
    val cardBottom = colorScheme.secondaryContainer.opaqueOver(colorScheme.surfaceContainerLow, 0.28f)
    val cardBorder = colorScheme.outlineVariant.opaqueOver(bg, 0.36f)
    val gradient = remember(cardTop, cardBottom) {
        Brush.verticalGradient(listOf(cardTop, cardBottom))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Section Header + Weekly / Monthly pill toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = CadenceIcons.AutoAwesome,
                    contentDescription = null,
                    tint = colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.recap_card_eyebrow),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = DisplayFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("discover_recap_header")
                )
            }

            RecapPeriodSegmentedPills(
                selectedPeriod = selectedPeriod,
                onSelectPeriod = onSelectPeriod,
                testTagPrefix = "discover_recap_toggle"
            )
        }

        // Main interactive Recap Card
        Surface(
            shape = CadenceShapes.cardLarge,
            color = cardTop,
            border = BorderStroke(CadenceBorders.width, cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clip(CadenceShapes.cardLarge)
                .clickable(role = Role.Button, onClick = onOpenPreview)
                .testTag("discover_recap_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(gradient)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ExpressiveArtworkFrame(
                        track = featuredTrack,
                        artworkShape = artworkShape,
                        isPlaying = false,
                        animateScale = false,
                        decodeSizePx = FAST_THUMBNAIL_DECODE_PX,
                        modifier = Modifier.size(64.dp)
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (selectedPeriod == RecapPeriod.WEEKLY) {
                                stringResource(R.string.recap_weekly_title)
                            } else {
                                stringResource(R.string.recap_title)
                            },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("discover_recap_period_title")
                        )
                        Text(
                            text = activeRecap.monthLabel,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = MonoFontFamily
                            ),
                            color = colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("discover_recap_range_label")
                        )
                        Text(
                            text = if (activeRecap.topTrackTitle.isNotBlank()) {
                                "${activeRecap.topTrackTitle} • ${activeRecap.topTrackArtist.ifBlank { activeRecap.topArtist }}"
                            } else {
                                stringResource(R.string.recap_no_plays_yet)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surface.copy(alpha = 0.72f),
                        contentColor = colorScheme.onSurface,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.recap_preview_cta),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // 3-column compact stat strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RecapMiniStatPill(
                        label = stringResource(R.string.recap_time_label),
                        value = activeRecap.totalListeningFormatted,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discover_recap_time")
                    )
                    RecapMiniStatPill(
                        label = stringResource(R.string.recap_plays_label),
                        value = activeRecap.completedPlays.toString(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discover_recap_plays")
                    )
                    RecapMiniStatPill(
                        label = stringResource(R.string.recap_artist_label),
                        value = activeRecap.topArtist,
                        modifier = Modifier
                            .weight(1.35f)
                            .testTag("discover_recap_artist")
                    )
                }
            }
        }
    }
}

/**
 * Unified in-app preview sheet for Weekly and Monthly Listening Recaps.
 * Reuses `R.string.recap_title`, `R.string.recap_weekly_title`, `R.string.recap_saving`,
 * and `R.string.recap_save_image`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningRecapPreviewSheet(
    selectedPeriod: RecapPeriod,
    weeklyRecap: MonthlyListeningRecap,
    monthlyRecap: MonthlyListeningRecap,
    allTracks: List<Track>,
    artworkShape: ExpressiveArtworkShape,
    isSaving: Boolean,
    onSelectPeriod: (RecapPeriod) -> Unit,
    onSaveRecapImage: (RecapPeriod) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colorScheme = MaterialTheme.colorScheme
    val recap = if (selectedPeriod == RecapPeriod.WEEKLY) weeklyRecap else monthlyRecap
    val featuredTrack = remember(recap.topTrackTitle, recap.topArtworkPath, allTracks) {
        findRecapFeaturedTrack(recap, allTracks)
    }

    val previewTop = colorScheme.primaryContainer.opaqueOver(colorScheme.surfaceContainerLow, 0.36f)
    val previewBottom = colorScheme.tertiaryContainer.opaqueOver(colorScheme.surfaceContainerLow, 0.24f)
    val previewGradient = remember(previewTop, previewBottom) {
        Brush.verticalGradient(listOf(previewTop, previewBottom))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = rememberBlurredSheetContainerColor(),
        shape = CadenceShapes.sheetTop,
        modifier = Modifier.testTag("recap_preview_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (selectedPeriod == RecapPeriod.WEEKLY) {
                            stringResource(R.string.recap_weekly_title)
                        } else {
                            stringResource(R.string.recap_title)
                        },
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = DisplayFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = colorScheme.onSurface,
                        modifier = Modifier.testTag("recap_preview_title")
                    )
                    Text(
                        text = recap.monthLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                        color = colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("recap_preview_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }

            RecapPeriodSegmentedPills(
                selectedPeriod = selectedPeriod,
                onSelectPeriod = onSelectPeriod,
                fullWidth = true,
                testTagPrefix = "recap_preview_toggle"
            )

            // Editorial poster preview card
            Surface(
                shape = CadenceShapes.cardLarge,
                color = previewTop,
                border = BorderStroke(CadenceBorders.width, colorScheme.outlineVariant.copy(alpha = 0.32f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(previewGradient)
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = recap.period.eyebrow,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = colorScheme.primary
                    )

                    ExpressiveArtworkFrame(
                        track = featuredTrack,
                        artworkShape = artworkShape,
                        isPlaying = false,
                        animateScale = false,
                        decodeSizePx = 280,
                        modifier = Modifier.size(116.dp)
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = recap.topTrackTitle.ifBlank { recap.topArtist },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = DisplayFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (recap.topTrackTitle.isNotBlank()) {
                                recap.topTrackArtist.ifBlank { recap.topArtist }
                            } else {
                                stringResource(R.string.recap_no_plays_yet)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }

                    // 2x2 metrics grid
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RecapMiniStatPill(
                                label = stringResource(R.string.insight_listening_time),
                                value = recap.totalListeningFormatted,
                                modifier = Modifier.weight(1f)
                            )
                            RecapMiniStatPill(
                                label = stringResource(R.string.insight_completed_plays),
                                value = recap.completedPlays.toString(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RecapMiniStatPill(
                                label = stringResource(R.string.insight_top_artist),
                                value = recap.topArtist,
                                modifier = Modifier.weight(1f)
                            )
                            RecapMiniStatPill(
                                label = stringResource(R.string.insight_hifi_library),
                                value = "${recap.hiFiPercentage}%",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Vibe & Genre pill
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.surface.copy(alpha = 0.72f)
                    ) {
                        Text(
                            text = "${recap.topMood} · ${recap.topGenre}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }

                    if (recap.topTracks.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.recap_on_repeat),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = colorScheme.primary,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                            recap.topTracks.take(3).forEachIndexed { index, entry ->
                                Text(
                                    text = "${index + 1}. $entry",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.recap_offline_footer),
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Button(
                onClick = { onSaveRecapImage(selectedPeriod) },
                enabled = !isSaving,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_recap_image_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.recap_saving),
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Icon(
                        imageVector = CadenceIcons.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.recap_save_image),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun RecapPeriodSegmentedPills(
    selectedPeriod: RecapPeriod,
    onSelectPeriod: (RecapPeriod) -> Unit,
    testTagPrefix: String,
    fullWidth: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = colorScheme.surfaceContainerHigh,
        modifier = if (fullWidth) Modifier.fillMaxWidth() else Modifier
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RecapPeriod.entries.forEach { period ->
                val selected = selectedPeriod == period
                val labelRes = if (period == RecapPeriod.WEEKLY) {
                    R.string.recap_period_weekly
                } else {
                    R.string.recap_period_monthly
                }
                Surface(
                    shape = CircleShape,
                    color = if (selected) colorScheme.primary else colorScheme.surfaceContainerHigh,
                    contentColor = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                    modifier = (if (fullWidth) Modifier.weight(1f) else Modifier)
                        .height(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { onSelectPeriod(period) }
                        .testTag("${testTagPrefix}_${period.id}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapMiniStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = CadenceShapes.medium,
        color = colorScheme.surface.copy(alpha = 0.68f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun findRecapFeaturedTrack(
    recap: MonthlyListeningRecap,
    allTracks: List<Track>
): Track? {
    if (allTracks.isEmpty()) return null
    if (recap.topTrackTitle.isNotBlank()) {
        allTracks.firstOrNull {
            it.title.equals(recap.topTrackTitle, ignoreCase = true) &&
                (recap.topTrackArtist.isBlank() || it.artist.equals(recap.topTrackArtist, ignoreCase = true))
        }?.let { return it }
    }
    if (!recap.topArtworkPath.isNullOrBlank()) {
        allTracks.firstOrNull { it.artworkPath == recap.topArtworkPath }?.let { return it }
    }
    return null
}
