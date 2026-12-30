package dev.mish.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.audio.MishAudioFX
import dev.mish.player.audio.MishEQPreset
import dev.mish.player.player.PlayerViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pill shown on the Playing tab that opens the Audio FX sheet. */
@Composable
fun AudioFXPill(vm: PlayerViewModel, onClick: () -> Unit) {
    val accent = LocalMishAccent.current
    val main = LocalMishMain.current
    val special = vm.isSpecialUnderscores
    val active = vm.isAudioFXActive
    val summary = audioFXSummary(vm)
    val tint = if (active) accent else main.copy(alpha = 0.85f)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (special) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.12f))
                .border(
                    1.dp,
                    if (special) Color.Black.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.16f),
                    RoundedCornerShape(50),
                )
                .clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Tune, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                summary,
                color = tint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

private fun audioFXSummary(vm: PlayerViewModel): String {
    val parts = mutableListOf<String>()
    if (abs(vm.playbackSpeed - 1f) > 0.001f) {
        val speed = vm.playbackSpeed
        val isTenth = abs(speed * 10f - (speed * 10f).roundToInt()) < 0.001f
        parts.add(String.format(Locale.US, if (isTenth) "%.1f×" else "%.2f×", speed))
    }
    if (abs(vm.pitchSemitones) > 0.01f) {
        parts.add(String.format(Locale.US, "%+.1f st", vm.pitchSemitones))
    }
    if (vm.eqEnabled && vm.eqBands.any { abs(it) >= 0.05f }) {
        parts.add("EQ")
    }
    return if (parts.isEmpty()) "Audio FX" else parts.joinToString(" · ")
}

@Composable
fun AudioFXSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val accent = LocalMishAccent.current
    OverlayDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("Audio FX", onClose = onDismiss)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Pitch
                FxSection("Pitch", String.format(Locale.US, "%+.1f st", vm.pitchSemitones)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StepButton("−") { vm.setPitch(vm.pitchSemitones - 1f) }
                        Slider(
                            value = vm.pitchSemitones,
                            onValueChange = { vm.setPitch(it) },
                            valueRange = MishAudioFX.MIN_PITCH..MishAudioFX.MAX_PITCH,
                            steps = 47,
                            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        StepButton("+") { vm.setPitch(vm.pitchSemitones + 1f) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "SEMITONES",
                            color = MishDim,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.weight(1f),
                        )
                        for (value in listOf(-12f, -6f, -3f, 0f, 3f, 6f, 12f)) {
                            FxChip(
                                label = if (value == 0f) "0" else String.format(Locale.US, "%+.0f", value),
                                active = abs(vm.pitchSemitones - value) < 0.01f,
                                accent = accent,
                            ) { vm.setPitch(value) }
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                }

                // Speed
                FxSection("Speed", String.format(Locale.US, "%.2f×", vm.playbackSpeed)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StepButton("−") { vm.setSpeed(vm.playbackSpeed - 0.05f) }
                        Slider(
                            value = vm.playbackSpeed,
                            onValueChange = { vm.setSpeed(it) },
                            valueRange = MishAudioFX.MIN_SPEED..MishAudioFX.MAX_SPEED,
                            steps = 29,
                            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        StepButton("+") { vm.setSpeed(vm.playbackSpeed + 0.05f) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (value in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) {
                            FxChip(
                                label = if (value == 1f) "1×" else String.format(Locale.US, "%g×", value),
                                active = abs(vm.playbackSpeed - value) < 0.001f,
                                accent = accent,
                            ) { vm.setSpeed(value) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Speed keeps the pitch the same. Pitch keeps the speed the same.",
                        color = MishDim,
                        fontSize = 11.sp,
                    )
                }

                // EQ
                FxSection("Equalizer", null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("EQUALIZER", color = MishDim, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
                        Switch(checked = vm.eqEnabled, onCheckedChange = { vm.setEQEnabled(it) })
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (preset in MishAudioFX.presets) {
                            FxChip(
                                label = preset.name,
                                active = isActivePreset(vm.eqBands, preset),
                                accent = accent,
                            ) { vm.setEQBands(preset.gains) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (index in 0 until MishAudioFX.bandCount) {
                            val gain = vm.eqBands.getOrElse(index) { 0f }
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    if (abs(gain) < 0.05f) "0" else String.format(Locale.US, "%+.0f", gain),
                                    color = if (abs(gain) >= 0.05f) accent else Color.White.copy(alpha = 0.35f),
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.height(4.dp))
                                EqBandSlider(
                                    value = gain,
                                    enabled = vm.eqEnabled,
                                    accent = accent,
                                    onChange = { vm.setEQBand(index, it) },
                                    modifier = Modifier.fillMaxWidth().height(140.dp),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    MishAudioFX.labels[index],
                                    color = Color.White.copy(alpha = 0.6f),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }

                // Reset
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable { vm.resetAudioFX() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Reset Audio FX", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(30.dp))
            }
        }
    }
}

private fun isActivePreset(bands: FloatArray, preset: MishEQPreset): Boolean {
    if (bands.size != preset.gains.size) return false
    return bands.indices.all { abs(bands[it] - preset.gains[it]) < 0.05f }
}

@Composable
private fun FxSection(title: String, value: String?, content: @Composable () -> Unit) {
    val accent = LocalMishAccent.current
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            Text(
                title.uppercase(Locale.US),
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.6.sp,
                modifier = Modifier.weight(1f),
            )
            if (value != null) {
                Text(value, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(12.dp)
        ) { content() }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun FxChip(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Text(
        label,
        color = if (active) Color.Black else Color.White.copy(alpha = 0.82f),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) accent else Color.White.copy(alpha = 0.10f))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Vertical EQ slider. 0 dB sits in the middle. */
@Composable
private fun EqBandSlider(
    value: Float,
    enabled: Boolean,
    accent: Color,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val range = MishAudioFX.MAX_GAIN * 2f
    Box(
        modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val height = size.height.toFloat().coerceAtLeast(1f)
            fun update(y: Float) {
                val fraction = (1f - (y / height).coerceIn(0f, 1f))
                val raw = -MishAudioFX.MAX_GAIN + fraction * range
                onChange((raw * 2f).roundToInt() / 2f)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                update(down.position.y)
                down.consume()
                drag(down.id) { change ->
                    update(change.position.y)
                    change.consume()
                }
            }
        }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val alpha = if (enabled) 1f else 0.35f
            val cx = size.width / 2f
            val height = size.height
            val fraction = ((value + MishAudioFX.MAX_GAIN) / range).coerceIn(0f, 1f)
            val knobY = height * (1f - fraction)
            val centerY = height / 2f
            val trackW = 4.dp.toPx()

            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f * alpha),
                topLeft = Offset(cx - trackW / 2f, 0f),
                size = Size(trackW, height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackW / 2f),
            )
            val top = minOf(knobY, centerY)
            val fillHeight = abs(centerY - knobY)
            if (fillHeight > 0.5f) {
                drawRoundRect(
                    color = accent.copy(alpha = alpha),
                    topLeft = Offset(cx - trackW / 2f, top),
                    size = Size(trackW, fillHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackW / 2f),
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = alpha),
                radius = 7.dp.toPx(),
                center = Offset(cx, knobY),
            )
        }
    }
}
