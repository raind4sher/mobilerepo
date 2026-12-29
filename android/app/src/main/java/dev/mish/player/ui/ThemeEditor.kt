package dev.mish.player.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.BackgroundMotion
import dev.mish.player.MishTheme
import dev.mish.player.player.PlayerViewModel

@Composable
fun ThemeEditorSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val store = vm.themeStore
    var editingId by remember { mutableStateOf<String?>(null) }
    val accent = LocalMishAccent.current

    OverlayDialog(onDismiss) {
        val editing = editingId?.let { id -> store.themes.firstOrNull { it.id == id } }
        if (editing == null) {
            Column(Modifier.fillMaxSize()) {
                DialogHeader("Theme Studio", onClose = onDismiss)
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text("YOUR THEMES", color = accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.6.sp)
                    }
                    items(store.themes, key = { it.id }) { theme ->
                        val isActive = theme.id == store.activeTheme.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .clickable {
                                    store.select(theme.id)
                                    editingId = theme.id
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))) {
                                Box(Modifier.weight(1f).fillMaxSize().background(Color(theme.backgroundHex)))
                                Box(Modifier.weight(1f).fillMaxSize().background(Color(theme.accentHex)))
                                Box(Modifier.weight(1f).fillMaxSize().background(Color(theme.mainHex)))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(theme.displayName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(theme.summary, color = MishDim, fontSize = 11.sp)
                            }
                            if (isActive) Icon(Icons.Rounded.CheckCircle, contentDescription = "Active", tint = accent)
                            if (store.themes.size > 1) {
                                Box(
                                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).clickable { store.delete(theme.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete theme", tint = Color(0xFFFF6B6B), modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .clickable {
                                    val id = store.createTheme()
                                    editingId = id
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = accent)
                            Spacer(Modifier.width(10.dp))
                            Text("Create a theme", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        }
                    }
                }
            }
        } else {
            ThemeDetailEditor(vm, editing, onDone = { editingId = null })
        }
    }
}

@Composable
private fun ThemeDetailEditor(vm: PlayerViewModel, theme: MishTheme, onDone: () -> Unit) {
    val store = vm.themeStore
    val accent = LocalMishAccent.current
    val context = LocalContext.current

    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) store.setBackgroundImage(theme.id, bytes)
        }
    }

    Column(Modifier.fillMaxSize()) {
        DialogHeader("Edit Theme", onClose = onDone)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Preview
            val bgImage = remember(theme.backgroundImageFilename) { store.backgroundImage(theme) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(130.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(theme.backgroundHex)),
                contentAlignment = Alignment.Center,
            ) {
                if (bgImage != null) {
                    Image(
                        bitmap = bgImage.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(Modifier.fillMaxSize().background(Color(theme.backgroundHex).copy(alpha = theme.overlayOpacity)))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("mish", fontFamily = MishFont, color = Color(theme.accentHex), fontSize = 34.sp)
                    Text("Sample title", color = Color(theme.mainHex), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }

            EditorCard("Name") {
                MishTextField(theme.name, { store.update(theme.copy(name = it)) }, "Theme name")
            }

            EditorCard("Colors") {
                ColorEditor("Accent", theme.accentHex) { store.update(theme.copy(accentHex = it)) }
                Spacer(Modifier.height(10.dp))
                ColorEditor("Main text", theme.mainHex) { store.update(theme.copy(mainHex = it)) }
                Spacer(Modifier.height(10.dp))
                ColorEditor("Background tint", theme.backgroundHex) { store.update(theme.copy(backgroundHex = it)) }
            }

            EditorCard("Background picture") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (bgImage != null) {
                        ArtTile(bgImage, Modifier.size(72.dp), corner = 10.dp)
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionPill("Pick image") {
                            pickBackground.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        if (theme.backgroundImageFilename != null) {
                            ActionPill("Clear image", tint = Color(0xFFFF6B6B)) {
                                store.clearBackgroundImage(theme.id)
                            }
                        }
                    }
                }
            }

            EditorCard("Blur") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enable blur", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = theme.blurEnabled, onCheckedChange = { store.update(theme.copy(blurEnabled = it)) })
                }
                Spacer(Modifier.height(6.dp))
                Row {
                    Text("Blur radius", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("${theme.blurRadius.toInt()}", color = MishDim, fontSize = 13.sp)
                }
                Slider(
                    value = theme.blurRadius,
                    onValueChange = { store.update(theme.copy(blurRadius = it)) },
                    valueRange = 0f..100f,
                    enabled = theme.blurEnabled,
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Override album art blur", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = theme.overridesAlbumArtBlur,
                        onCheckedChange = { store.update(theme.copy(overridesAlbumArtBlur = it)) },
                    )
                }
            }

            EditorCard("Tint & motion") {
                Row {
                    Text("Overlay opacity", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("%.2f".format(theme.overlayOpacity), color = MishDim, fontSize = 13.sp)
                }
                Slider(
                    value = theme.overlayOpacity,
                    onValueChange = { store.update(theme.copy(overlayOpacity = it)) },
                    valueRange = 0f..0.9f,
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                )
                Spacer(Modifier.height(6.dp))
                for (motion in BackgroundMotion.entries) {
                    val selected = theme.motion == motion
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                            .clickable { store.update(theme.copy(motion = motion)) }
                            .padding(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(motion.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(motion.subtitle, color = MishDim, fontSize = 11.sp)
                        }
                        if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = accent)
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun EditorCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(14.dp)
    ) {
        Text(title.uppercase(), color = LocalMishAccent.current, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun ActionPill(label: String, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable { onClick() }
            .padding(vertical = 9.dp)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ColorEditor(label: String, hex: Long, onChange: (Long) -> Unit) {
    val accent = LocalMishAccent.current
    var hsv by remember { mutableStateOf(hexToHsv(hex)) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFF000000L or hex))
                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(7.dp))
            )
        }
        Text("Hue", color = MishDim, fontSize = 10.sp)
        Slider(
            value = hsv[0] / 360f,
            onValueChange = {
                hsv = floatArrayOf(it * 360f, hsv[1], hsv[2])
                onChange(hsvToHex(hsv))
            },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
        )
        Text("Saturation", color = MishDim, fontSize = 10.sp)
        Slider(
            value = hsv[1],
            onValueChange = {
                hsv = floatArrayOf(hsv[0], it, hsv[2])
                onChange(hsvToHex(hsv))
            },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
        )
        Text("Brightness", color = MishDim, fontSize = 10.sp)
        Slider(
            value = hsv[2],
            onValueChange = {
                hsv = floatArrayOf(hsv[0], hsv[1], it.coerceAtLeast(0.05f))
                onChange(hsvToHex(hsv))
            },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
        )
    }
}

private fun hexToHsv(hex: Long): FloatArray {
    val r = ((hex shr 16) and 0xFF).toInt()
    val g = ((hex shr 8) and 0xFF).toInt()
    val b = (hex and 0xFF).toInt()
    val out = FloatArray(3)
    android.graphics.Color.RGBToHSV(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), out)
    return out
}

private fun hsvToHex(hsv: FloatArray): Long {
    val color = android.graphics.Color.HSVToColor(
        floatArrayOf(
            hsv[0].coerceIn(0f, 360f),
            hsv[1].coerceIn(0f, 1f),
            hsv[2].coerceIn(0f, 1f),
        )
    )
    return 0xFF000000L or (color.toLong() and 0xFFFFFFL)
}
