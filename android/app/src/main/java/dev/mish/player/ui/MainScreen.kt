package dev.mish.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.R
import dev.mish.player.Track
import dev.mish.player.player.PlayerViewModel

enum class MishTab(val title: String, val icon: ImageVector) {
    LIBRARY("Library", Icons.Rounded.LibraryMusic),
    PLAYING("Playing", Icons.Rounded.MusicNote),
    QUEUE("Queue", Icons.Rounded.QueueMusic),
    LYRICS("Lyrics", Icons.Rounded.Lyrics),
    ABOUT("About", Icons.Rounded.Info),
}

@Composable
fun MainScreen(vm: PlayerViewModel) {
    val settings = vm.settings
    var tab by remember { mutableStateOf(MishTab.LIBRARY) }
    var showAppearance by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showThemeEditor by remember { mutableStateOf(false) }
    var showDownload by remember { mutableStateOf(false) }
    var showAudioFX by remember { mutableStateOf(false) }

    val pickFolder = rememberFolderPicker { uri, flags -> vm.addFolder(uri, flags) }
    val pickFiles = rememberAudioFilesPicker { uris, flags -> vm.addFiles(uris, flags) }

    Box(Modifier.fillMaxSize()) {
        val track = vm.currentTrack
        val isDoIt = settings.specialArtistModes &&
            track?.title?.trim().equals("Do It", ignoreCase = true) &&
            track?.artist?.trim().equals("underscores", ignoreCase = true)
        val isBeautySleep = settings.specialArtistModes &&
            track?.title?.trim().equals("Beauty Sleep", ignoreCase = true) &&
            track?.artist?.trim().equals("Jane Remover", ignoreCase = true)
        val specialUnderscores = vm.isSpecialUnderscores
        val fullBleed = tab == MishTab.PLAYING && vm.isFullBleedPlayer
        val fullBleedArt = if (fullBleed) track?.artwork else null

        val topBar: @Composable () -> Unit = {
            TopBar(
                vm = vm,
                onAddFolder = pickFolder,
                onAddFiles = pickFiles,
                onAppearance = { showAppearance = true },
                onThemeEditor = { showThemeEditor = true },
                onSettings = { showSettings = true },
                onDownload = { showDownload = true },
                onAudioFX = { showAudioFX = true },
            )
        }

        when {
            fullBleedArt != null -> StaticArtworkBackground(fullBleedArt, Modifier.fillMaxSize())

            vm.isSmilePlusMode -> SmilePlusAlbumWall(track?.artwork, vm.estimatedBPM, vm.beatIntensity, Modifier.fillMaxSize())

            isBeautySleep -> {
                VideoSurface(R.raw.beauty_sleep, Modifier.fillMaxSize(), looping = true)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.20f)))
            }

            isDoIt -> ThemedBackground(vm, Modifier.fillMaxSize())

            specialUnderscores -> UnderscoresBackground(Modifier.fillMaxSize())

            settings.specialArtistModes && vm.isJaneRemoverMode -> JaneRemoverBackground(Modifier.fillMaxSize())

            else -> ThemedBackground(vm, Modifier.fillMaxSize())
        }

        Column(Modifier.fillMaxSize()) {
            if (!fullBleed) topBar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    MishTab.LIBRARY -> {
                        if (vm.tracks.isEmpty() && vm.playlists.isEmpty()) {
                            EmptyLibraryState(vm) { pickFolder() }
                        } else {
                            LibraryScreen(vm)
                        }
                    }
                    MishTab.PLAYING -> NowPlayingScreen(
                        vm,
                        onShowLyrics = { tab = MishTab.LYRICS },
                        onShowAudioFX = { showAudioFX = true },
                        onShowQueue = { tab = MishTab.QUEUE },
                    )
                    MishTab.QUEUE -> QueueScreen(vm)
                    MishTab.LYRICS -> LyricsScreen(vm)
                    MishTab.ABOUT -> AboutScreen(vm)
                }
            }
            BottomNav(tab, transparent = fullBleed) { tab = it }
        }

        // Full-bleed player: the mish bar floats over the album art.
        if (fullBleed) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                topBar()
            }
        }
    }

    if (showAppearance) AppearanceSheet(vm) { showAppearance = false }
    if (showSettings) SettingsSheet(vm) { showSettings = false }
    if (showThemeEditor) ThemeEditorSheet(vm) { showThemeEditor = false }
    if (showDownload) DownloadSheet(vm) { showDownload = false }
    if (showAudioFX) AudioFXSheet(vm) { showAudioFX = false }
}

@Composable
private fun TopBar(
    vm: PlayerViewModel,
    onAddFolder: () -> Unit,
    onAddFiles: () -> Unit,
    onAppearance: () -> Unit,
    onThemeEditor: () -> Unit,
    onSettings: () -> Unit,
    onDownload: () -> Unit,
    onAudioFX: () -> Unit,
) {
    val main = LocalMishMain.current
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(88.dp), contentAlignment = Alignment.CenterStart) {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Rounded.Menu, contentDescription = "Menu", tint = main)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Add music folder…") },
                    onClick = { menuOpen = false; onAddFolder() },
                )
                DropdownMenuItem(
                    text = { Text("Add music files…") },
                    onClick = { menuOpen = false; onAddFiles() },
                )
                DropdownMenuItem(
                    text = { Text("Download audio…") },
                    onClick = { menuOpen = false; onDownload() },
                )
                DropdownMenuItem(
                    text = { Text("Appearance") },
                    onClick = { menuOpen = false; onAppearance() },
                )
                DropdownMenuItem(
                    text = { Text("Audio FX") },
                    onClick = { menuOpen = false; onAudioFX() },
                )
                DropdownMenuItem(
                    text = { Text(if (vm.discordEnabled) "Disconnect Discord" else "Connect Discord") },
                    onClick = { menuOpen = false; vm.toggleDiscord() },
                )
            }
        }
        Text(
            "mish",
            fontFamily = MishFont,
            fontSize = 20.sp,
            color = main,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        Row(Modifier.width(88.dp), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onThemeEditor) {
                Icon(Icons.Rounded.Brush, contentDescription = "Theme Studio", tint = main)
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Rounded.Tune, contentDescription = "Settings", tint = main)
            }
        }
    }
}

@Composable
private fun BottomNav(current: MishTab, transparent: Boolean = false, onSelect: (MishTab) -> Unit) {
    val special = LocalMishMain.current == Color.Black
    Row(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 6.dp)
            .fillMaxWidth()
            .then(
                if (transparent) Modifier
                else Modifier.mishGlass(corner = 24.dp).padding(5.dp)
            ),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (item in MishTab.entries) {
            val selected = item == current
            val fg = if (selected) {
                if (special) Color.Black else Color.White
            } else {
                if (special) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.58f)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(17.dp))
                    .background(
                        if (!transparent && selected) Color.White.copy(alpha = if (special) 0.14f else 0.16f)
                        else Color.Transparent
                    )
                    .border(
                        1.dp,
                        if (!transparent && selected) Color.White.copy(alpha = 0.24f) else Color.Transparent,
                        RoundedCornerShape(17.dp),
                    )
                    .clickable { onSelect(item) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(item.icon, contentDescription = item.title, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(3.dp))
                Text(item.title, color = fg, fontSize = 9.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(vm: PlayerViewModel, onPickFolder: () -> Unit) {
    val accent = LocalMishAccent.current
    val main = LocalMishMain.current
    Column(
        Modifier.fillMaxSize().padding(30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Home, contentDescription = null, tint = MishDim, modifier = Modifier.size(46.dp))
        Spacer(Modifier.height(12.dp))
        Text("No music yet", color = main, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Add a folder from the menu, or add songs from your phone's Music folder.",
            color = if (vm.isSpecialUnderscores) Color.Black.copy(alpha = 0.62f) else MishDim,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier
                .clip(CircleShape)
                .background(accent)
                .clickable { onPickFolder() }
                .padding(horizontal = 22.dp, vertical = 12.dp)
        ) {
            Text("Add music folder", color = Color(0xFF121812), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun QueueScreen(vm: PlayerViewModel) {
    val main = LocalMishMain.current
    Column(Modifier.fillMaxSize()) {
        Text(
            "QUEUE",
            color = main,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        if (vm.queue.isEmpty()) {
            Text("Queue is empty", color = MishDim, modifier = Modifier.padding(20.dp))
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(vm.queue.size, key = { vm.queue[it].id }) { index ->
                    val track = vm.queue[index]
                    TrackRow(
                        track = track,
                        highlighted = track.id == vm.currentTrack?.id,
                        onClick = { vm.playTrack(track) },
                        trailing = {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Remove from Queue",
                                tint = MishDim,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { vm.removeFromQueue(track) }
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalMishMain.current,
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 2.sp,
        modifier = modifier,
    )
}

