package dev.mish.player.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

private fun persistFlagsFrom(intent: Intent?): Int {
    val raw = intent?.flags ?: 0
    val modes = raw and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    return if (modes == 0) Intent.FLAG_GRANT_READ_URI_PERMISSION else modes
}

/**
 * Opens the system folder picker and hands back the raw grant flags from the result,
 * so the caller can persist access properly across app restarts.
 */
@Composable
fun rememberFolderPicker(onPicked: (Uri, Int) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val intent = result.data
        val uri = intent?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            onPicked(uri, persistFlagsFrom(intent))
        }
    }
    return {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        launcher.launch(intent)
    }
}

/**
 * Opens the system file picker for audio files and hands back the raw grant flags.
 */
@Composable
fun rememberAudioFilesPicker(onPicked: (List<Uri>, Int) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val intent = result.data
        if (result.resultCode == Activity.RESULT_OK && intent != null) {
            val uris = buildList {
                intent.data?.let { add(it) }
                intent.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { add(it) }
                }
            }
            if (uris.isNotEmpty()) onPicked(uris, persistFlagsFrom(intent))
        }
    }
    return {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        launcher.launch(intent)
    }
}
