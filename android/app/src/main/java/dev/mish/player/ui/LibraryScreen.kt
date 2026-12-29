package dev.mish.player.ui

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.MishPlaylist
import dev.mish.player.Track
import dev.mish.player.data.AlbumGroup
import dev.mish.player.data.MishGreeting
import dev.mish.player.data.albumGroups
import dev.mish.player.player.PlayerViewModel

private enum class LibSection(val title: String) { ALBUMS("Albums"), PLAYLISTS("Playlists"), SONGS("Songs") }

private sealed interface LibDest {
    data class Album(val id: String) : LibDest
    data class Playlist(val id: String) : LibDest
}

@Composable
fun LibraryScreen(vm: PlayerViewModel) {
    val main = LocalMishMain.current
    var section by remember { mutableStateOf(LibSection.ALBUMS) }
    var destination by remember { mutableStateOf<LibDest?>(null) }
    var showProfile by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var editingPlaylistId by remember { mutableStateOf<String?>(null) }
    var gridLayout by remember { mutableStateOf(false) }

    val greeting = remember(vm.profile.firstName) {
        if (vm.profile.firstName.isBlank()) "Your Library" else MishGreeting.text(vm.profile.firstName)
    }
    val pickFolder = rememberFolderPicker { uri, flags -> vm.addFolder(uri, flags) }

    Box(Modifier.fillMaxSize()) {
        val dest = destination
        if (dest != null) {
            when (dest) {
                is LibDest.Album -> AlbumDetail(vm, dest.id) { destination = null }
                is LibDest.Playlist -> PlaylistDetail(
                    vm = vm,
                    playlistId = dest.id,
                    onBack = { destination = null },
                    onEdit = { editingPlaylistId = dest.id },
                    onDeleted = { destination = null },
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        greeting,
                        color = main,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { showProfile = true }) {
                        MishAvatar(vm.profile, 32.dp)
                    }
                    IconButton(onClick = { showCreate = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "New playlist", tint = main)
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (s in LibSection.entries) {
                        MishChip(s.title, selected = s == section) { section = s }
                    }
                    Spacer(Modifier.weight(1f))
                    if (section == LibSection.ALBUMS) {
                        IconButton(onClick = { gridLayout = !gridLayout }) {
                            Icon(
                                if (gridLayout) Icons.Rounded.List else Icons.Rounded.GridView,
                                contentDescription = if (gridLayout) "Show as list" else "Show as grid",
                                tint = main,
                            )
                        }
                    }
                }

                if (vm.needsFolderPermission) {
                    ReconnectFolderBanner(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        onReconnect = { pickFolder() },
                    )
                }

                when (section) {
                    LibSection.ALBUMS -> AlbumsSection(vm, gridLayout) { destination = LibDest.Album(it) }
                    LibSection.PLAYLISTS -> PlaylistsSection(vm, onCreate = { showCreate = true }) { destination = LibDest.Playlist(it) }
                    LibSection.SONGS -> SongsSection(vm)
                }
            }
        }
    }

    if (showProfile) MishIDEditSheet(vm) { showProfile = false }
    if (showCreate) {
        PlaylistEditorSheet(vm, existingId = null, onClose = { showCreate = false }) { newId ->
            showCreate = false
            section = LibSection.PLAYLISTS
            destination = LibDest.Playlist(newId)
        }
    }
    val editId = editingPlaylistId
    if (editId != null) {
        PlaylistEditorSheet(vm, existingId = editId, onClose = { editingPlaylistId = null })
    }
}

@Composable
private fun ReconnectFolderBanner(modifier: Modifier = Modifier, onReconnect: () -> Unit) {
    val accent = LocalMishAccent.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable { onReconnect() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Music folder needs access", color = LocalMishMain.current, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("Tap to pick your folder again. Your songs are still saved.", color = MishDim, fontSize = 11.sp)
        }
        Text("Reconnect", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp))
    }
}

// MARK: - Albums

@Composable
private fun AlbumsSection(vm: PlayerViewModel, grid: Boolean, onOpen: (String) -> Unit) {
    val albums = remember(vm.tracks) { albumGroups(vm.tracks) }
    if (albums.isEmpty()) {
        EmptyHint("No albums yet", "Add some music to start your collection.")
        return
    }
    if (grid) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            gridItems(albums, key = { it.id }) { album ->
                Column(Modifier.clickable { onOpen(album.id) }) {
                    ArtTile(
                        bitmap = album.artwork,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        corner = 10.dp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(album.title, color = LocalMishMain.current, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(album.artist, color = MishDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(albums, key = { it.id }) { album ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(album.id) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtTile(album.artwork, Modifier.size(52.dp), corner = 8.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(album.title, color = LocalMishMain.current, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(album.artist, color = MishDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${album.tracks.size}", color = MishDim, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun AlbumDetail(vm: PlayerViewModel, albumId: String, onBack: () -> Unit) {
    val albums = remember(vm.tracks) { albumGroups(vm.tracks) }
    val album = albums.firstOrNull { it.id == albumId }
    if (album == null) {
        EmptyHint("Album not found", "It may have been removed from the library.")
        return
    }
    Column(Modifier.fillMaxSize()) {
        DetailHeader(album.title, album.artist, onBack)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtTile(album.artwork, Modifier.size(120.dp), corner = 12.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(album.title, color = LocalMishMain.current, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text("Album · ${album.artist}", color = MishDim, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                PlayAllButton { vm.playTracks(album.tracks, album.tracks.first()) }
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(album.tracks, key = { it.id }) { track ->
                TrackRow(
                    track = track,
                    highlighted = track.id == vm.currentTrack?.id,
                    onClick = { vm.playTracks(album.tracks, track) },
                )
            }
        }
    }
}

// MARK: - Playlists

@Composable
private fun PlaylistsSection(vm: PlayerViewModel, onCreate: () -> Unit, onOpen: (String) -> Unit) {
    if (vm.playlists.isEmpty()) {
        EmptyHint("No playlists yet", "Tap + to make your first one.")
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        gridItems(vm.playlists, key = { it.id }) { playlist ->
            Column(Modifier.clickable { onOpen(playlist.id) }) {
                PlaylistArt(vm, playlist, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                Spacer(Modifier.height(8.dp))
                Text(playlist.name, color = LocalMishMain.current, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val available = vm.tracksIn(playlist).size
                Text("$available song${if (available == 1) "" else "s"}", color = MishDim, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun PlaylistDetail(
    vm: PlayerViewModel,
    playlistId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
) {
    val playlist = vm.playlists.firstOrNull { it.id == playlistId }
    if (playlist == null) {
        onBack()
        return
    }
    val tracks = vm.tracksIn(playlist)

    Column(Modifier.fillMaxSize()) {
        DetailHeader(
            playlist.name,
            "${tracks.size} song${if (tracks.size == 1) "" else "s"}",
            onBack,
            actions = {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit playlist", tint = LocalMishMain.current)
                }
                IconButton(onClick = {
                    vm.deletePlaylist(playlistId)
                    onDeleted()
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete playlist", tint = Color(0xFFFF6B6B))
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistArt(vm, playlist, size = 120.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(playlist.name, color = LocalMishMain.current, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                if (tracks.isNotEmpty()) {
                    PlayAllButton { vm.playPlaylist(playlistId, tracks.first().id) }
                }
            }
        }
        if (tracks.isEmpty()) {
            EmptyHint("Playlist is empty", "Tap the edit button to add songs.")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(tracks.size, key = { tracks[it].id }) { index ->
                    val track = tracks[index]
                    TrackRow(
                        track = track,
                        highlighted = track.id == vm.currentTrack?.id,
                        onClick = { vm.playPlaylist(playlistId, track.id) },
                        trailing = {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Remove from playlist",
                                tint = MishDim,
                                modifier = Modifier.size(20.dp).clickable {
                                    val realIndex = playlist.trackPaths.indexOf(track.id)
                                    if (realIndex >= 0) vm.removeFromPlaylist(playlistId, realIndex)
                                }
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistEditorSheet(
    vm: PlayerViewModel,
    existingId: String?,
    onClose: () -> Unit,
    onCreated: ((String) -> Unit)? = null,
) {
    val existing = existingId?.let { id -> vm.playlists.firstOrNull { it.id == id } }
    var name by remember(existingId) { mutableStateOf(existing?.name ?: "") }
    var selected by remember(existingId) { mutableStateOf((existing?.trackPaths ?: emptyList()).toSet()) }
    var coverBytes by remember(existingId) { mutableStateOf<ByteArray?>(null) }
    var query by remember { mutableStateOf("") }
    val context = LocalContext.current
    val accent = LocalMishAccent.current

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            coverBytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        }
    }

    val canSave = name.trim().isNotEmpty()

    OverlayDialog(onDismiss = onClose) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader(
                title = if (existing == null) "New playlist" else "Edit playlist",
                onClose = onClose,
                actionLabel = "Save",
                actionEnabled = canSave,
                onAction = {
                    if (existing == null) {
                        val id = vm.createPlaylist(name, coverBytes)
                        if (id != null) {
                            val picked = vm.tracks.filter { it.id in selected }
                            vm.setPlaylistTracks(id, picked)
                            onCreated?.invoke(id) ?: onClose()
                        }
                    } else {
                        vm.renamePlaylist(existing.id, name)
                        coverBytes?.let { vm.setPlaylistCover(existing.id, it) }
                        val ordered = vm.tracks.filter { it.id in selected }
                        vm.setPlaylistTracks(existing.id, ordered)
                        onClose()
                    }
                },
            )
            Column(Modifier.padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(104.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                    ) {
                        val pickPreview = remember(coverBytes) {
                            coverBytes?.let { bytes -> android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                        }
                        val preview: Bitmap? = pickPreview ?: existing?.let { vm.playlistCover(it) }
                        ArtTile(preview, Modifier.fillMaxSize(), corner = 10.dp, placeholder = "♪")
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(6.dp).size(26.dp).clip(CircleShape).background(accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Pick cover", tint = Color.Black, modifier = Modifier.size(14.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Text("Tap the tile to pick a cover image", color = MishDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                MishTextField(name, { name = it }, "Playlist name")
                Spacer(Modifier.height(12.dp))
                MishTextField(query, { query = it }, "Search songs to add")
                Spacer(Modifier.height(8.dp))
                Text("${selected.size} selected", color = MishDim, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            val filtered = remember(query, vm.tracks) {
                val q = query.trim()
                if (q.isEmpty()) vm.tracks
                else vm.tracks.filter {
                    it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
                }
            }
            if (filtered.isEmpty()) {
                EmptyHint(if (vm.tracks.isEmpty()) "No songs in the library" else "No matches", "Add music first, then build your playlist.")
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { it.id }) { track ->
                        val isOn = track.id in selected
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (isOn) selected - track.id else selected + track.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (isOn) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = if (isOn) "Selected" else "Not selected",
                                tint = if (isOn) accent else MishDim,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f)) {
                                TrackRow(track)
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - Songs

@Composable
private fun SongsSection(vm: PlayerViewModel) {
    var query by remember { mutableStateOf("") }
    val accent = LocalMishAccent.current
    val filtered = remember(query, vm.tracks) {
        val q = query.trim()
        if (q.isEmpty()) vm.tracks
        else vm.tracks.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(horizontal = 20.dp)) {
            MishTextField(query, { query = it }, "Search your library")
        }
        Spacer(Modifier.height(8.dp))
        if (filtered.isEmpty()) {
            EmptyHint(
                if (vm.tracks.isEmpty()) "No songs yet" else "No matches",
                "Try a different search."
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filtered, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        highlighted = track.id == vm.currentTrack?.id,
                        onClick = { vm.playTrack(track) },
                        trailing = {
                            TrackMenu(
                                vm = vm,
                                track = track,
                                accent = accent,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackMenu(vm: PlayerViewModel, track: Track, accent: Color) {
    var open by remember { mutableStateOf(false) }
    Box {
        Icon(
            Icons.Rounded.MoreVert,
            contentDescription = "Song options",
            tint = MishDim,
            modifier = Modifier.size(24.dp).clickable { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (vm.playlists.isEmpty()) {
                DropdownMenuItem(text = { Text("No playlists yet") }, enabled = false, onClick = {})
            } else {
                for (playlist in vm.playlists) {
                    DropdownMenuItem(
                        text = { Text("Add to ${playlist.name}") },
                        onClick = {
                            vm.addToPlaylist(playlist.id, track)
                            open = false
                        },
                    )
                }
            }
            DropdownMenuItem(
                text = { Text("Remove from Library", color = Color(0xFFFF6B6B).takeIf { true } ?: accent) },
                onClick = {
                    open = false
                    vm.removeFromLibrary(track)
                },
            )
        }
    }
}

// MARK: - Shared bits

@Composable
private fun DetailHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    actions: (@Composable () -> Unit)? = null,
) {
    val main = LocalMishMain.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = main)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = main, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = MishDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (actions != null) actions()
    }
}

@Composable
private fun PlayAllButton(onClick: () -> Unit) {
    val accent = LocalMishAccent.current
    Row(
        Modifier
            .clip(CircleShape)
            .background(accent)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color(0xFF101410), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text("Play", color = Color(0xFF101410), fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
private fun EmptyHint(title: String, message: String) {
    Column(
        Modifier.fillMaxSize().padding(30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = LocalMishMain.current, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(message, color = MishDim, fontSize = 12.sp)
    }
}
