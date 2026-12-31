package dev.mish.player.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.MishBaseTheme
import dev.mish.player.MishLayoutStyle
import dev.mish.player.TransitionStyle
import dev.mish.player.net.LastFm
import dev.mish.player.player.PlayerViewModel
import kotlinx.coroutines.launch

// MARK: - Appearance

@Composable
fun AppearanceSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val settings = vm.settings
    val accent = LocalMishAccent.current
    OverlayDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("Appearance", onClose = onDismiss)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsSection("Theme") {
                    for (theme in MishBaseTheme.entries) {
                        val selected = settings.baseTheme == theme
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable { settings.baseTheme = theme }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))) {
                                Backdrop(theme, Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(theme.title, color = Color.White, fontWeight = FontWeight.Medium)
                                Text(theme.blurb, color = MishDim, fontSize = 11.sp)
                            }
                            if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = accent)
                        }
                    }
                }
                SettingsSection("Player layout") {
                    for (layout in MishLayoutStyle.entries) {
                        val selected = settings.layout == layout
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable { settings.layout = layout }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(layout.title, color = Color.White, modifier = Modifier.weight(1f))
                            if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = accent)
                        }
                    }
                }
                SettingsSection("Accent") {
                    ToggleRow(
                        title = "Album artwork accent",
                        subtitle = "Allow album artwork to influence the player's accent styling.",
                        checked = settings.albumArtAccent,
                        onChange = { settings.albumArtAccent = it },
                    )
                }
                Spacer(Modifier.height(30.dp))
            }
        }
    }
}

// MARK: - Settings (background, automix, last.fm)

@Composable
fun SettingsSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val settings = vm.settings
    val accent = LocalMishAccent.current
    OverlayDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("Settings", onClose = onDismiss)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SettingsSection("Album artwork") {
                    ToggleRow("Blurred background", null, settings.albumBlurEnabled, { settings.albumBlurEnabled = it })
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Text("Blur radius", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${settings.albumBlurRadius.toInt()}", color = MishDim, fontSize = 13.sp)
                    }
                    Slider(
                        value = settings.albumBlurRadius,
                        onValueChange = { settings.albumBlurRadius = it },
                        valueRange = 0f..100f,
                        enabled = settings.albumBlurEnabled,
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                    )
                    Row {
                        Text("Sharp", color = MishDim, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text("Dreamy", color = MishDim, fontSize = 11.sp)
                    }
                }

                SettingsSection("Visual effects") {
                    ToggleRow(
                        "Artist-specific backgrounds",
                        "Controls the special Underscores and Jane Remover backgrounds.",
                        settings.specialArtistModes,
                        { settings.specialArtistModes = it },
                    )
                    Spacer(Modifier.height(8.dp))
                    ToggleRow(
                        "Smile Plus album wall",
                        "Scrolling album art wall on SMILE! :D plus+. Turn off to use the normal album art background.",
                        settings.smilePlusWallEnabled,
                        { settings.smilePlusWallEnabled = it },
                    )
                }

                SettingsSection("Reset") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable {
                                settings.albumBlurEnabled = true
                                settings.albumBlurRadius = 55f
                            }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text("Reset to Default", color = Color.White, fontSize = 13.sp)
                    }
                }

                SettingsSection("AutoMix") {
                    ToggleRow(
                        "AutoMix",
                        "Mish analyzes tempo, loudness and brightness and picks a transition between songs.",
                        settings.autoMixEnabled,
                        { settings.autoMixEnabled = it },
                    )
                    Spacer(Modifier.height(8.dp))
                    for (style in TransitionStyle.entries) {
                        val selected = settings.autoMixStyle == style
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable(enabled = settings.autoMixEnabled) { settings.autoMixStyle = style }
                                .padding(vertical = 9.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(style.title, color = if (settings.autoMixEnabled) Color.White else Color.White.copy(alpha = 0.4f), fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = accent)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "On Android, crossfade fades the ending song out and the next one in. Tape stop slows the song down. Filter sweep and echo freeze currently use the fade-out fallback.",
                        color = MishDim,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }

                LastFmSection()

                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title.uppercase(),
            color = LocalMishAccent.current,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.6.sp,
            modifier = Modifier.padding(bottom = 8.dp),
        )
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
private fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = MishDim, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// MARK: - Last.fm

@Composable
private fun LastFmSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = LocalMishAccent.current
    var apiKey by remember { mutableStateOf(LastFm.savedApiKey) }
    var apiSecret by remember { mutableStateOf("") }
    var connectedUsername by remember { mutableStateOf(LastFm.connectedUsername) }
    var isWorking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val canAuthorize = apiKey.trim().isNotEmpty() &&
        (apiSecret.trim().isNotEmpty() || LastFm.hasSavedSecret) && !isWorking
    val canFinish = !isWorking && LastFm.hasSavedSecret && apiKey.trim().isNotEmpty()

    SettingsSection("Last.fm") {
        Text("LAST.FM API CREDENTIALS", color = MishDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(8.dp))
        MishTextField(apiKey, { apiKey = it }, "API key")
        Spacer(Modifier.height(8.dp))
        SecretField(apiSecret, { apiSecret = it }, "API shared secret")
        Spacer(Modifier.height(6.dp))
        Text(
            if (LastFm.hasSavedSecret) {
                "Your shared secret is saved on this device. Leave the field blank to keep it, or enter a replacement."
            } else {
                "Create an API account on Last.fm and enter its API key and shared secret."
            },
            color = MishDim,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )

        Spacer(Modifier.height(14.dp))
        if (connectedUsername != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF4CD964), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Connected as $connectedUsername", color = Color(0xFF4CD964), fontSize = 13.sp)
            }
        } else {
            Text("Not connected", color = MishDim, fontSize = 13.sp)
        }
        Spacer(Modifier.height(10.dp))
        ActionButton("Save credentials and authorize", enabled = canAuthorize) {
            scope.launch {
                isWorking = true
                statusMessage = null
                try {
                    LastFm.configure(apiKey, apiSecret)
                    apiSecret = ""
                    val url = LastFm.beginAuthorization()
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())))
                    statusIsError = false
                    statusMessage = "Approve Mish on Last.fm in the browser. Then return here and tap ‘I've approved Mish, finish connection’."
                } catch (e: Exception) {
                    statusIsError = true
                    statusMessage = e.message ?: "Couldn't start authorization."
                } finally {
                    isWorking = false
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        ActionButton("I've approved Mish, finish connection", enabled = canFinish, filled = false) {
            scope.launch {
                isWorking = true
                statusMessage = null
                try {
                    LastFm.configure(apiKey, apiSecret)
                    apiSecret = ""
                    val username = LastFm.finishAuthorization()
                    connectedUsername = username
                    statusIsError = false
                    statusMessage = "Mish is connected to Last.fm. Start a track to publish Now Playing information."
                } catch (e: Exception) {
                    statusIsError = true
                    statusMessage = e.message ?: "Couldn't finish the connection."
                } finally {
                    isWorking = false
                }
            }
        }
        if (connectedUsername != null) {
            Spacer(Modifier.height(8.dp))
            ActionButton("Disconnect Last.fm", enabled = !isWorking, filled = false, tint = Color(0xFFFF6B6B)) {
                LastFm.disconnect()
                connectedUsername = null
                statusIsError = false
                statusMessage = "Disconnected. Your API key and shared secret remain saved on this device."
            }
        }
        if (isWorking) {
            Spacer(Modifier.height(8.dp))
            Text("Working…", color = accent, fontSize = 12.sp)
        }
        statusMessage?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = if (statusIsError) Color(0xFFFF6B6B) else Color.White.copy(alpha = 0.8f), fontSize = 12.sp, lineHeight = 16.sp)
        }
        LastFm.lastStatus?.let {
            Spacer(Modifier.height(10.dp))
            Text("LAST ACTIVITY", color = MishDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(4.dp))
            Text(it, color = MishDim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Mish opens Last.fm in your browser for approval. Songs longer than 30 seconds scrobble after half the track or 4 minutes. Offline scrobbles are saved and sent later.",
            color = MishDim,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
    // accent used by styles above
    if (accent == accent) Unit
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, placeholder: String) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = KeyboardType.Password,
        ),
        cursorBrush = SolidColor(LocalMishAccent.current),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.4f), fontSize = 15.sp)
                inner()
            }
        },
    )
}

@Composable
private fun ActionButton(label: String, enabled: Boolean = true, filled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val accent = LocalMishAccent.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(if (filled) (if (enabled) accent else accent.copy(alpha = 0.35f)) else Color.White.copy(alpha = if (enabled) 0.10f else 0.04f))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (filled) Color(0xFF101410) else (tint ?: if (enabled) Color.White else Color.White.copy(alpha = 0.4f)),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
