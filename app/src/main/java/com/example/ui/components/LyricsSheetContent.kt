package com.example.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.Track
import com.example.data.formatDuration
import com.example.data.lyrics.LyricLine
import com.example.data.lyrics.LyricsUiState
import com.example.data.lyrics.TrackLyrics
import com.example.playback.PlaybackProgress
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val WORD_SYNC_TICK_MS = 48L
private const val MAX_INTERPOLATION_LEAD_MS = 320L
private const val ACTIVE_LINE_LEAD_TOLERANCE_MS = 120L

/**
 * Offline Lyrics modal sheet supporting:
 * - Word-by-word Enhanced LRC (`ELRC`) karaoke highlighting rendered inside a single [Text]
 *   with [AnnotatedString] spans so native Android BiDi shaping and Arabic/Persian/Urdu cursive
 *   ligatures remain completely intact.
 * - Automatic per-line script direction via [TextDirection.Content] (RTL for Arabic/Persian/Urdu,
 *   LTR for Latin/Bengali/CJK).
 * - Subtle background vocal styling (`bg:` / `[bg:...]`), tap-to-seek, smart auto-scroll centering,
 *   and a floating Material 3 Expressive "Sync" pill when the user scrolls manually.
 */
@Composable
fun LyricsSheetContent(
    track: Track,
    lyricsState: LyricsUiState,
    progressFlow: StateFlow<PlaybackProgress>,
    onSeekToMs: (Long) -> Unit,
    isPlaying: Boolean = true,
    playbackSpeed: Float = 1.0f
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("lyrics_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LyricsHeader(
            track = track,
            sourceLabel = (lyricsState as? LyricsUiState.Available)?.lyrics?.sourceLabel.orEmpty()
        )

        when (lyricsState) {
            is LyricsUiState.Idle,
            is LyricsUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }

            is LyricsUiState.Empty -> {
                LyricsEmptyCard()
            }

            is LyricsUiState.Available -> {
                LyricsBodyContent(
                    lyrics = lyricsState.lyrics,
                    progressFlow = progressFlow,
                    isPlaying = isPlaying,
                    playbackSpeed = playbackSpeed,
                    onSeekToMs = onSeekToMs
                )
            }
        }
    }
}

@Composable
private fun LyricsHeader(
    track: Track,
    sourceLabel: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = CadenceIcons.Lyrics,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (sourceLabel.isNotBlank()) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier
                    .semantics(mergeDescendants = true) {}
                    .testTag("lyrics_source_badge")
            ) {
                Text(
                    text = sourceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun LyricsEmptyCard() {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lyrics_empty_state")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = CadenceIcons.Lyrics,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = stringResource(R.string.lyrics_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.lyrics_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LyricsBodyContent(
    lyrics: TrackLyrics,
    progressFlow: StateFlow<PlaybackProgress>,
    isPlaying: Boolean,
    playbackSpeed: Float,
    onSeekToMs: (Long) -> Unit
) {
    val performanceMode = LocalPerformanceMode.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val basePositionMs by remember(progressFlow) {
        progressFlow.map { it.positionMs }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = progressFlow.value.positionMs)

    // Lightweight local interpolation strictly while word-synced lyrics are open and playing
    var interpolatedPositionMs by remember(lyrics.trackId) { mutableLongStateOf(basePositionMs) }
    var anchorPosMs by remember(lyrics.trackId) { mutableLongStateOf(basePositionMs) }
    var anchorRealtimeMs by remember(lyrics.trackId) { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    LaunchedEffect(basePositionMs) {
        anchorPosMs = basePositionMs
        anchorRealtimeMs = SystemClock.elapsedRealtime()
        interpolatedPositionMs = basePositionMs
    }

    LaunchedEffect(lyrics.trackId, lyrics.isWordSynced, isPlaying, playbackSpeed, performanceMode) {
        if (!lyrics.isWordSynced || !isPlaying || performanceMode) {
            interpolatedPositionMs = anchorPosMs
            return@LaunchedEffect
        }
        val safeSpeed = playbackSpeed.coerceIn(0.5f, 3.0f)
        while (isActive) {
            val elapsedWallMs = (SystemClock.elapsedRealtime() - anchorRealtimeMs).coerceAtLeast(0L)
            val deltaAudioMs = (elapsedWallMs * safeSpeed).toLong().coerceAtMost(MAX_INTERPOLATION_LEAD_MS)
            interpolatedPositionMs = anchorPosMs + deltaAudioMs
            delay(WORD_SYNC_TICK_MS)
        }
    }

    val effectivePositionMs = if (lyrics.isWordSynced && !performanceMode) {
        interpolatedPositionMs
    } else {
        basePositionMs
    }

    val activeIndex by remember(lyrics) {
        derivedStateOf {
            if (!lyrics.isSynced) {
                -1
            } else {
                findActiveLyricLineIndex(lyrics.lines, effectivePositionMs)
            }
        }
    }

    var autoScrollEnabled by remember(lyrics.trackId) { mutableStateOf(true) }
    var isProgrammaticScroll by remember(lyrics.trackId) { mutableStateOf(false) }

    // Detect manual scrolling without confusing programmatic auto-scroll animations
    LaunchedEffect(listState, lyrics.isSynced) {
        if (!lyrics.isSynced) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling && !isProgrammaticScroll) {
                    autoScrollEnabled = false
                }
            }
    }

    // Center the active line smoothly whenever activeIndex changes while auto-scroll is active
    LaunchedEffect(activeIndex, autoScrollEnabled) {
        if (lyrics.isSynced && autoScrollEnabled && activeIndex in lyrics.lines.indices) {
            isProgrammaticScroll = true
            try {
                val viewportHeight = listState.layoutInfo.viewportSize.height
                val centerOffset = if (viewportHeight > 0) -(viewportHeight / 3) else 0
                if (performanceMode) {
                    listState.scrollToItem(activeIndex, centerOffset)
                } else {
                    listState.animateScrollToItem(activeIndex, centerOffset)
                }
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp, max = 440.dp)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lyrics_lines_list"),
            contentPadding = PaddingValues(top = 8.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(
                items = lyrics.lines,
                key = { idx, line -> "lyric_${idx}_${line.timestampMs ?: -1L}" },
                contentType = { _, line ->
                    when {
                        line.text.isEmpty() -> "spacer"
                        line.isWordSynced -> "word_synced_line"
                        else -> "lyric_line"
                    }
                }
            ) { idx, line ->
                if (line.text.isEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                } else {
                    val isActive = lyrics.isSynced && idx == activeIndex
                    val isPast = lyrics.isSynced && activeIndex >= 0 && idx < activeIndex
                    LyricLineRow(
                        line = line,
                        index = idx,
                        isSyncedTrack = lyrics.isSynced,
                        isActive = isActive,
                        isPast = isPast,
                        // Only pass rapidly changing position to the active word-synced line to avoid
                        // recomposing inactive rows every frame!
                        activePositionMs = if (isActive && line.isWordSynced) effectivePositionMs else -1L,
                        onTapSeek = { ts ->
                            autoScrollEnabled = true
                            onSeekToMs(ts)
                        }
                    )
                }
            }
        }

        // Floating Material 3 Expressive "Sync" pill when user manually browses synced lyrics
        val resumeSyncCd = stringResource(R.string.lyrics_resume_sync_cd)
        AnimatedVisibility(
            visible = lyrics.isSynced && !autoScrollEnabled && activeIndex >= 0,
            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.88f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.88f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 6.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    autoScrollEnabled = true
                    if (activeIndex in lyrics.lines.indices) {
                        scope.launch {
                            isProgrammaticScroll = true
                            try {
                                val viewportHeight = listState.layoutInfo.viewportSize.height
                                val centerOffset = if (viewportHeight > 0) -(viewportHeight / 3) else 0
                                listState.animateScrollToItem(activeIndex, centerOffset)
                            } finally {
                                isProgrammaticScroll = false
                            }
                        }
                    }
                },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = resumeSyncCd }
                    .testTag("lyrics_resume_sync_button")
            ) {
                Icon(
                    imageVector = CadenceIcons.GraphicEq,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.lyrics_resume_sync),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun LyricLineRow(
    line: LyricLine,
    index: Int,
    isSyncedTrack: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    activePositionMs: Long,
    onTapSeek: (Long) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (isActive) {
            colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 220),
        label = "lyric_line_container"
    )

    val sungColor = if (line.isBackgroundVocal) colorScheme.secondary else colorScheme.primary
    val upcomingInActiveColor = colorScheme.onSurface.copy(
        alpha = if (line.isBackgroundVocal) 0.44f else 0.48f
    )
    val inactiveColor = when {
        !isSyncedTrack -> colorScheme.onSurface
        isPast -> colorScheme.onSurfaceVariant.copy(alpha = if (line.isBackgroundVocal) 0.45f else 0.56f)
        else -> colorScheme.onSurfaceVariant.copy(alpha = if (line.isBackgroundVocal) 0.70f else 0.86f)
    }

    val baseTextStyle = when {
        line.isBackgroundVocal && isActive -> MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
            textDirection = TextDirection.Content
        )

        line.isBackgroundVocal -> MaterialTheme.typography.bodyMedium.copy(
            textDirection = TextDirection.Content
        )

        isActive -> MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.Bold,
            textDirection = TextDirection.Content
        )

        else -> MaterialTheme.typography.bodyLarge.copy(
            textDirection = TextDirection.Content
        )
    }

    val timestamp = line.timestampMs
    val horizontalIndent = if (line.isBackgroundVocal) 16.dp else 0.dp
    val rowModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = horizontalIndent)
        .clip(RoundedCornerShape(16.dp))
        .then(
            if (timestamp != null) {
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onTapSeek(timestamp) }
            } else {
                Modifier
            }
        )
        .testTag("lyric_line_$index")

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(16.dp),
        modifier = rowModifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (timestamp != null) {
                Text(
                    text = formatDuration(timestamp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = if (isActive) sungColor else colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                )
            }

            if (isActive && line.isWordSynced && activePositionMs >= 0L) {
                val annotated = buildWordSyncedAnnotatedString(
                    line = line,
                    positionMs = activePositionMs,
                    sungColor = sungColor,
                    upcomingColor = upcomingInActiveColor
                )
                Text(
                    text = annotated,
                    style = baseTextStyle,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("lyric_word_synced_active")
                )
            } else {
                Text(
                    text = line.text,
                    style = baseTextStyle,
                    color = if (isActive) sungColor else inactiveColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Builds a single [AnnotatedString] with per-word [SpanStyle] color interpolation.
 * Keeping the entire line inside one `Text` composable guarantees native Android BiDi layout
 * and unbroken Arabic/Persian/Urdu cursive ligature shaping across word boundaries.
 */
internal fun buildWordSyncedAnnotatedString(
    line: LyricLine,
    positionMs: Long,
    sungColor: Color,
    upcomingColor: Color
): AnnotatedString = buildAnnotatedString {
    val words = line.words
    for (i in words.indices) {
        val word = words[i]
        val startMs = word.startTimeMs
        val endMs = word.endTimeMs ?: (startMs + 600L)
        val duration = (endMs - startMs).coerceAtLeast(1L)

        val progress = when {
            positionMs >= endMs -> 1f
            positionMs <= startMs -> 0f
            else -> ((positionMs - startMs).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        }

        val wordColor = when {
            progress >= 1f -> sungColor
            progress <= 0f -> upcomingColor
            else -> lerp(upcomingColor, sungColor, progress)
        }
        val weight = if (progress > 0f) FontWeight.Bold else FontWeight.Medium

        withStyle(SpanStyle(color = wordColor, fontWeight = weight)) {
            append(word.text)
        }
    }
}

internal fun findActiveLyricLineIndex(
    lines: List<LyricLine>,
    positionMs: Long
): Int {
    var active = -1
    for (i in lines.indices) {
        val ts = lines[i].timestampMs ?: continue
        if (ts <= positionMs + ACTIVE_LINE_LEAD_TOLERANCE_MS) {
            active = i
        } else {
            break
        }
    }
    return active
}
