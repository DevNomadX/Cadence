package com.example.ui.components.foundation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Track
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceSpacing
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.opaqueOver

/**
 * Reusable M3 Expressive track row with guaranteed 48.dp favorite & overflow touch targets
 * and consistent spacing/radii tokens.
 */
@Composable
fun CadenceTrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "${track.artist} • ${track.album}",
    artworkShape: ExpressiveArtworkShape = ExpressiveArtworkShape.SQUIRCLE,
    isCurrent: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    trailingBadge: (@Composable RowScope.() -> Unit)? = null,
    containerColor: Color = if (isCurrent) {
        MaterialTheme.colorScheme.secondaryContainer.opaqueOver(
            MaterialTheme.colorScheme.surfaceContainerLow,
            0.58f
        )
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    },
    testTag: String? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val border = if (isCurrent) {
        BorderStroke(
            CadenceBorders.width,
            colorScheme.primary.copy(alpha = 0.35f)
        )
    } else {
        null
    }

    Surface(
        shape = CadenceShapes.row,
        color = containerColor,
        border = border,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(CadenceShapes.row)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = CadenceSpacing.sm,
                    end = CadenceSpacing.xxs,
                    top = CadenceSpacing.xs,
                    bottom = CadenceSpacing.xs
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.sm)
        ) {
            TrackArtwork(
                artworkUri = track.artworkPath,
                seed = track.title.ifBlank { track.id },
                contentDescription = stringResource(R.string.album_art_cd, track.title),
                shape = artworkShape.toComposeShape(),
                artworkResId = track.artworkResId,
                decodeSizePx = 144,
                trackId = track.id,
                modifier = Modifier.size(48.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold
                    ),
                    color = if (isCurrent) colorScheme.primary else colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CadenceSpacing.xxs)
                ) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (trailingBadge != null) {
                        trailingBadge()
                    }
                }
            }

            if (onToggleFavorite != null) {
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.testTag("cadence_row_favorite_${track.id}")
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) {
                            Icons.Rounded.Favorite
                        } else {
                            Icons.Outlined.FavoriteBorder
                        },
                        contentDescription = stringResource(R.string.action_favorite),
                        tint = if (track.isFavorite) colorScheme.primary else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.testTag("cadence_row_more_${track.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.action_more_options),
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
