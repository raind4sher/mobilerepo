package dev.mish.player

import android.graphics.Bitmap
import java.util.UUID

enum class RepeatMode { OFF, ALL, ONE }

enum class MishBaseTheme(val title: String, val blurb: String) {
    SMOKED("Smoked", "Soft charcoal, easy on the eyes"),
    AMOLED("AMOLED", "Pure black, battery friendly"),
    CLEAR("Clear", "Frosted glass over color");
}

enum class MishLayoutStyle(val title: String) {
    CLASSIC("Classic"),
    VINYL("Vinyl"),
    MINIMAL("Minimal");
}

enum class TransitionStyle(val title: String) {
    AUTO("Auto (smart pick)"),
    BLEND("Always crossfade"),
    HIGH_PASS_CUT("Filter sweep + cut"),
    ECHO_FREEZE("Echo freeze"),
    TAPE_STOP("Tape stop");

    companion object {
        fun from(raw: String?): TransitionStyle = entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

enum class BackgroundMotion(val title: String, val subtitle: String) {
    NONE("Still", "A stationary background"),
    SCROLLING("Slow scrolling", "The background drifts gently"),
    PARALLAX("Tilt parallax", "The background responds to device movement");
}

enum class DownloadState { WAITING, RESOLVING, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val id: String,
    val link: String,
    val title: String = "",
    val artist: String = "",
    val state: DownloadState = DownloadState.WAITING,
    val progress: Float = 0f,
    val error: String? = null,
)

data class Track(
    val id: String,
    val uri: String,
    var title: String,
    var artist: String = "Unknown Artist",
    var album: String = "Unknown Album",
    var durationMs: Long = 0L,
    var artwork: Bitmap? = null,
    var artworkUri: String? = null,
)

data class MishPlaylist(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val trackPaths: MutableList<String> = mutableListOf(),
    var coverFilename: String? = null,
)

data class MishTheme(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "Mish Default",
    var accentHex: Long = 0xFFA6E3A1L,
    var mainHex: Long = 0xFFFFFFFFL,
    var backgroundHex: Long = 0xFF101014L,
    var overlayOpacity: Float = 0.48f,
    var blurEnabled: Boolean = true,
    var blurRadius: Float = 55f,
    var overridesAlbumArtBlur: Boolean = false,
    var backgroundImageFilename: String? = null,
    var motion: BackgroundMotion = BackgroundMotion.NONE,
) {
    val displayName: String
        get() = name.trim().ifEmpty { "Untitled Theme" }

    val summary: String
        get() = "${motion.title} · ${if (backgroundImageFilename == null) "Color background" else "Custom image"}"

    companion object {
        fun starter() = MishTheme(name = "Mish Default")
    }
}
