package dev.mish.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.player.PlayerViewModel

@Composable
fun LyricsScreen(vm: PlayerViewModel) {
    val lyrics = vm.lyrics
    val track = vm.currentTrack
    val special = vm.isSpecialUnderscores
    val dim = if (special) Color.Black.copy(alpha = 0.6f) else MishDim
    val listState = rememberLazyListState()
    var activeIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(lyrics.syncedLines, vm.currentTimeMs) {
        val idx = lyrics.syncedLines.indexOfLast { it.time <= vm.currentTimeMs / 1000.0 }
        if (idx != activeIndex) activeIndex = idx
    }
    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0) {
            runCatching { listState.animateScrollToItem((activeIndex + 1).coerceAtLeast(0), -300) }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
            Text(track?.title ?: "Nothing playing", color = LocalMishMain.current, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(track?.artist ?: "Choose a song", color = dim, fontSize = 13.sp)
        }

        when {
            lyrics.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(color = LocalMishAccent.current)
            }

            lyrics.syncedLines.isNotEmpty() -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(lyrics.syncedLines, key = { _, line -> line.id }) { index, line ->
                    val isActive = index == activeIndex
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isActive) {
                                    if (special) Color.Black.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.15f)
                                } else Color.Transparent
                            )
                            .padding(vertical = 5.dp, horizontal = 10.dp)
                    ) {
                        Text(
                            line.text.ifEmpty { "♪" },
                            color = if (isActive) Color.White else Color.White.copy(alpha = 0.55f),
                            fontSize = if (isActive) 21.sp else 18.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                            lineHeight = 27.sp,
                        )
                    }
                }
            }

            lyrics.lyrics != null -> {
                val plain = lyrics.lyrics ?: ""
                LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp),
            ) {
                item {
                    Text(
                        plain,
                        color = LocalMishMain.current,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 30.sp,
                    )
                }
            }
            }

            else -> Column(
                Modifier.fillMaxSize().padding(vertical = 45.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(20.dp))
                Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = if (special) Color.Black.copy(alpha = 0.65f) else MishDim, modifier = Modifier.padding(bottom = 12.dp))
                Text(
                    lyrics.errorMessage ?: "Lyrics will appear here.",
                    color = if (special) Color.Black.copy(alpha = 0.65f) else MishDim,
                    fontSize = 14.sp,
                )
            }
        }
    }
}
