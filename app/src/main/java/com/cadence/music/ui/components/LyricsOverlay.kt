package com.cadence.music.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.music.data.model.LyricsResult
import com.cadence.music.player.PlaybackProgress
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.rememberIsReducedMotion
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LyricsOverlay(
    lyrics: LyricsResult,
    isLoading: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    trackId: String? = null,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    positionMsProvider: (() -> Long)? = null
) {
    val isReducedMotion = rememberIsReducedMotion()
    // Key Crossfade strictly by display mode so progress ticks never cross-fade lyrics.
    val displayState = if (isLoading) null else lyrics

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = displayState,
            animationSpec = MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs),
            label = "lyrics_state_crossfade"
        ) { target ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    target == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "Searching synced lyrics…",
                                color = Color.White.copy(alpha = 0.72f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    target is LyricsResult.Synced -> {
                        val snapState = progressFlow?.collectAsStateWithLifecycle()
                        val latestFallbackPosMs by rememberUpdatedState(positionMs)
                        val latestExternalProvider by rememberUpdatedState(positionMsProvider)
                        val effectiveProvider: () -> Long = remember(trackId, snapState) {
                            {
                                val ext = latestExternalProvider
                                when {
                                    ext != null -> ext()
                                    snapState != null -> {
                                        val snap = snapState.value
                                        if (trackId == null || snap.trackId == trackId) snap.positionMs else 0L
                                    }
                                    else -> latestFallbackPosMs
                                }
                            }
                        }
                        SyncedLyricsList(
                            lyrics = target,
                            positionMsProvider = effectiveProvider,
                            isReducedMotion = isReducedMotion,
                            onSeek = onSeek
                        )
                    }

                    target is LyricsResult.Plain -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = target.text,
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 20.sp,
                                lineHeight = 30.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Plain lyrics via ${target.source}",
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    target is LyricsResult.Instrumental -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "Instrumental",
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Text(
                                text = "Enjoy the sound.",
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    target is LyricsResult.Unavailable -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lyrics,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.55f),
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "No Lyrics Available",
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = target.reason,
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncedLyricsList(
    lyrics: LyricsResult.Synced,
    positionMsProvider: () -> Long,
    isReducedMotion: Boolean,
    onSeek: (Long) -> Unit
) {
    val listState = rememberLazyListState()
    val layoutDirection = LocalLayoutDirection.current
    val lineTransformOrigin = remember(layoutDirection) {
        TransformOrigin(if (layoutDirection == LayoutDirection.Rtl) 1f else 0f, 0.5f)
    }
    val activeShadow = remember {
        Shadow(
            color = Color.White.copy(alpha = 0.38f),
            offset = Offset.Zero,
            blurRadius = 18f
        )
    }
    val latestPositionProvider by rememberUpdatedState(positionMsProvider)
    // Binary search for active index strictly inside derivedStateOf — zero O(n) scans per tick.
    val activeIndex by remember(lyrics) {
        derivedStateOf {
            val targetMs = latestPositionProvider() + 150L
            val lines = lyrics.lines
            if (lines.isEmpty()) return@derivedStateOf 0
            var low = 0
            var high = lines.lastIndex
            var best = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (lines[mid].timeMs <= targetMs) {
                    best = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            best
        }
    }

    // Pause auto-scroll only during real user drags and for 4s after releasing; tap on a line resumes immediately.
    val isUserDragged by listState.interactionSource.collectIsDraggedAsState()
    var userScrolledRecently by remember(lyrics) { androidx.compose.runtime.mutableStateOf(false) }
    var lastManualScrollReleaseMs by remember(lyrics) { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(isUserDragged) {
        if (isUserDragged) {
            userScrolledRecently = true
        } else if (userScrolledRecently) {
            val releaseStamp = android.os.SystemClock.elapsedRealtime()
            lastManualScrollReleaseMs = releaseStamp
            kotlinx.coroutines.delay(4_000L)
            if (!isUserDragged && lastManualScrollReleaseMs == releaseStamp) {
                userScrolledRecently = false
            }
        }
    }

    // Smoothly center active lyric line inside the viewport
    LaunchedEffect(activeIndex, isReducedMotion, userScrolledRecently) {
        if (userScrolledRecently || isUserDragged) return@LaunchedEffect
        if (activeIndex in lyrics.lines.indices) {
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val offset = if (viewportHeight > 0) -(viewportHeight / 3) else 0
            if (isReducedMotion) {
                listState.scrollToItem(index = activeIndex, scrollOffset = offset)
            } else {
                listState.animateScrollToItem(index = activeIndex, scrollOffset = offset)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 96.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        itemsIndexed(
            items = lyrics.lines,
            key = { idx, line -> "${idx}_${line.timeMs}" },
            contentType = { _, _ -> "lyric_line" }
        ) { idx, line ->
            val isActive = idx == activeIndex
            val distance = kotlin.math.abs(idx - activeIndex)
            val targetAlpha = when {
                isActive -> 1f
                distance == 1 -> 0.56f
                distance == 2 -> 0.34f
                else -> 0.19f
            }
            val alphaState = animateFloatAsState(
                targetValue = targetAlpha,
                animationSpec = MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs),
                label = "lyric_alpha"
            )
            val scaleState = animateFloatAsState(
                targetValue = if (isActive) 1.05f else 0.96f,
                animationSpec = if (isReducedMotion) snap() else MotionTokens.SmoothLayoutSpring,
                label = "lyric_scale"
            )

            Text(
                text = line.text,
                style = TextStyle(
                    color = Color.White,
                    fontSize = 25.sp,
                    lineHeight = 33.sp,
                    fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                    shadow = if (isActive) activeShadow else null
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .graphicsLayer {
                        this.alpha = alphaState.value
                        val s = scaleState.value
                        scaleX = s
                        scaleY = s
                        transformOrigin = lineTransformOrigin
                    }
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClickLabel = "Seek to lyric line") {
                        userScrolledRecently = false
                        lastManualScrollReleaseMs = 0L
                        onSeek(line.timeMs)
                    }
                    .padding(vertical = 8.dp, horizontal = 4.dp)
            )
        }
        item {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "Synced lyrics via ${lyrics.source}",
                color = Color.White.copy(alpha = 0.65f),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
