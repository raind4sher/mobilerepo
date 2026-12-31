package dev.mish.player.ui

import android.graphics.Bitmap
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.mish.player.BackgroundMotion
import dev.mish.player.MishBaseTheme
import dev.mish.player.MishLayoutStyle
import dev.mish.player.MishPlaylist
import dev.mish.player.MishTheme
import dev.mish.player.R
import dev.mish.player.Track
import dev.mish.player.player.PlayerViewModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

val LocalMishAccent = staticCompositionLocalOf { Color(0xFFA6E3A1) }
val LocalMishMain = staticCompositionLocalOf { Color.White }
val MishDim = Color(0xFF9294A1)

val MishFont = FontFamily(Font(R.font.delagothicone))

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun formatTimeSec(t: Double): String = formatTime((t * 1000).toLong())

/** Extracts a vivid color from album art, or null if the art has no usable color. */
fun artworkAccent(bitmap: Bitmap?): Color? {
    if (bitmap == null) return null
    return runCatching {
        val w = 24
        val h = 24
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var weight = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val pixel = small.getPixel(x, y)
                android.graphics.Color.colorToHSV(pixel, hsv)
                if (hsv[1] > 0.28f && hsv[2] > 0.22f && hsv[2] < 0.97f) {
                    val wgt = hsv[1].toDouble()
                    weight += wgt
                    r += android.graphics.Color.red(pixel) * wgt
                    g += android.graphics.Color.green(pixel) * wgt
                    b += android.graphics.Color.blue(pixel) * wgt
                }
            }
        }
        if (weight <= 0.0) return null
        val out = floatArrayOf(0f, 0f, 0f)
        android.graphics.Color.RGBToHSV(
            (r / weight).toInt().coerceIn(0, 255),
            (g / weight).toInt().coerceIn(0, 255),
            (b / weight).toInt().coerceIn(0, 255),
            out
        )
        out[1] = max(out[1], 0.55f)
        out[2] = 0.88f
        Color(android.graphics.Color.HSVToColor(out))
    }.getOrNull()
}

fun Modifier.mishGlass(corner: Dp = 20.dp, intensity: Float = 1f): Modifier {
    val shape = RoundedCornerShape(corner)
    return this
        .clip(shape)
        .background(
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.14f * intensity),
                    Color.White.copy(alpha = 0.035f * intensity),
                    Color.Black.copy(alpha = 0.10f * intensity),
                )
            )
        )
        .border(
            1.dp,
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.65f * intensity),
                    Color.White.copy(alpha = 0.12f * intensity),
                    Color.White.copy(alpha = 0.28f * intensity),
                )
            ),
            shape
        )
}

@Composable
fun MishChip(title: String, selected: Boolean, onClick: () -> Unit) {
    val accent = LocalMishAccent.current
    val shape = RoundedCornerShape(100)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accent else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = if (selected) 0.35f else 0.12f), shape)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            title,
            color = if (selected) Color(0xFF101410) else Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun Backdrop(theme: MishBaseTheme, modifier: Modifier = Modifier) {
    val accent = LocalMishAccent.current
    val brush = when (theme) {
        MishBaseTheme.SMOKED -> Brush.verticalGradient(listOf(Color(0xFF2B2B2B), Color(0xFF0F0F0F)))
        MishBaseTheme.AMOLED -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
        MishBaseTheme.CLEAR -> Brush.linearGradient(
            listOf(
                accent.copy(alpha = 0.45f),
                Color(0xFF3A6BFF).copy(alpha = 0.30f),
                Color(0xFF8A4DFF).copy(alpha = 0.35f),
            )
        )
    }
    Box(modifier.background(brush))
}

@Composable
fun ArtTile(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
    placeholder: String = "m",
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF353639), Color(0xFF252629)))),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(placeholder, fontFamily = MishFont, color = Color(0xFFC9C9CD), fontSize = 22.sp)
        }
    }
}

@Composable
fun PlaylistArt(vm: PlayerViewModel, playlist: MishPlaylist, size: Dp? = null, modifier: Modifier = Modifier) {
    val custom = vm.playlistCover(playlist)
    val fallback = remember(playlist.trackPaths, vm.tracks) {
        playlist.trackPaths.take(8).firstNotNullOfOrNull { path -> vm.tracks.firstOrNull { it.id == path }?.artwork }
    }
    val tile = Modifier.then(if (size != null) Modifier.size(size) else Modifier.fillMaxWidth()).then(modifier)
    ArtTile(bitmap = custom ?: fallback, modifier = tile, corner = 8.dp, placeholder = "♪")
}

@Composable
fun TrackRow(
    track: Track,
    highlighted: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val accent = LocalMishAccent.current
    val main = LocalMishMain.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
    ) {
        ArtTile(bitmap = track.artwork, modifier = Modifier.size(40.dp), corner = 8.dp, placeholder = "m")
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = if (highlighted) accent else main,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                color = if (highlighted) accent.copy(alpha = 0.75f) else MishDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (track.durationMs > 0) {
            Spacer(Modifier.width(8.dp))
            Text(formatTime(track.durationMs), color = MishDim, fontSize = 11.sp)
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}

// MARK: - Themed background

@Composable
fun ThemedBackground(
    vm: PlayerViewModel,
    modifier: Modifier = Modifier,
) {
    val theme = vm.themeStore.activeTheme
    val settings = vm.settings
    val custom = remember(theme.backgroundImageFilename, theme.id) { vm.themeStore.backgroundImage(theme) }
    val artwork = vm.currentTrack?.artwork

    val backdropBitmap: Bitmap?
    val blurPx: Float
    if (custom != null) {
        backdropBitmap = custom
        blurPx = if (theme.blurEnabled) theme.blurRadius else 0f
    } else if (artwork != null && settings.baseTheme != MishBaseTheme.AMOLED) {
        backdropBitmap = artwork
        val enabled = if (theme.overridesAlbumArtBlur) theme.blurEnabled else settings.albumBlurEnabled
        val base = if (theme.overridesAlbumArtBlur) theme.blurRadius else settings.albumBlurRadius
        blurPx = if (enabled) base else 0f
    } else {
        backdropBitmap = null
        blurPx = 0f
    }

    Box(modifier.fillMaxSize().background(Color(theme.backgroundHex))) {
        if (backdropBitmap != null) {
            val infinite = rememberInfiniteTransition(label = "bgmotion")
            val phase by infinite.animateFloat(
                initialValue = 0f,
                targetValue = (2 * Math.PI).toFloat(),
                animationSpec = infiniteRepeatable(tween(20_000, easing = LinearEasing), RepeatMode.Restart),
                label = "phase",
            )
            val tilt = rememberTilt(active = theme.motion == BackgroundMotion.PARALLAX)
            val scale = if (theme.motion == BackgroundMotion.NONE) 1.04f else 1.22f
            val xFrac = when (theme.motion) {
                BackgroundMotion.NONE -> 0f
                BackgroundMotion.SCROLLING -> sin(phase) * 0.09f
                BackgroundMotion.PARALLAX -> -tilt.x * 0.09f
            }
            val yFrac = when (theme.motion) {
                BackgroundMotion.NONE -> 0f
                BackgroundMotion.SCROLLING -> cos(phase * 0.7f) * 0.05f
                BackgroundMotion.PARALLAX -> -tilt.y * 0.05f
            }
            Image(
                bitmap = backdropBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (blurPx > 0f) Modifier.blur(blurPx.dp) else Modifier)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = size.width * xFrac
                        translationY = size.height * yFrac
                    }
            )
            Box(Modifier.fillMaxSize().background(Color(theme.backgroundHex).copy(alpha = theme.overlayOpacity)))
        } else {
            when (settings.baseTheme) {
                MishBaseTheme.SMOKED -> Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0xFF2B2B2B), Color(theme.backgroundHex)))
                    )
                )
                MishBaseTheme.AMOLED -> Box(Modifier.fillMaxSize().background(Color.Black))
                MishBaseTheme.CLEAR -> {
                    val accent = Color(theme.accentHex)
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                listOf(
                                    accent.copy(alpha = 0.3f),
                                    Color(theme.backgroundHex),
                                    Color(0xFF8A4DFF).copy(alpha = 0.22f),
                                )
                            )
                        )
                    )
                }
            }
        }
    }
}

/**
 * In-app backdrop for the full-bleed player: a static, blurred copy of the
 * album art fading into a dark gradient (same as iOS MishStaticArtworkBackground).
 */
@Composable
fun StaticArtworkBackground(artwork: Bitmap, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black)) {
        Image(
            bitmap = artwork.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().blur(60.dp),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.Black.copy(alpha = 0.42f),
                        0.5f to Color.Black.copy(alpha = 0.50f),
                        1f to Color.Black.copy(alpha = 0.74f),
                    )
                )
            )
        )
    }
}

/** Simple accelerometer tilt in -1..1, used for parallax backgrounds. */
@Composable
fun rememberTilt(active: Boolean): Offset {
    var tilt by remember { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current
    DisposableEffect(active) {
        val sensorManager = context.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        val sensor = sensorManager?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        if (!active || sensorManager == null || sensor == null) return@DisposableEffect onDispose {}
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                val gx = (event.values[0] / 9.81f).coerceIn(-1f, 1f)
                val gy = (event.values[1] / 9.81f).coerceIn(-1f, 1f)
                tilt = Offset(tilt.x + (gx - tilt.x) * 0.12f, tilt.y + (gy - tilt.y) * 0.12f)
            }

            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) {}
        }
        sensorManager.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sensorManager.unregisterListener(listener) }
    }
    return tilt
}

// MARK: - Special backgrounds / videos

@Composable
fun VideoSurface(
    rawRes: Int,
    modifier: Modifier = Modifier,
    looping: Boolean = true,
    songTimeMs: Long? = null,
    isPlaying: Boolean = true,
) {
    val context = LocalContext.current
    val playing by rememberUpdatedStateOf(isPlaying)
    val view = remember {
        VideoView(context).apply {
            setVideoURI(Uri.parse("android.resource://${context.packageName}/$rawRes"))
            setOnPreparedListener { mp ->
                mp.isLooping = looping
                mp.setVolume(0f, 0f)
                if (playing) start()
            }
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
    LaunchedEffect(isPlaying) {
        runCatching { if (isPlaying) view.start() else view.pause() }
    }
    if (songTimeMs != null) {
        LaunchedEffect(songTimeMs) {
            val current = runCatching { view.currentPosition }.getOrDefault(0)
            if (abs(current - songTimeMs) > 750) {
                runCatching { view.seekTo(songTimeMs.toInt()) }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { view.stopPlayback() } }
    }
}

@Composable
private fun <T> rememberUpdatedStateOf(value: T) = androidx.compose.runtime.rememberUpdatedState(value)

@Composable
fun UnderscoresBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.White)) {
        Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.bg_underscores),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.16f)))
    }
}

@Composable
fun JaneRemoverBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(0xFF101014))) {
        Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.bg_janeremover),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.20f)))
    }
}

@Composable
fun SmilePlusAlbumWall(artwork: Bitmap?, bpm: Double, beatIntensity: Float, modifier: Modifier = Modifier) {
    val spacing = 8f
    val tile = 96f
    val pitch = tile + spacing
    var offset by remember { mutableStateOf(0f) }
    LaunchedEffect(bpm) {
        var last = withFrameNanosCompat()
        while (true) {
            val now = withFrameNanosCompat()
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            last = now
            val normBpm = bpm.coerceIn(60.0, 180.0)
            val speed = (12 + (normBpm - 60) / 120 * 55).toFloat()
            offset = (offset + dt * speed) % pitch
        }
    }
    Box(modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        if (artwork != null) {
            val image = remember(artwork) { artwork.asImageBitmap() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = -15f
                        scaleX = 1.8f
                        scaleY = 1.8f
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column {
                    for (row in 0 until 9) {
                        Row {
                            for (col in 0 until 10) {
                                Image(
                                    bitmap = image,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(tile.dp)
                                        .padding(2.dp)
                                        .offset(x = (if (row % 2 == 0) offset else -offset).dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

// MARK: - Misc helpers

@Composable
fun GlossyRoundButton(
    size: Dp = 58.dp,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = CircleShape
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White, Color(0xFFDDE1E8), Color(0xFFAEB5C0))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.9f), shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
        content = content,
    )
}
