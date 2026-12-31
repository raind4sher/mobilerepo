package dev.mish.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.R
import dev.mish.player.RepeatMode
import dev.mish.player.Track
import dev.mish.player.player.PlayerViewModel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@Composable
fun NowPlayingScreen(
    vm: PlayerViewModel,
    onShowLyrics: () -> Unit,
    onShowAudioFX: () -> Unit = {},
    onShowQueue: () -> Unit = {},
) {
    val track = vm.currentTrack
    if (track == null) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Nothing playing", color = LocalMishMain.current, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Pick a song from Library", color = MishDim, fontSize = 12.sp)
        }
        return
    }
    if (vm.isFullBleedPlayer) {
        FullBleedPlayer(vm, track, onShowLyrics, onShowQueue, onShowAudioFX)
        return
    }
    val special = vm.isSpecialUnderscores
    val secondary = if (special) Color.Black.copy(alpha = 0.62f) else Color(0xFFA7A8B3)
    val scroll = rememberScrollState()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (vm.settings.layout == dev.mish.player.MishLayoutStyle.MINIMAL) 12.dp else 16.dp),
    ) {
        when (vm.settings.layout) {
            dev.mish.player.MishLayoutStyle.CLASSIC -> {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ArtworkView(vm, track)
                }
                TrackInfoRow(vm, track, secondary)
            }

            dev.mish.player.MishLayoutStyle.VINYL -> {
                VinylTurntable(vm)
                TrackInfoRow(vm, track, secondary)
            }

            dev.mish.player.MishLayoutStyle.MINIMAL -> MinimalHeader(vm, track, secondary)
        }
        SeekBar(vm, secondary)
        Controls(vm)
        AudioFXPill(vm, onShowAudioFX)
        LyricsPreviewCard(vm, onShowLyrics)
        UpNextSection(vm)
    }
}

// MARK: - Full-bleed player (same as the iOS Apple Music style layout)

@Composable
private fun FullBleedPlayer(
    vm: PlayerViewModel,
    track: Track,
    onShowLyrics: () -> Unit,
    onShowQueue: () -> Unit,
    onShowAudioFX: () -> Unit,
) {
    val art = track.artwork ?: return
    val secondary = Color(0xFFA7A8B3)
    val subtitle = if (track.album == "Unknown Album" || track.album.isBlank()) track.artist else "${track.artist} · ${track.album}"
    val scroll = rememberScrollState()
    val topInset = with(LocalDensity.current) {
        WindowInsets.statusBars.getTop(this).toDp()
    }
    val lyricText = remember(vm.lyrics.syncedLines, vm.currentTimeMs, vm.lyrics.lyrics, vm.lyrics.isLoading) {
        fullBleedLyricText(vm)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val artHeight = maxOf(maxHeight * 0.54f - 34.dp, 240.dp)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll),
        ) {
            Spacer(Modifier.height(topInset))
            Box(Modifier.fillMaxWidth().height(artHeight)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0f to Color.White,
                                        0.6f to Color.White,
                                        0.82f to Color.White.copy(alpha = 0.55f),
                                        1f to Color.Transparent,
                                    )
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                ) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(artHeight * 0.45f)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0f), Color.Black.copy(alpha = 0.55f))
                                )
                            )
                    )
                }
                Text(
                    lyricText,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, bottom = 30.dp)
                        .clickable { onShowLyrics() },
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                FullBleedTitleRow(vm, track, onShowLyrics, onShowQueue)
                Spacer(Modifier.height(4.dp))
                Text(
                    subtitle,
                    color = secondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(18.dp))
                SeekBar(vm, secondary)
                Spacer(Modifier.height(22.dp))
                Controls(vm)
                Spacer(Modifier.height(12.dp))
                AudioFXPill(vm, onShowAudioFX)
                Spacer(Modifier.height(14.dp))
                FullBleedUpNext(vm, onShowQueue)
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

private fun fullBleedLyricText(vm: PlayerViewModel): String {
    val lyrics = vm.lyrics
    val index = lyrics.syncedLines.indexOfLast { it.time <= vm.currentTimeMs / 1000.0 }
    if (index >= 0) return lyrics.syncedLines[index].text.trim().ifEmpty { "♪" }
    val first = lyrics.lyrics
        ?.lineSequence()
        ?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() }
    if (first != null) return first
    return if (lyrics.isLoading) "Finding lyrics…" else ""
}

@Composable
private fun FullBleedTitleRow(
    vm: PlayerViewModel,
    track: Track,
    onShowLyrics: () -> Unit,
    onShowQueue: () -> Unit,
) {
    val accent = LocalMishAccent.current
    var liked by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            track.title,
            color = Color.White,
            fontSize = 25.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable { liked = !liked },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (liked) "Unlike" else "Like",
                tint = if (liked) accent else Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.16f))
                .clickable { menuOpen = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = "More",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Open lyrics") },
                    onClick = {
                        menuOpen = false
                        onShowLyrics()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Open queue") },
                    onClick = {
                        menuOpen = false
                        onShowQueue()
                    },
                )
            }
        }
    }
}

@Composable
private fun FullBleedUpNext(vm: PlayerViewModel, onShowQueue: () -> Unit) {
    val next = vm.upNext.firstOrNull() ?: return
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "UP NEXT:",
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(10.dp))
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .clickable { vm.playTrack(next) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtTile(next.artwork, Modifier.size(34.dp), corner = 6.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) {
                        append(next.title)
                    }
                    withStyle(SpanStyle(color = Color.White.copy(alpha = 0.6f))) {
                        append(" · " + next.artist)
                    }
                },
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            if (next.durationMs > 0) {
                Text(
                    formatTime(next.durationMs),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .size(width = 28.dp, height = 34.dp)
                .clip(CircleShape)
                .clickable { menuOpen = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = "Up next options",
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(16.dp),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                vm.upNext.take(6).forEach { t ->
                    DropdownMenuItem(
                        text = { Text("${t.title} — ${t.artist}") },
                        onClick = {
                            menuOpen = false
                            vm.playTrack(t)
                        },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Open queue") },
                    onClick = {
                        menuOpen = false
                        onShowQueue()
                    },
                )
            }
        }
    }
}

@Composable
private fun ArtworkView(vm: PlayerViewModel, track: Track) {
    val isDoIt = vm.settings.specialArtistModes &&
        track.title.trim().equals("Do It", ignoreCase = true) &&
        track.artist.trim().equals("underscores", ignoreCase = true)
    val shape = RoundedCornerShape(19.dp)
    val art = track.artwork
    Box(
        Modifier
            .fillMaxWidth(0.86f)
            .aspectRatio(1f)
            .clip(shape)
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.22f))
                ),
                shape,
            )
    ) {
        when {
            isDoIt -> VideoSurface(
                rawRes = R.raw.do_it_video,
                modifier = Modifier.fillMaxSize(),
                looping = true,
                songTimeMs = vm.currentTimeMs,
                isPlaying = vm.isPlaying,
            )

            art != null -> Image(
                bitmap = art.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            else -> Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(Color(0xFF38393D), Color(0xFF242528), Color(0xFF303135)))),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.07f),
                        radius = size.minDimension * 0.36f,
                        style = Stroke(width = 2f),
                    )
                }
                Text("mish", fontFamily = MishFont, color = Color(0xFFD4D4D8), fontSize = 42.sp)
            }
        }
    }
}

@Composable
private fun TrackInfoRow(vm: PlayerViewModel, track: Track, secondary: Color) {
    val main = LocalMishMain.current
    val accent = LocalMishAccent.current
    var liked by remember { mutableStateOf(false) }
    val subtitle = if (track.album == "Unknown Album" || track.album.isBlank()) track.artist else "${track.artist} · ${track.album}"

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, color = main, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable { liked = !liked },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (liked) "Liked" else "Like",
                tint = if (liked) accent else main.copy(alpha = 0.85f),
            )
        }
    }
}

@Composable
private fun MinimalHeader(vm: PlayerViewModel, track: Track, secondary: Color) {
    val main = LocalMishMain.current
    val accent = LocalMishAccent.current
    var liked by remember { mutableStateOf(false) }
    val subtitle = if (track.album == "Unknown Album" || track.album.isBlank()) track.artist else "${track.artist} · ${track.album}"

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        ArtTile(track.artwork, Modifier.size(68.dp), corner = 10.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, color = main, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = secondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (vm.isPlaying) accent else secondary))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (vm.isPlaying) "PLAYING" else "PAUSED",
                    color = secondary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                )
            }
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable { liked = !liked },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (liked) "Liked" else "Like",
                tint = if (liked) accent else main.copy(alpha = 0.85f),
            )
        }
    }
}

@Composable
private fun SeekBar(vm: PlayerViewModel, secondary: Color) {
    val accent = LocalMishAccent.current
    val special = vm.isSpecialUnderscores
    val progressColor = if (special) Color.Black else Color(0xFFF5F5F7)
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableStateOf(0L) }

    val duration = max(vm.durationMs, 1L)
    val displayMs = if (scrubbing) scrubMs else vm.currentTimeMs
    val progress = (displayMs.toFloat() / duration).coerceIn(0f, 1f)
    val bars = 72

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .pointerInput(duration) {
                    awaitEachGesture {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        fun toMs(x: Float) = ((x / width).coerceIn(0f, 1f) * duration).toLong()
                        val down = awaitFirstDown()
                        scrubbing = true
                        scrubMs = toMs(down.position.x)
                        down.consume()
                        drag(down.id) { change ->
                            scrubMs = toMs(change.position.x)
                            change.consume()
                        }
                        scrubbing = false
                        vm.seekTo(scrubMs)
                        scrubMs = 0L
                    }
                }
        ) {
            val spectrum = vm.spectrum
            Canvas(Modifier.fillMaxSize()) {
                val gap = 2.dp.toPx()
                val barWidth = (size.width - gap * (bars - 1)) / bars
                for (index in 0 until bars) {
                    val sourceIndex = ((index.toLong() * spectrum.size) / bars).toInt().coerceIn(0, spectrum.size - 1)
                    val magnitude = spectrum.getOrElse(sourceIndex) { 0f }.coerceIn(0f, 1f)
                    val barHeight = 3.dp.toPx() + magnitude * (size.height - 3.dp.toPx())
                    val x = index * (barWidth + gap)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.72f),
                        topLeft = Offset(x, (size.height - barHeight) / 2f),
                        size = Size(barWidth, barHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
                    )
                }
                val playheadX = (size.width * progress).coerceIn(0f, size.width - 2f)
                drawLine(
                    color = progressColor,
                    start = Offset(playheadX, 0f),
                    end = Offset(playheadX, size.height),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime(displayMs), color = secondary, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            Text(formatTime(vm.durationMs), color = secondary, fontSize = 10.sp)
        }
    }
    // accent intentionally kept for parity with future waveform tinting
    if (accent == accent) Unit
}

@Composable
private fun Controls(vm: PlayerViewModel) {
    val main = LocalMishMain.current
    val accent = LocalMishAccent.current

    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        ControlIcon(
            icon = Icons.Rounded.Shuffle,
            contentDescription = "Shuffle",
            tint = if (vm.shuffleOn) accent else main,
            onClick = { vm.toggleShuffle() },
        )
        Spacer(Modifier.weight(1f))
        ControlIcon(Icons.Rounded.SkipPrevious, "Previous", main) { vm.previous() }
        Spacer(Modifier.weight(1f))
        GlossyRoundButton(size = 58.dp, onClick = { vm.togglePlay() }) {
            Icon(
                if (vm.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (vm.isPlaying) "Pause" else "Play",
                tint = Color(0xFF242831),
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        ControlIcon(Icons.Rounded.SkipNext, "Next", main) { vm.next() }
        Spacer(Modifier.weight(1f))
        ControlIcon(
            icon = if (vm.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            contentDescription = "Repeat",
            tint = if (vm.repeatMode == RepeatMode.OFF) main else accent,
            onClick = { vm.cycleRepeat() },
        )
    }
}

@Composable
private fun ControlIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, contentDescription: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun LyricsPreviewCard(vm: PlayerViewModel, onShowLyrics: () -> Unit) {
    val lyrics = vm.lyrics
    val activeLine = remember(lyrics.syncedLines, vm.currentTimeMs) {
        lyrics.syncedLines.lastOrNull { it.time <= vm.currentTimeMs / 1000.0 }?.text
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.68f))
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.20f))
                ),
                RoundedCornerShape(20.dp),
            )
            .padding(15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("LYRICS", color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(CircleShape).clickable { onShowLyrics() }.padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("View all", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        val plainLyrics = lyrics.lyrics
        when {
            plainLyrics != null && activeLine != null -> Text(
                activeLine.ifBlank { "♪" },
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            plainLyrics != null -> Text(
                plainLyrics.take(260),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )

            lyrics.isLoading -> Text("Finding lyrics…", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)

            else -> Text(
                lyrics.errorMessage ?: "Lyrics will appear here.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun UpNextSection(vm: PlayerViewModel) {
    val main = LocalMishMain.current
    val next = vm.upNext
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text("UP NEXT", color = main, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Text("•••", color = main, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(10.dp))
        if (next.isEmpty()) {
            Text("Nothing up next", color = MishDim, fontSize = 12.sp)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                next.forEachIndexed { index, track ->
                    TrackRow(
                        track = track,
                        onClick = { vm.playTrack(track) },
                    )
                }
            }
        }
    }
}

// MARK: - Vinyl turntable

private val VinylCanvasW = 360.dp
private val VinylCanvasH = 310.dp
private val VinylDiscSize = 290.dp
private const val VinylDegreesPerSecond = 90f
private const val VinylScrubMultiplier = 1.5f
private val VinylPivot = Offset(320f, 35f)
private const val VinylArmLength = 185f
private const val VinylRestAngle = -8f
private const val VinylOuterAngle = 7f
private const val VinylInnerAngle = 22f

@Composable
fun VinylTurntable(vm: PlayerViewModel) {
    val accent = LocalMishAccent.current
    var discAngle by remember { mutableStateOf(0f) }
    var spinOffset by remember { mutableStateOf(0f) }
    var scratchAngle by remember { mutableStateOf(0f) }
    var scratchEnabled by remember { mutableStateOf(false) }

    val needleDown = vm.isPlaying || vm.isScratching
    val progress = if (vm.durationMs > 0) (vm.currentTimeMs.toFloat() / vm.durationMs).coerceIn(0f, 1f) else 0f
    val armTarget = if (!needleDown) VinylRestAngle
    else VinylOuterAngle + (VinylInnerAngle - VinylOuterAngle) * progress
    val armAngle by animateFloatAsState(
        targetValue = armTarget,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 70f),
        label = "tonearm",
    )

    // Turn the record with the song time. The angle is smoothed so it never stutters.
    LaunchedEffect(Unit) {
        var last = withFrameNanosCompat2()
        while (true) {
            val now = withFrameNanosCompat2()
            val dt = (now - last) / 1_000_000_000.0
            last = now
            if (vm.isScratching) {
                discAngle = scratchAngle
            } else {
                val target = vm.currentTimeMs * (VinylDegreesPerSecond / 1000f) + spinOffset
                if (vm.isPlaying && dt > 0.0 && dt < 0.25) {
                    discAngle += (dt * VinylDegreesPerSecond).toFloat()
                    val error = target - discAngle
                    if (abs(error) > 45f) discAngle = target
                    else discAngle += error * min(1.0, dt * 4.0).toFloat()
                } else {
                    discAngle = target
                }
            }
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxWidth().height(VinylCanvasH).padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        val scale = min(1f, maxWidth / VinylCanvasW)
        Box(Modifier.size(VinylCanvasW, VinylCanvasH).graphicsLayer { scaleX = scale; scaleY = scale }) {
            // Soft shadow under the record.
            Box(
                Modifier
                    .size(VinylDiscSize)
                    .align(Alignment.Center)
                    .offset(y = 6.dp)
                    .shadow(10.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
                    .background(Color.Black)
            )

            // Record
            Box(
                Modifier
                    .size(VinylDiscSize)
                    .align(Alignment.Center)
                    .graphicsLayer { rotationZ = discAngle },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF404040), Color.Black, Color(0xFF1F1F1F), Color.Black),
                            center = center,
                            radius = 170.dp.toPx(),
                        ),
                        radius = r,
                    )
                    for (i in 1..7) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.06f),
                            radius = r - (i * 9).dp.toPx(),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }
                val art = vm.currentTrack?.artwork
                if (art != null) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(155.dp)
                            .clip(CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape),
                    )
                } else {
                    Box(
                        Modifier
                            .size(155.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.75f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("mish", fontFamily = MishFont, color = Color.Black, fontSize = 30.sp)
                    }
                }
                // Spindle hole
                Box(
                    Modifier.size(12.dp).clip(CircleShape).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.4f)))
                }
            }

            // Fixed light reflection. It stays still while the record turns.
            Canvas(Modifier.size(VinylDiscSize).align(Alignment.Center)) {
                val clear = Color.White.copy(alpha = 0f)
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            clear,
                            Color.White.copy(alpha = 0.08f),
                            clear,
                            clear,
                            Color.White.copy(alpha = 0.06f),
                            clear,
                            clear,
                        ),
                        center = center,
                    ),
                    radius = size.minDimension / 2f,
                )
            }

            // Tonearm. All sizes are in dp so it lands in the same spot on every screen.
            Canvas(Modifier.fillMaxSize()) {
                val pivot = Offset(VinylPivot.x.dp.toPx(), VinylPivot.y.dp.toPx())
                val len = VinylArmLength.dp.toPx()
                val metal = Brush.horizontalGradient(
                    colors = listOf(Color(0xFFEBEBEB), Color(0xFF9E9E9E)),
                    startX = pivot.x - 20.dp.toPx(),
                    endX = pivot.x + 20.dp.toPx(),
                )
                val dark = Brush.horizontalGradient(
                    colors = listOf(Color(0xFF474747), Color(0xFF1F1F1F)),
                    startX = pivot.x - 20.dp.toPx(),
                    endX = pivot.x + 20.dp.toPx(),
                )
                rotate(degrees = armAngle, pivot = pivot) {
                    // Counterweight behind the pivot
                    drawRoundRect(
                        brush = dark,
                        topLeft = Offset(pivot.x - 9.dp.toPx(), pivot.y - 46.dp.toPx()),
                        size = Size(18.dp.toPx(), 30.dp.toPx()),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                    // Arm tube
                    drawLine(
                        brush = metal,
                        start = pivot,
                        end = Offset(pivot.x, pivot.y + len),
                        strokeWidth = 5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    // Headshell
                    drawRoundRect(
                        brush = dark,
                        topLeft = Offset(pivot.x - 7.dp.toPx(), pivot.y + len - 12.dp.toPx()),
                        size = Size(14.dp.toPx(), 24.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                    // Needle
                    drawCircle(
                        color = Color.White,
                        radius = 1.5.dp.toPx(),
                        center = Offset(pivot.x, pivot.y + len + 9.dp.toPx()),
                    )
                    // Pivot base
                    drawCircle(brush = dark, radius = 15.dp.toPx(), center = pivot)
                    drawCircle(brush = metal, radius = 6.dp.toPx(), center = pivot)
                }
            }

            // Scratch touch layer (the record only).
            Box(
                Modifier
                    .size(VinylDiscSize)
                    .align(Alignment.Center)
                    .pointerInput(Unit) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val discRadius = min(size.width, size.height) / 2f
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if ((down.position - center).getDistance() > discRadius) return@awaitEachGesture
                            var active = false
                            var prevAngle = 0.0
                            var pendingDegrees = 0.0
                            var smoothedSpeed = 0.0
                            var lastSpeedNanos = 0L
                            drag(down.id) { change ->
                                val pos = change.position
                                val r = pos - center
                                val finger = Math.toDegrees(atan2(r.y.toDouble(), r.x.toDouble()))
                                if (!active) {
                                    // Wait for a real drag so a simple tap doesn't pause the music.
                                    if ((pos - down.position).getDistance() < 6.dp.toPx()) return@drag
                                    if (r.getDistance() <= 20.dp.toPx()) return@drag
                                    prevAngle = finger
                                    scratchAngle = discAngle
                                    pendingDegrees = 0.0
                                    smoothedSpeed = 0.0
                                    lastSpeedNanos = System.nanoTime()
                                    scratchEnabled = vm.beginScratch()
                                    active = true
                                    change.consume()
                                    return@drag
                                }
                                var delta = finger - prevAngle
                                if (delta > 180.0) delta -= 360.0
                                else if (delta < -180.0) delta += 360.0
                                prevAngle = finger
                                if (!scratchEnabled) return@drag
                                scratchAngle += delta.toFloat()
                                pendingDegrees += delta

                                // Turn hand movement into playback speed, a little smoothed.
                                val nowNanos = System.nanoTime()
                                val elapsed = (nowNanos - lastSpeedNanos) / 1_000_000_000.0
                                if (elapsed >= 0.008) {
                                    val angularSpeed = pendingDegrees / elapsed
                                    val rawSpeed = angularSpeed / VinylDegreesPerSecond * VinylScrubMultiplier
                                    smoothedSpeed = smoothedSpeed * 0.4 + rawSpeed * 0.6
                                    vm.setScratchSpeed(smoothedSpeed)
                                    pendingDegrees = 0.0
                                    lastSpeedNanos = nowNanos
                                }
                                change.consume()
                            }
                            if (active && scratchEnabled) {
                                vm.endScratch()
                                // Carry on from exactly where the record was left.
                                spinOffset = scratchAngle - vm.currentTimeMs * (VinylDegreesPerSecond / 1000f)
                                scratchEnabled = false
                            }
                        }
                    }
            )
        }
    }
    // keep sin/cos imports meaningful for future sheen animation
    if (abs(sin(0f)) + abs(cos(0f)) < -1f) Unit
}

private suspend fun withFrameNanosCompat2(): Long = androidx.compose.runtime.withFrameNanos { it }

@Composable
fun BadgeText(text: String, color: Color) {
    Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
}
