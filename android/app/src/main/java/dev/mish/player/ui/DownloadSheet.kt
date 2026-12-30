package dev.mish.player.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.DownloadItem
import dev.mish.player.DownloadState
import dev.mish.player.player.PlayerViewModel

@Composable
fun DownloadSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val accent = LocalMishAccent.current
    var link by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf<String?>(null) }
    val items = vm.downloads

    OverlayDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("Download audio", onClose = onDismiss)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Paste a YouTube or SoundCloud song link. Mish saves the song on your phone and adds it to your library.",
                    color = MishDim,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                MishTextField(
                    value = link,
                    onChange = { link = it; if (hint != null) hint = null },
                    placeholder = "YouTube or SoundCloud link",
                    keyboardType = KeyboardType.Uri,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(if (link.isNotBlank()) accent else accent.copy(alpha = 0.35f))
                        .clickable(enabled = link.isNotBlank()) {
                            if (vm.enqueueDownload(link)) {
                                link = ""
                                hint = null
                            } else {
                                hint = "Paste a YouTube or SoundCloud link first."
                            }
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Download", color = Color(0xFF101410), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                hint?.let {
                    Text(it, color = Color(0xFFFF6B6B), fontSize = 12.sp)
                }

                if (items.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "DOWNLOADS",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.6.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (items.any { it.state == DownloadState.DONE || it.state == DownloadState.FAILED }) {
                            Text(
                                "Clear done",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { vm.clearFinishedDownloads() },
                            )
                        }
                    }
                    for (item in items.asReversed()) {
                        DownloadRow(item) { vm.dismissDownload(item.id) }
                    }
                }

                Text(
                    "YouTube and SoundCloud send AAC audio. Mish saves the best stream as an m4a file, so it plays offline and stays in your library.",
                    color = MishDim,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, onDismiss: () -> Unit) {
    val accent = LocalMishAccent.current
    val finished = item.state == DownloadState.DONE || item.state == DownloadState.FAILED
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.title.ifBlank { item.link },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    statusText(item),
                    color = if (item.state == DownloadState.FAILED) Color(0xFFFF6B6B) else MishDim,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            if (finished) {
                Text(
                    "Dismiss",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onDismiss() }.padding(start = 10.dp),
                )
            }
        }
        if (item.state == DownloadState.DOWNLOADING) {
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(item.progress.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(accent),
                )
            }
        }
    }
}

private fun statusText(item: DownloadItem): String = when (item.state) {
    DownloadState.WAITING -> "Waiting…"
    DownloadState.RESOLVING -> "Finding the song…"
    DownloadState.DOWNLOADING -> "Downloading ${(item.progress * 100).toInt()}%"
    DownloadState.DONE -> "Saved to your library"
    DownloadState.FAILED -> item.error ?: "Download failed."
}
