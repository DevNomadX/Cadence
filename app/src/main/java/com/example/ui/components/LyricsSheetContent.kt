package com.example.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.Track
import com.example.data.formatDuration
import com.example.data.lyrics.LyricLine
import com.example.data.lyrics.LyricsUiState
import com.example.data.lyrics.TrackLyrics
import com.example.playback.PlaybackProgress
import com.example.ui.icons.CadenceIcons
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceTypeTokens
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.opaqueOver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val WORD_SYNC_TICK_MS = 48L
private const val MAX_INTERPOLATION_LEAD_MS = 320L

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
    playbackSpeed: Float = 1.0f,
    isSheetExpanded: Boolean = true,
    onVisibilityChanged: (Boolean) -> Unit = {},
    onQueryLivePositionMs: (() -> Long)? = null
) {
    // Only engage 48ms high-frequency polling once the sheet has finished sliding open
    // and playback is actively running (avoids fighting entrance animation or polling while paused).
    val shouldPollHighFrequency = isSheetExpanded && isPlaying
    DisposableEffect(onVisibilityChanged, shouldPollHighFrequency) {
        onVisibilityChanged(shouldPollHighFrequency)
        onDispose { onVisibilityChanged(false) }
    }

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
                        .height(440.dp),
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
                    isSheetExpanded = isSheetExpanded,
                    onSeekToMs = onSeekToMs,
                    onQueryLivePositionMs = onQueryLivePositionMs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 440.dp)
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
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(40.dp)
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
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lyrics_header_title")
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lyrics_header_artist")
            )
            if (sourceLabel.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("lyrics_source_badge")
                ) {
                    Text(
                        text = sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsEmptyCard() {
    Surface(
        shape = CadenceShapes.cardMedium,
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
    isSheetExpanded: Boolean,
    onSeekToMs: (Long) -> Unit,
    onQueryLivePositionMs: (() -> Long)? = null,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val scope = rememberCoroutineScope()

    // Compute initial active line synchronously so LazyListState starts directly at the current
    // playback line on Frame 1 instead of composing/animating across 30+ preceding rows.
    val initialPositionMs = remember(lyrics, progressFlow) { progressFlow.value.positionMs }
    val initialActiveIndex = remember(lyrics, initialPositionMs) {
        if (lyrics.isSynced && lyrics.lines.isNotEmpty()) {
            findActiveLyricLineIndex(lyrics.lines, initialPositionMs)
                .coerceIn(0, lyrics.lines.lastIndex)
        } else {
            0
        }
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialActiveIndex
    )

    // Pre-cache static AnnotatedStrings and BiDi direction flags once per TrackLyrics so opening
    // or scrolling never allocates/measures BiDi spans for inactive rows.
    val staticLineTexts = remember(lyrics) {
        Array(lyrics.lines.size) { idx -> AnnotatedString(lyrics.lines[idx].text) }
    }
    val lineIsRtlFlags = remember(lyrics) {
        BooleanArray(lyrics.lines.size) { idx -> isRtlText(lyrics.lines[idx].text) }
    }

    // Reactive millisecond position state updated both by progressFlow emissions and
    // by a continuous 48ms high-frequency playback ticker once the sheet is expanded & playing.
    val livePositionState = remember(lyrics.trackId, progressFlow) {
        mutableLongStateOf(initialPositionMs)
    }
    var anchorPosMs by remember(lyrics.trackId, progressFlow) {
        mutableLongStateOf(initialPositionMs)
    }
    var anchorRealtimeMs by remember(lyrics.trackId, progressFlow) {
        mutableLongStateOf(SystemClock.elapsedRealtime())
    }

    LaunchedEffect(lyrics.trackId, progressFlow) {
        progressFlow
            .map { it.positionMs }
            .distinctUntilChanged()
            .collect { pos ->
                anchorPosMs = pos
                anchorRealtimeMs = SystemClock.elapsedRealtime()
                livePositionState.longValue = pos
            }
    }

    // Defer 48ms live polling until the sheet has finished sliding open AND audio is playing
    LaunchedEffect(
        lyrics.trackId,
        lyrics.isSynced,
        isPlaying,
        isSheetExpanded,
        playbackSpeed,
        onQueryLivePositionMs
    ) {
        if (!lyrics.isSynced || !isPlaying || !isSheetExpanded) return@LaunchedEffect
        val safeSpeed = playbackSpeed.coerceIn(0.5f, 3.0f)
        while (isActive) {
            val nextPos = if (onQueryLivePositionMs != null) {
                onQueryLivePositionMs().coerceAtLeast(0L)
            } else {
                val elapsedWallMs = (SystemClock.elapsedRealtime() - anchorRealtimeMs).coerceAtLeast(0L)
                val deltaAudioMs = (elapsedWallMs * safeSpeed).toLong()
                    .coerceAtMost(MAX_INTERPOLATION_LEAD_MS)
                anchorPosMs + deltaAudioMs
            }
            livePositionState.longValue = nextPos
            delay(WORD_SYNC_TICK_MS)
        }
    }

    // Read Compose State inside derivedStateOf so activeIndex updates reactively as playback
    // progresses, while ensuring inactive LazyColumn rows only recompose on line transitions.
    val activeIndex by remember(lyrics, livePositionState) {
        derivedStateOf {
            if (!lyrics.isSynced) {
                -1
            } else {
                findActiveLyricLineIndex(lyrics.lines, livePositionState.longValue)
            }
        }
    }

    var autoScrollEnabled by remember(lyrics, lyrics.trackId) { mutableStateOf(true) }
    var isUserDragging by remember(lyrics, lyrics.trackId) { mutableStateOf(false) }
    var hasCompletedInitialSnap by remember(lyrics, lyrics.trackId) { mutableStateOf(false) }

    // Distinguish genuine user touch drags via InteractionSource so programmatic
    // centering scrolls never lock out auto-scroll or trigger the Sync pill.
    LaunchedEffect(listState, lyrics, lyrics.isSynced) {
        if (!lyrics.isSynced) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    isUserDragging = true
                    autoScrollEnabled = false
                }

                is DragInteraction.Stop,
                is DragInteraction.Cancel -> {
                    isUserDragging = false
                }
            }
        }
    }

    // Frame-1 instant center snap (no scroll animation competing with ModalBottomSheet entrance)
    LaunchedEffect(lyrics, lyrics.trackId) {
        if (lyrics.isSynced && lyrics.lines.isNotEmpty()) {
            val snapTarget = if (activeIndex in lyrics.lines.indices) activeIndex else initialActiveIndex
            listState.scrollActiveLineToCenter(
                targetIndex = snapTarget,
                totalItems = lyrics.lines.size,
                animate = false
            )
        }
        hasCompletedInitialSnap = true
    }

    // Smoothly glide subsequent active line changes only after initial snap & sheet expansion
    LaunchedEffect(
        lyrics,
        lyrics.trackId,
        activeIndex,
        autoScrollEnabled,
        isUserDragging,
        isSheetExpanded,
        hasCompletedInitialSnap
    ) {
        if (
            lyrics.isSynced &&
            hasCompletedInitialSnap &&
            isSheetExpanded &&
            autoScrollEnabled &&
            !isUserDragging &&
            activeIndex in lyrics.lines.indices
        ) {
            listState.scrollActiveLineToCenter(
                targetIndex = activeIndex,
                totalItems = lyrics.lines.size,
                animate = !performanceMode
            )
        }
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lyrics_lines_list"),
            contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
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
                    val nextTimestampMs = remember(lyrics.lines, idx) {
                        var found: Long? = null
                        for (j in (idx + 1) until lyrics.lines.size) {
                            val candidate = lyrics.lines[j].timestampMs
                            if (candidate != null && (line.timestampMs == null || candidate > line.timestampMs)) {
                                found = candidate
                                break
                            }
                        }
                        found
                    }
                    LyricLineRow(
                        line = line,
                        nextLineTimestampMs = nextTimestampMs,
                        staticText = staticLineTexts[idx],
                        isRtlLine = lineIsRtlFlags[idx],
                        index = idx,
                        isSyncedTrack = lyrics.isSynced,
                        isActive = isActive,
                        isPast = isPast,
                        performanceMode = performanceMode,
                        positionProvider = { livePositionState.longValue },
                        onTapSeek = { ts ->
                            autoScrollEnabled = true
                            livePositionState.longValue = ts
                            anchorPosMs = ts
                            anchorRealtimeMs = SystemClock.elapsedRealtime()
                            onSeekToMs(ts)
                        }
                    )
                }
            }
        }

        // Floating Material 3 Expressive "Sync" pill only after genuine user scrolling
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
                            listState.scrollActiveLineToCenter(
                                targetIndex = activeIndex,
                                totalItems = lyrics.lines.size,
                                animate = !performanceMode
                            )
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

/**
 * Centers [targetIndex] vertically in the viewport. When the target item is already visible
 * (standard line-by-line progression), glides smoothly via [LazyListState.animateScrollBy]
 * with a gentle ease-out curve instead of snapping abruptly. Falls back to centered
 * [LazyListState.animateScrollToItem] when jumping across off-screen lines.
 */
private suspend fun LazyListState.scrollActiveLineToCenter(
    targetIndex: Int,
    totalItems: Int,
    animate: Boolean
) {
    if (totalItems <= 0) return
    val clampedIndex = targetIndex.coerceIn(0, totalItems - 1)

    var info = layoutInfo
    if (info.viewportEndOffset - info.viewportStartOffset <= 0) {
        snapshotFlow { layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset }
            .first { it > 0 }
        info = layoutInfo
    }

    val activeItemInfo = info.visibleItemsInfo.firstOrNull { it.index == clampedIndex }
    if (activeItemInfo != null) {
        val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2f
        val itemCenter = activeItemInfo.offset + (activeItemInfo.size / 2f)
        val deltaPx = itemCenter - viewportCenter
        if (abs(deltaPx) > 1f) {
            if (animate) {
                animateScrollBy(
                    value = deltaPx,
                    animationSpec = tween(
                        durationMillis = 480,
                        easing = FastOutSlowInEasing
                    )
                )
            } else {
                scrollBy(deltaPx)
            }
        }
    } else {
        val estimatedItemHeight = info.visibleItemsInfo
            .takeIf { it.isNotEmpty() }
            ?.map { it.size }
            ?.average()
            ?.toInt()
            ?: 0
        val desiredItemOffset = (info.viewportStartOffset + info.viewportEndOffset - estimatedItemHeight) / 2
        val centerScrollOffset = -desiredItemOffset
        if (animate) {
            animateScrollToItem(index = clampedIndex, scrollOffset = centerScrollOffset)
        } else {
            scrollToItem(index = clampedIndex, scrollOffset = centerScrollOffset)
        }
    }
}

@Composable
private fun LyricLineRow(
    line: LyricLine,
    nextLineTimestampMs: Long?,
    staticText: AnnotatedString,
    isRtlLine: Boolean,
    index: Int,
    isSyncedTrack: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    performanceMode: Boolean,
    positionProvider: () -> Long,
    onTapSeek: (Long) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val scalePivot = remember(isRtlLine) {
        if (isRtlLine) TransformOrigin(1f, 0.5f) else TransformOrigin(0f, 0.5f)
    }

    val containerColor by animateColorAsState(
        targetValue = if (isActive) {
            colorScheme.primaryContainer.opaqueOver(colorScheme.surfaceContainerLow, 0.30f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 220),
        label = "lyric_line_container"
    )

    val textScale by animateFloatAsState(
        targetValue = if (isActive && !performanceMode) 1.03f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "lyric_line_scale"
    )

    val sungColor = if (line.isBackgroundVocal) colorScheme.secondary else colorScheme.primary
    val upcomingInActiveColor = colorScheme.onSurface.copy(
        alpha = if (line.isBackgroundVocal) 0.44f else 0.70f
    )
    val inactiveColor = when {
        !isSyncedTrack -> colorScheme.onSurface
        isPast -> colorScheme.onSurfaceVariant.copy(alpha = if (line.isBackgroundVocal) 0.70f else 0.80f)
        else -> colorScheme.onSurfaceVariant.copy(alpha = if (line.isBackgroundVocal) 0.70f else 0.86f)
    }

    // Keep consistent font size between active/inactive states so lines never reflow or jump
    // vertically mid-scroll; emphasize the active line via weight, brightness, pill container,
    // and a subtle reading-start-anchored scale (max 1.03f).
    val baseTextStyle = when {
        line.isBackgroundVocal && isActive -> CadenceTypeTokens.lyricLine.copy(
            fontWeight = FontWeight.SemiBold,
            textDirection = TextDirection.Content
        )

        line.isBackgroundVocal -> CadenceTypeTokens.lyricLine.copy(
            fontWeight = FontWeight.Normal,
            textDirection = TextDirection.Content
        )

        isActive -> CadenceTypeTokens.lyricLineActive.copy(
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            textDirection = TextDirection.Content
        )

        else -> CadenceTypeTokens.lyricLineActive.copy(
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
            textDirection = TextDirection.Content
        )
    }

    val timestamp = line.timestampMs
    val horizontalIndent = if (line.isBackgroundVocal) 16.dp else 0.dp
    val rowModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = horizontalIndent)
        .clip(CadenceShapes.row)
        .then(
            if (timestamp != null) {
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onTapSeek(timestamp) }
            } else {
                Modifier
            }
        )
        .semantics { selected = isActive }
        .testTag("lyric_line_$index")

    Surface(
        color = containerColor,
        shape = CadenceShapes.row,
        modifier = rowModifier
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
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

                val textScaleModifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
                    .graphicsLayer {
                        scaleX = textScale
                        scaleY = textScale
                        transformOrigin = scalePivot
                    }

                if (isActive && line.isWordSynced) {
                    WordSyncedActiveLineText(
                        line = line,
                        positionProvider = positionProvider,
                        sungColor = sungColor,
                        upcomingColor = upcomingInActiveColor,
                        textStyle = baseTextStyle,
                        modifier = textScaleModifier
                    )
                } else if (isActive && timestamp != null && !performanceMode) {
                    LineSyncedKaraokeText(
                        text = staticText,
                        line = line,
                        nextLineTimestampMs = nextLineTimestampMs,
                        isRtlLine = isRtlLine,
                        positionProvider = positionProvider,
                        sungColor = sungColor,
                        upcomingColor = upcomingInActiveColor,
                        textStyle = baseTextStyle,
                        modifier = textScaleModifier
                    )
                } else {
                    Text(
                        text = staticText,
                        style = baseTextStyle,
                        color = if (isActive) sungColor else inactiveColor,
                        modifier = textScaleModifier
                    )
                }
            }

            if (isActive && timestamp != null && !performanceMode) {
                KaraokeLineProgressBar(
                    line = line,
                    nextLineTimestampMs = nextLineTimestampMs,
                    isRtlLine = isRtlLine,
                    positionProvider = positionProvider,
                    color = sungColor.copy(alpha = 0.55f),
                    trackColor = colorScheme.onSurface.copy(alpha = 0.08f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(2.5.dp)
                )
            }
        }
    }
}

/**
 * Returns `true` when the first strong BiDi character in [text] is right-to-left
 * (Arabic, Persian, Urdu, Hebrew, etc.), matching [TextDirection.Content] layout direction.
 */
internal fun isRtlText(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        when (Character.getDirectionality(cp)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE -> return true

            Character.DIRECTIONALITY_LEFT_TO_RIGHT,
            Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING,
            Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE -> return false
        }
        i += Character.charCount(cp)
    }
    return false
}

/**
 * Isolated recomposition scope for the single active word-synced lyric line so 48ms
 * position ticks update only this [Text]'s [AnnotatedString] spans without recomposing
 * inactive rows or surrounding layout containers.
 */
@Composable
private fun WordSyncedActiveLineText(
    line: LyricLine,
    positionProvider: () -> Long,
    sungColor: Color,
    upcomingColor: Color,
    textStyle: TextStyle,
    modifier: Modifier = Modifier
) {
    val currentPositionMs = positionProvider()
    val annotated = remember(line, currentPositionMs, sungColor, upcomingColor) {
        buildWordSyncedAnnotatedString(
            line = line,
            positionMs = currentPositionMs,
            sungColor = sungColor,
            upcomingColor = upcomingColor
        )
    }
    Text(
        text = annotated,
        style = textStyle,
        modifier = modifier.testTag("lyric_word_synced_active")
    )
}

/**
 * Computes normalized karaoke fill progress (`0f..1f`) across a lyric line,
 * preferring explicit word timestamps when available and falling back to
 * the span between [line.timestampMs] and [nextLineTimestampMs].
 */
internal fun computeLyricLineProgress(
    line: LyricLine,
    nextLineTimestampMs: Long?,
    positionMs: Long
): Float {
    val startMs = line.timestampMs ?: return 0f
    val wordEndMs = line.words.lastOrNull()?.let { lastWord ->
        lastWord.endTimeMs?.takeIf { it > startMs } ?: (lastWord.startTimeMs + 850L)
    }
    val explicitEndMs = line.endTimestampMs?.takeIf { it > startMs && it != Long.MAX_VALUE }
    val endMs = explicitEndMs
        ?: wordEndMs?.takeIf { it > startMs }
        ?: nextLineTimestampMs?.takeIf { it > startMs }
        ?: (startMs + 4000L)
    val duration = (endMs - startMs).coerceAtLeast(1L)
    return ((positionMs - startMs).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
}

/**
 * Isolated draw-phase hairline progress bar sweeping along the bottom edge of the active lyric pill.
 */
@Composable
private fun KaraokeLineProgressBar(
    line: LyricLine,
    nextLineTimestampMs: Long?,
    isRtlLine: Boolean,
    positionProvider: () -> Long,
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.testTag("lyric_karaoke_progress_bar")) {
        val progress = computeLyricLineProgress(line, nextLineTimestampMs, positionProvider())
        val y = size.height / 2f
        drawLine(
            color = trackColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = size.height,
            cap = StrokeCap.Round
        )
        if (progress > 0f) {
            val fillWidth = size.width * progress
            val startX = if (isRtlLine) size.width else 0f
            val endX = if (isRtlLine) size.width - fillWidth else fillWidth
            drawLine(
                color = color,
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = size.height,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Smooth progressive karaoke fill for standard line-synced `.lrc` lines using a single
 * [Text] with horizontal gradient brush so RTL/BiDi cursive shaping remains unbroken.
 */
@Composable
private fun LineSyncedKaraokeText(
    text: AnnotatedString,
    line: LyricLine,
    nextLineTimestampMs: Long?,
    isRtlLine: Boolean,
    positionProvider: () -> Long,
    sungColor: Color,
    upcomingColor: Color,
    textStyle: TextStyle,
    modifier: Modifier = Modifier
) {
    val progress = computeLyricLineProgress(line, nextLineTimestampMs, positionProvider())
    val highlightColor = remember(sungColor, upcomingColor, progress) {
        lerp(upcomingColor, sungColor, (0.35f + progress * 0.65f).coerceIn(0f, 1f))
    }
    val gradientColors = remember(sungColor, upcomingColor, highlightColor, isRtlLine) {
        if (isRtlLine) {
            listOf(upcomingColor, highlightColor, sungColor)
        } else {
            listOf(sungColor, highlightColor, upcomingColor)
        }
    }
    val styledBrush = remember(gradientColors, progress, isRtlLine) {
        val lead = (progress - 0.14f).coerceIn(0f, 1f)
        val trail = (progress + 0.14f).coerceIn(0f, 1f)
        if (isRtlLine) {
            Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to upcomingColor,
                    (1f - trail).coerceIn(0f, 1f) to upcomingColor,
                    (1f - progress).coerceIn(0f, 1f) to highlightColor,
                    (1f - lead).coerceIn(0f, 1f) to sungColor,
                    1f to sungColor
                )
            )
        } else {
            Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to sungColor,
                    lead to sungColor,
                    progress to highlightColor,
                    trail to upcomingColor,
                    1f to upcomingColor
                )
            )
        }
    }
    Text(
        text = text,
        style = textStyle.copy(brush = styledBrush),
        modifier = modifier.testTag("lyric_line_karaoke_active")
    )
}

/**
 * Builds a single [AnnotatedString] with per-word [SpanStyle] karaoke fill interpolation.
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
        val fallbackEndMs = words.getOrNull(i + 1)?.startTimeMs
            ?.takeIf { it > startMs }
            ?: line.endTimestampMs?.takeIf { it > startMs && it != Long.MAX_VALUE }
            ?: (startMs + 850L)
        val endMs = word.endTimeMs?.takeIf { it > startMs } ?: fallbackEndMs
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
        val activeWordHighlight = if (progress > 0f && progress < 1f) {
            sungColor.copy(alpha = 0.14f)
        } else {
            Color.Transparent
        }
        val weight = when {
            progress >= 1f -> FontWeight.Bold
            progress > 0f -> FontWeight.ExtraBold
            else -> FontWeight.Medium
        }

        withStyle(
            SpanStyle(
                color = wordColor,
                fontWeight = weight,
                background = activeWordHighlight
            )
        ) {
            append(word.text)
        }
    }
}

internal fun findActiveLyricLineIndex(
    lines: List<LyricLine>,
    positionMs: Long
): Int {
    if (positionMs < 0L || lines.isEmpty()) return -1
    for (i in lines.lastIndex downTo 0) {
        val ts = lines[i].timestampMs ?: continue
        if (ts <= positionMs) {
            return i
        }
    }
    return -1
}
