package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.intelligence.MoodSmartPlaylist
import com.example.data.intelligence.SmartMoodTag
import com.example.ui.components.ExpressiveArtworkFrame
import com.example.ui.components.FAST_THUMBNAIL_DECODE_PX
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceMotion
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceSpacing
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.opaqueOver

@Immutable
internal data class HomeMoodDisplay(
    val title: String,
    val subtitle: String,
    val topColor: Color,
    val bottomColor: Color,
    val accentColor: Color,
    val primaryText: Color,
    val secondaryText: Color
)

private data class MoodPalette(
    val top: Color,
    val bottom: Color,
    val accent: Color,
    val primary: Color,
    val secondary: Color
)

/**
 * Resolves theme-adaptive tonal colors and copy for rich Mood collection cards.
 * Moved out of HomeScreen into a shared component hosted on Discover.
 */
internal fun resolveHomeMoodDisplay(
    playlist: MoodSmartPlaylist,
    colorScheme: ColorScheme
): HomeMoodDisplay {
    val defaultTitle = when (playlist.collectionId) {
        "deep_focus" -> "Deep Focus"
        "slow_burn" -> "Slow Burn"
        "golden_hour" -> "Golden Hour"
        "high_voltage" -> "High Voltage"
        "fresh_arrivals" -> "Fresh Arrivals"
        else -> when (playlist.mood) {
            SmartMoodTag.LATE_NIGHT -> "Nostalgic Nights"
            SmartMoodTag.ACOUSTIC -> "Acoustic Sessions"
            SmartMoodTag.SOULFUL -> "Soulful Warmth"
            SmartMoodTag.UPBEAT -> "Upbeat Energy"
            SmartMoodTag.LOSSLESS_HIFI -> "Studio Lossless"
        }
    }
    val defaultSubtitle = when (playlist.collectionId) {
        "deep_focus" -> "Steady, distraction-free flow"
        "slow_burn" -> "Unrushed tempos after dark"
        "golden_hour" -> "Warm mid-tempo comfort"
        "high_voltage" -> "Fast cuts & bright punch"
        "fresh_arrivals" -> "Recent adds & unplayed gems"
        else -> when (playlist.mood) {
            SmartMoodTag.LATE_NIGHT -> "Melodies that stay with you"
            SmartMoodTag.ACOUSTIC -> "Warm strings & stripped-back takes"
            SmartMoodTag.SOULFUL -> "Rich vocals & timeless grooves"
            SmartMoodTag.UPBEAT -> "Bright rhythms to lift the room"
            SmartMoodTag.LOSSLESS_HIFI -> "Uncompressed master-grade sound"
        }
    }
    val hasCustomTitle = playlist.title.isNotBlank() &&
        playlist.title != playlist.mood.label &&
        playlist.title != defaultTitle
    val bg = colorScheme.background
    val low = colorScheme.surfaceContainerLow
    val highest = colorScheme.surfaceContainerHighest
    val (top, bottom, accent, primary, secondary) = when (playlist.collectionId) {
        "deep_focus" -> MoodPalette(
            top = colorScheme.tertiaryContainer.opaqueOver(highest, 0.44f),
            bottom = colorScheme.surfaceContainerHigh.opaqueOver(bg, 0.98f),
            accent = colorScheme.tertiary,
            primary = colorScheme.onSurface,
            secondary = colorScheme.onSurfaceVariant
        )
        "slow_burn" -> MoodPalette(
            top = colorScheme.secondaryContainer.opaqueOver(low, 0.88f),
            bottom = colorScheme.surfaceContainerHigh.opaqueOver(bg, 0.96f),
            accent = colorScheme.secondary,
            primary = colorScheme.onSecondaryContainer,
            secondary = colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
        )
        "golden_hour" -> MoodPalette(
            top = colorScheme.primaryContainer.opaqueOver(highest, 0.50f),
            bottom = colorScheme.surfaceContainerHigh.opaqueOver(bg, 0.98f),
            accent = colorScheme.primary,
            primary = colorScheme.onSurface,
            secondary = colorScheme.onSurfaceVariant
        )
        "high_voltage" -> MoodPalette(
            top = colorScheme.primaryContainer.opaqueOver(bg, 0.94f),
            bottom = colorScheme.tertiaryContainer.opaqueOver(low, 0.72f),
            accent = colorScheme.primary,
            primary = colorScheme.onPrimaryContainer,
            secondary = colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
        )
        "fresh_arrivals" -> MoodPalette(
            top = colorScheme.tertiaryContainer.opaqueOver(bg, 0.92f),
            bottom = colorScheme.secondaryContainer.opaqueOver(low, 0.76f),
            accent = colorScheme.tertiary,
            primary = colorScheme.onTertiaryContainer,
            secondary = colorScheme.onTertiaryContainer.copy(alpha = 0.78f)
        )
        else -> when (playlist.mood) {
            SmartMoodTag.LATE_NIGHT -> MoodPalette(
                top = colorScheme.secondaryContainer.opaqueOver(bg, 0.96f),
                bottom = colorScheme.secondaryContainer.opaqueOver(low, 0.84f),
                accent = colorScheme.secondary,
                primary = colorScheme.onSecondaryContainer,
                secondary = colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
            )
            SmartMoodTag.ACOUSTIC -> MoodPalette(
                top = colorScheme.tertiaryContainer.opaqueOver(bg, 0.96f),
                bottom = colorScheme.tertiaryContainer.opaqueOver(low, 0.84f),
                accent = colorScheme.tertiary,
                primary = colorScheme.onTertiaryContainer,
                secondary = colorScheme.onTertiaryContainer.copy(alpha = 0.78f)
            )
            SmartMoodTag.SOULFUL -> MoodPalette(
                top = colorScheme.primaryContainer.opaqueOver(bg, 0.96f),
                bottom = colorScheme.primaryContainer.opaqueOver(low, 0.84f),
                accent = colorScheme.primary,
                primary = colorScheme.onPrimaryContainer,
                secondary = colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
            )
            SmartMoodTag.UPBEAT -> MoodPalette(
                top = colorScheme.secondaryContainer.opaqueOver(highest, 0.56f),
                bottom = colorScheme.surfaceContainerHigh.opaqueOver(bg, 0.98f),
                accent = colorScheme.secondary,
                primary = colorScheme.onSurface,
                secondary = colorScheme.onSurfaceVariant
            )
            SmartMoodTag.LOSSLESS_HIFI -> MoodPalette(
                top = colorScheme.tertiaryContainer.opaqueOver(highest, 0.56f),
                bottom = colorScheme.surfaceContainerHigh.opaqueOver(bg, 0.98f),
                accent = colorScheme.tertiary,
                primary = colorScheme.onSurface,
                secondary = colorScheme.onSurfaceVariant
            )
        }
    }
    return HomeMoodDisplay(
        title = if (hasCustomTitle) playlist.title else defaultTitle,
        subtitle = if (hasCustomTitle && playlist.subtitle.isNotBlank()) playlist.subtitle else defaultSubtitle,
        topColor = top,
        bottomColor = bottom,
        accentColor = accent,
        primaryText = primary,
        secondaryText = secondary
    )
}

/**
 * Rich M3 Expressive Mood Collection Card (moved from Home to Discover).
 */
@Composable
internal fun MoodCollectionCard(
    playlist: MoodSmartPlaylist,
    artworkShape: ExpressiveArtworkShape,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    testTag: String = "discover_mood_card_${playlist.collectionId}",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLowEndMode = LocalPerformanceMode.current
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!isLowEndMode && isPressed) CadenceMotion.PRESSED_SCALE else 1f,
        animationSpec = CadenceMotion.pressScaleSpec(isLowEndMode),
        label = "mood_collection_card_scale"
    )
    val display = remember(playlist.collectionId, playlist.mood, playlist.title, playlist.subtitle, colorScheme) {
        resolveHomeMoodDisplay(playlist, colorScheme)
    }
    val gradient = remember(display.topColor, display.bottomColor) {
        Brush.verticalGradient(listOf(display.topColor, display.bottomColor))
    }
    val badgeBg = remember(colorScheme.surface, display.topColor) {
        colorScheme.surface.opaqueOver(display.topColor, 0.28f)
    }
    val leadTrack = playlist.tracks.firstOrNull()
    val countLabel = if (playlist.tracks.size == 1) {
        stringResource(R.string.home_count_songs_singular, playlist.tracks.size)
    } else {
        stringResource(R.string.home_count_songs_plural, playlist.tracks.size)
    }
    val hasCustomTitle = playlist.title.isNotBlank() &&
        playlist.title != playlist.mood.label &&
        playlist.title != display.title
    val localizedTitle = if (hasCustomTitle) {
        playlist.title
    } else {
        when (playlist.collectionId) {
            "deep_focus" -> stringResource(R.string.mood_title_deep_focus)
            "slow_burn" -> stringResource(R.string.mood_title_slow_burn)
            "golden_hour" -> stringResource(R.string.mood_title_golden_hour)
            "high_voltage" -> stringResource(R.string.mood_title_high_voltage)
            "fresh_arrivals" -> stringResource(R.string.mood_title_fresh_arrivals)
            else -> when (playlist.mood) {
                SmartMoodTag.LATE_NIGHT -> stringResource(R.string.mood_title_late_night)
                SmartMoodTag.ACOUSTIC -> stringResource(R.string.mood_title_acoustic)
                SmartMoodTag.SOULFUL -> stringResource(R.string.mood_title_soulful)
                SmartMoodTag.UPBEAT -> stringResource(R.string.mood_title_upbeat)
                SmartMoodTag.LOSSLESS_HIFI -> stringResource(R.string.mood_title_lossless)
            }
        }
    }
    val localizedSubtitle = if (hasCustomTitle && playlist.subtitle.isNotBlank()) {
        playlist.subtitle
    } else {
        when (playlist.collectionId) {
            "deep_focus" -> stringResource(R.string.mood_sub_deep_focus)
            "slow_burn" -> stringResource(R.string.mood_sub_slow_burn)
            "golden_hour" -> stringResource(R.string.mood_sub_golden_hour)
            "high_voltage" -> stringResource(R.string.mood_sub_high_voltage)
            "fresh_arrivals" -> stringResource(R.string.mood_sub_fresh_arrivals)
            else -> when (playlist.mood) {
                SmartMoodTag.LATE_NIGHT -> stringResource(R.string.mood_sub_late_night)
                SmartMoodTag.ACOUSTIC -> stringResource(R.string.mood_sub_acoustic)
                SmartMoodTag.SOULFUL -> stringResource(R.string.mood_sub_soulful)
                SmartMoodTag.UPBEAT -> stringResource(R.string.mood_sub_upbeat)
                SmartMoodTag.LOSSLESS_HIFI -> stringResource(R.string.mood_sub_lossless)
            }
        }
    }

    Surface(
        shape = CadenceShapes.card,
        color = display.topColor,
        border = BorderStroke(CadenceBorders.width, display.accentColor.copy(alpha = 0.20f)),
        modifier = modifier
            .testTag(testTag)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .width(232.dp)
            .heightIn(min = 144.dp)
            .clip(CadenceShapes.card)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(gradient)
                .drawBehind {
                    drawCircle(
                        color = display.accentColor.copy(alpha = 0.08f),
                        radius = size.height * 0.65f,
                        center = Offset(size.width * 0.94f, size.height * 0.96f)
                    )
                }
                .padding(CadenceSpacing.md),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    shape = CadenceShapes.row,
                    color = Color.Transparent,
                    border = BorderStroke(CadenceBorders.width, display.primaryText.copy(alpha = 0.14f)),
                    modifier = Modifier.size(54.dp)
                ) {
                    ExpressiveArtworkFrame(
                        track = leadTrack,
                        artworkShape = artworkShape,
                        isPlaying = false,
                        animateScale = false,
                        decodeSizePx = FAST_THUMBNAIL_DECODE_PX,
                        shapeOverride = CadenceShapes.row,
                        showHairlineBorder = false,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = badgeBg,
                    border = BorderStroke(CadenceBorders.width, display.accentColor.copy(alpha = 0.22f))
                ) {
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = display.primaryText,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = localizedTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = DisplayFontFamily,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp
                    ),
                    color = display.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = localizedSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = display.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
