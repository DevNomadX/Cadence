package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceSpacing

private val PlaceholderHeroShape = RoundedCornerShape(28.dp)
private val PlaceholderCardShape = RoundedCornerShape(24.dp)
private val PlaceholderBentoShape = RoundedCornerShape(22.dp)
private val PlaceholderArtShape = RoundedCornerShape(18.dp)
private val PlaceholderTileShape = RoundedCornerShape(20.dp)
private val PlaceholderBarShape = RoundedCornerShape(6.dp)

@Composable
private fun StaticBar(
    widthFraction: Float? = null,
    width: Dp? = null,
    height: Dp,
    color: Color,
    shape: Shape = PlaceholderBarShape,
    modifier: Modifier = Modifier
) {
    val sizedModifier = when {
        width != null -> modifier.width(width).height(height)
        widthFraction != null -> modifier.fillMaxWidth(widthFraction).height(height)
        else -> modifier.fillMaxWidth().height(height)
    }
    Box(
        modifier = sizedModifier
            .clip(shape)
            .background(color)
    )
}

@Composable
private fun StaticHeaderPlaceholder(
    cardColor: Color,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StaticBar(widthFraction = 0.62f, height = 26.dp, color = barColor)
            StaticBar(widthFraction = 0.44f, height = 14.dp, color = cardColor)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(cardColor)
            )
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(cardColor)
            )
        }
    }
}

/**
 * Static, zero-shimmer Home loading placeholder mirroring the real header,
 * Jump Back In hero card, Daily Picks row, and 2×2 library bento grid.
 */
@Composable
fun HomeLoadingPlaceholder(
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val cardColor = colorScheme.surfaceContainerLow
    val blockColor = colorScheme.surfaceContainerHigh
    val border = BorderStroke(
        CadenceBorders.width,
        colorScheme.outlineVariant.copy(alpha = CadenceBorders.CARD_ALPHA)
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("home_loading_placeholder"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .padding(top = statusBarTop + CadenceSpacing.xs, bottom = navBarBottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(CadenceSpacing.sectionGap)
        ) {
            StaticHeaderPlaceholder(cardColor = cardColor, barColor = blockColor)

            // Signature Jump Back In hero card silhouette
            Surface(
                shape = PlaceholderHeroShape,
                color = cardColor,
                border = border,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(176.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(PlaceholderArtShape)
                                .background(blockColor)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StaticBar(widthFraction = 0.42f, height = 12.dp, color = blockColor, shape = CircleShape)
                            StaticBar(widthFraction = 0.85f, height = 20.dp, color = blockColor)
                            StaticBar(widthFraction = 0.58f, height = 14.dp, color = blockColor)
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(blockColor)
                        )
                    }
                    StaticBar(height = 4.dp, color = blockColor, shape = CircleShape)
                }
            }

            // Daily Picks shelf silhouette
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StaticBar(width = 126.dp, height = 18.dp, color = blockColor)
                    StaticBar(width = 186.dp, height = 12.dp, color = cardColor)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    repeat(3) {
                        Column(
                            modifier = Modifier.width(124.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(124.dp)
                                    .clip(PlaceholderTileShape)
                                    .background(cardColor)
                            )
                            StaticBar(widthFraction = 0.82f, height = 13.dp, color = blockColor)
                            StaticBar(widthFraction = 0.55f, height = 11.dp, color = cardColor)
                        }
                    }
                }
            }

            // 2×2 Bento shortcuts silhouette
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                repeat(2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        repeat(2) {
                            Surface(
                                shape = PlaceholderBentoShape,
                                color = cardColor,
                                border = border,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(88.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(blockColor)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        StaticBar(widthFraction = 0.85f, height = 13.dp, color = blockColor)
                                        StaticBar(widthFraction = 0.52f, height = 10.dp, color = blockColor)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Static, zero-shimmer Discover loading placeholder mirroring the real header,
 * For This Moment hero card, Mood Playlists row, flagship mix card, and 2×2 insights grid.
 */
@Composable
fun DiscoverLoadingPlaceholder(
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val cardColor = colorScheme.surfaceContainerLow
    val blockColor = colorScheme.surfaceContainerHigh
    val border = BorderStroke(
        CadenceBorders.width,
        colorScheme.outlineVariant.copy(alpha = CadenceBorders.CARD_ALPHA)
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("discover_loading_placeholder"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .padding(top = statusBarTop + CadenceSpacing.xs, bottom = navBarBottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(CadenceSpacing.sectionGap)
        ) {
            StaticHeaderPlaceholder(cardColor = cardColor, barColor = blockColor)

            // "For This Moment" routine hero card silhouette
            Surface(
                shape = PlaceholderHeroShape,
                color = cardColor,
                border = border,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(172.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StaticBar(width = 88.dp, height = 18.dp, color = blockColor, shape = CircleShape)
                        StaticBar(widthFraction = 0.88f, height = 22.dp, color = blockColor)
                        StaticBar(widthFraction = 0.7f, height = 13.dp, color = blockColor)
                        Spacer(modifier = Modifier.height(4.dp))
                        StaticBar(width = 112.dp, height = 36.dp, color = blockColor, shape = CircleShape)
                    }
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(PlaceholderArtShape)
                            .background(blockColor)
                    )
                }
            }

            // Mood Playlists silhouette
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StaticBar(
                    width = 148.dp,
                    height = 18.dp,
                    color = blockColor,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    repeat(2) {
                        Surface(
                            shape = PlaceholderCardShape,
                            color = cardColor,
                            border = border,
                            modifier = Modifier
                                .weight(1f)
                                .height(132.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(blockColor)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StaticBar(widthFraction = 0.72f, height = 14.dp, color = blockColor)
                                    StaticBar(widthFraction = 0.45f, height = 11.dp, color = blockColor)
                                }
                            }
                        }
                    }
                }
            }

            // Made for you flagship mix card silhouette
            Surface(
                shape = PlaceholderCardShape,
                color = cardColor,
                border = border,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(128.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(PlaceholderArtShape)
                            .background(blockColor)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StaticBar(widthFraction = 0.75f, height = 18.dp, color = blockColor)
                        StaticBar(widthFraction = 0.55f, height = 13.dp, color = blockColor)
                        StaticBar(width = 96.dp, height = 30.dp, color = blockColor, shape = CircleShape)
                    }
                }
            }

            // 2×2 Listening Insights bento silhouette
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                repeat(2) {
                    Surface(
                        shape = PlaceholderBentoShape,
                        color = cardColor,
                        border = border,
                        modifier = Modifier
                            .weight(1f)
                            .height(84.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            StaticBar(widthFraction = 0.48f, height = 11.dp, color = blockColor)
                            StaticBar(widthFraction = 0.72f, height = 22.dp, color = blockColor)
                        }
                    }
                }
            }
        }
    }
}
