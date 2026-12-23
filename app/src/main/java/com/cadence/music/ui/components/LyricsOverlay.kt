package com.cadence.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cadence.music.data.model.LyricsResult

@Composable
fun LyricsOverlay(
    lyrics: LyricsResult,
    isLoading: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> {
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

            lyrics is LyricsResult.Synced -> {
                val listState = rememberLazyListState()
                val activeIndex by remember(lyrics.lines, positionMs) {
                    derivedStateOf {
                        val idx = lyrics.lines.indexOfLast { it.timeMs <= positionMs + 150L }
                        idx.coerceAtLeast(0)
                    }
                }

                LaunchedEffect(activeIndex) {
                    if (activeIndex in lyrics.lines.indices) {
                        val target = (activeIndex - 2).coerceAtLeast(0)
                        listState.animateScrollToItem(target)
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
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
                            distance == 2 -> 0.36f
                            else -> 0.22f
                        }
                        val alpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(260),
                            label = "lyric_alpha"
                        )
                        val scale by animateFloatAsState(
                            targetValue = if (isActive) 1.03f else 0.98f,
                            animationSpec = spring(dampingRatio = 0.8f, stiffness = 300f),
                            label = "lyric_scale"
                        )
                        val color by animateColorAsState(
                            targetValue = if (isActive) Color.White else Color.White.copy(alpha = 0.85f),
                            animationSpec = tween(260),
                            label = "lyric_color"
                        )

                        Text(
                            text = line.text,
                            color = color,
                            fontSize = 24.sp,
                            lineHeight = 32.sp,
                            fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSeek(line.timeMs) }
                                .padding(vertical = 4.dp, horizontal = 4.dp)
                                .scale(scale)
                                .alpha(alpha)
                        )
                    }
                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Synced lyrics via ${lyrics.source}",
                            color = Color.White.copy(alpha = 0.45f),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            lyrics is LyricsResult.Plain -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = lyrics.text,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 20.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Plain lyrics via ${lyrics.source}",
                        color = Color.White.copy(alpha = 0.48f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            lyrics is LyricsResult.Instrumental -> {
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

            lyrics is LyricsResult.Unavailable -> {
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
                        text = lyrics.reason,
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
