package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.Track
import com.example.data.TrackGroup
import com.example.ui.components.ExpressiveArtworkFrame
import com.example.ui.components.FAST_THUMBNAIL_DECODE_PX
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceSpacing
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.opaqueOver

/**
 * Pure helper computing responsive album grid column count from available width.
 */
internal fun resolveAlbumGridColumns(maxWidthDp: Float): Int = when {
    maxWidthDp >= 840f -> 4
    maxWidthDp >= 600f -> 3
    else -> 2
}

/**
 * Pure helper toggling a track ID in a multi-select set.
 */
internal fun toggleTrackSelection(selected: Set<String>, trackId: String): Set<String> =
    if (trackId in selected) selected - trackId else selected + trackId

/**
 * Responsive Album Grid row (rendered inside Library's LazyColumn to keep a single scroll container).
 */
@Composable
internal fun LibraryAlbumGridRow(
    albumsInRow: List<TrackGroup>,
    columns: Int,
    artworkShape: ExpressiveArtworkShape,
    surfaceColor: androidx.compose.ui.graphics.Color,
    border: BorderStroke,
    onOpenAlbum: (TrackGroup) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CadenceSpacing.screenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.sm)
    ) {
        albumsInRow.forEach { group ->
            val onClick = remember(group, onOpenAlbum) { { onOpenAlbum(group) } }
            AlbumGridCard(
                group = group,
                artworkShape = artworkShape,
                surfaceColor = surfaceColor,
                border = border,
                onClick = onClick,
                modifier = Modifier.weight(1f)
            )
        }
        repeat((columns - albumsInRow.size).coerceAtLeast(0)) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun AlbumGridCard(
    group: TrackGroup,
    artworkShape: ExpressiveArtworkShape,
    surfaceColor: androidx.compose.ui.graphics.Color,
    border: BorderStroke,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val performanceMode = LocalPerformanceMode.current
    val albumDecodePx = if (performanceMode) 256 else 384
    Surface(
        onClick = onClick,
        shape = CadenceShapes.card,
        color = surfaceColor,
        border = border,
        modifier = modifier
            .testTag("album_grid_card_${group.key}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CadenceSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(CadenceSpacing.xs)
        ) {
            Surface(
                shape = CadenceShapes.small,
                color = colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                ExpressiveArtworkFrame(
                    track = group.coverTrack,
                    artworkShape = artworkShape,
                    isPlaying = false,
                    animateScale = false,
                    decodeSizePx = albumDecodePx,
                    shapeOverride = CadenceShapes.small,
                    showHairlineBorder = false,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CadenceSpacing.xxs, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = DisplayFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.subtitle.ifBlank { "${group.trackCount} tracks" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${group.trackCount}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Contextual top bar displayed while Library tracks are multi-selected.
 * Every control maintains a 48dp accessible hit target.
 */
@Composable
internal fun LibrarySelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClearSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onPlaySelected: () -> Unit,
    onQueueSelected: () -> Unit,
    onAddSelectedToPlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val selectionBarColor = remember(colorScheme.primaryContainer, colorScheme.background) {
        colorScheme.primaryContainer.opaqueOver(colorScheme.background, 0.90f)
    }
    Surface(
        color = selectionBarColor,
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .testTag("library_selection_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CadenceSpacing.xs, vertical = CadenceSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(CadenceSpacing.xxs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClearSelection,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("library_selection_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.library_selection_clear_cd),
                        tint = colorScheme.onPrimaryContainer
                    )
                }

                Text(
                    text = stringResource(R.string.library_selection_count, selectedCount),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = DisplayFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Surface(
                    onClick = onToggleSelectAll,
                    shape = CircleShape,
                    color = colorScheme.surface.opaqueOver(selectionBarColor, 0.85f),
                    border = BorderStroke(CadenceBorders.width, colorScheme.outlineVariant.copy(alpha = CadenceBorders.CARD_ALPHA)),
                    modifier = Modifier
                        .padding(end = CadenceSpacing.xs)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("library_selection_select_all_button")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(
                                if (allSelected) R.string.library_selection_none else R.string.library_selection_all
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CadenceSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SelectionActionPill(
                    icon = Icons.Rounded.PlayArrow,
                    label = stringResource(R.string.action_play),
                    onClick = onPlaySelected,
                    testTag = "library_selection_play_button",
                    modifier = Modifier.weight(1f)
                )
                SelectionActionPill(
                    icon = CadenceIcons.QueueMusic,
                    label = stringResource(R.string.action_add_to_queue),
                    onClick = onQueueSelected,
                    testTag = "library_selection_queue_button",
                    modifier = Modifier.weight(1f)
                )
                FilledTonalIconButton(
                    onClick = onAddSelectedToPlaylist,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("library_selection_playlist_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.action_add_to_playlist)
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colorScheme.primary,
        contentColor = colorScheme.onPrimary,
        modifier = modifier
            .height(48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Wraps a track row with non-destructive horizontal swipe actions:
 * - Swipe right -> Play Next
 * - Swipe left -> Add to Queue
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeableLibraryTrackContainer(
    track: Track,
    enabled: Boolean,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (!enabled) {
        Box(modifier = modifier) { content() }
        return
    }
    val haptic = LocalHapticFeedback.current
    val colorScheme = MaterialTheme.colorScheme
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPlayNext(track)
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAddToQueue(track)
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
        positionalThreshold = { totalDistance -> totalDistance * 0.28f }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            val isStartToEnd = dir == SwipeToDismissBoxValue.StartToEnd
            val isEndToStart = dir == SwipeToDismissBoxValue.EndToStart
            val bgColor = when {
                isStartToEnd -> colorScheme.primaryContainer
                isEndToStart -> colorScheme.tertiaryContainer
                else -> colorScheme.surface.copy(alpha = 0f)
            }
            val fgColor = when {
                isStartToEnd -> colorScheme.onPrimaryContainer
                isEndToStart -> colorScheme.onTertiaryContainer
                else -> colorScheme.onSurfaceVariant
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = CadenceSpacing.screenHorizontal)
                    .clip(CadenceShapes.cardCompact)
                    .background(bgColor)
                    .padding(horizontal = CadenceSpacing.lg),
                contentAlignment = if (isStartToEnd) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                if (isStartToEnd) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.action_play_next),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = fgColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                } else if (isEndToStart) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.action_add_to_queue),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = fgColor,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(
                            imageVector = CadenceIcons.QueueMusic,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        },
        content = { content() }
    )
}

/**
 * Small circular selection indicator overlay shown on a track row's artwork during multi-select.
 */
@Composable
internal fun TrackSelectionCheckBadge(
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (isSelected) colorScheme.primary else colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(
            width = if (isSelected) 0.dp else 1.5.dp,
            color = if (isSelected) colorScheme.primary else colorScheme.outline
        ),
        modifier = modifier.size(24.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.library_track_selected_cd),
                    tint = colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
