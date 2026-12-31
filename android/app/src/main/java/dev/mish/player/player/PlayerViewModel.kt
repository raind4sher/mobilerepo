package dev.mish.player.player

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.mish.player.BuildConfig
import dev.mish.player.DownloadItem
import dev.mish.player.DownloadState
import dev.mish.player.MishApplication
import dev.mish.player.MishPlaylist
import dev.mish.player.RepeatMode
import dev.mish.player.Track
import dev.mish.player.TransitionStyle
import dev.mish.player.audio.AudioSession
import dev.mish.player.audio.AutoMixEngine
import dev.mish.player.audio.AutoMixRouter
import dev.mish.player.audio.MishAudioFX
import dev.mish.player.audio.MishBeatDetector
import dev.mish.player.audio.MishScratchEngine
import dev.mish.player.audio.SpectrumTap
import dev.mish.player.discord.DiscordArtworkCache
import dev.mish.player.discord.DiscordBridge
import dev.mish.player.net.AudioDownloader
import dev.mish.player.net.LastFMScrobble
import dev.mish.player.net.LastFm
import dev.mish.player.net.LyricsController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val app: MishApplication = application as MishApplication
    val settings get() = app.settings
    val themeStore get() = app.themeStore
    val profile get() = app.profileStore
    val lyrics = LyricsController()

    private val prefs = app.getSharedPreferences("mish.library", android.content.Context.MODE_PRIVATE)

    // Must be declared before init: loadLibraryState() and rescan() run from init.
    private val diagLines = mutableListOf<String>()
    private val diagFile: File
        get() = File(app.filesDir, "library-log.txt")
    private val rootsBackupFile: File
        get() = File(app.filesDir, "roots.txt")
    private var emptyRescanRetries = 0

    // MARK: - UI state

    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var currentTrack by mutableStateOf<Track?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var hasActivePlayback by mutableStateOf(false)
        private set
    var currentTimeMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var spectrum by mutableStateOf(List(MishSpectrumAnalyzerBandCount) { 0f })
        private set
    var estimatedBPM by mutableStateOf(0.0)
        private set
    var beatIntensity by mutableStateOf(0f)
        private set
    var playlists by mutableStateOf<List<MishPlaylist>>(emptyList())
        private set
    var queueTracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var currentQueueIndex by mutableStateOf(0)
        private set
    var isScratching by mutableStateOf(false)
        private set

    var shuffleOn by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(RepeatMode.OFF)
        private set

    // MARK: - Audio FX (saved between launches)
    var eqEnabled by mutableStateOf(prefs.getBoolean("audioFxEqEnabled", true))
        private set
    var eqBands by mutableStateOf(loadEqBands())
        private set
    var playbackSpeed by mutableStateOf(
        prefs.getFloat("audioFxSpeed", 1f).coerceIn(MishAudioFX.MIN_SPEED, MishAudioFX.MAX_SPEED)
    )
        private set
    var pitchSemitones by mutableStateOf(
        prefs.getFloat("audioFxPitch", 0f).coerceIn(MishAudioFX.MIN_PITCH, MishAudioFX.MAX_PITCH)
    )
        private set

    /** True when speed, pitch or any EQ band is not flat. */
    val isAudioFXActive: Boolean
        get() = abs(playbackSpeed - 1f) > 0.001f ||
            abs(pitchSemitones) > 0.01f ||
            (eqEnabled && eqBands.any { abs(it) >= 0.05f })

    var roots by mutableStateOf<List<String>>(emptyList())
        private set

    /** True when a saved music folder no longer has durable access and needs to be picked again. */
    var needsFolderPermission by mutableStateOf(false)
        private set

    /** Short human-readable note about the last folder scan, shown on the About tab. */
    var libraryStatus by mutableStateOf("Not scanned yet")
        private set

    /** Recent library events, saved to a file so they survive a restart and show on the About tab. */
    var libraryLog by mutableStateOf("")
        private set

    /** Discord Rich Presence toggle, saved between launches. */
    var discordEnabled by mutableStateOf(prefs.getBoolean("discordEnabled", false))
        private set
    var discordReady by mutableStateOf(false)
        private set

    /** Active and recent YouTube / SoundCloud downloads. */
    var downloads by mutableStateOf<List<DownloadItem>>(emptyList())
        private set

    /** True when the Discord SDK is included in this build. */
    val discordAvailable: Boolean
        get() = DiscordBridge.isAvailable

    /** True when every saved folder still has durable read access. */
    val hasDurableAccess: Boolean
        get() = roots.isNotEmpty() && roots.all { hasPersistedAccess(it) }

    val isUnderscoresMode: Boolean
        get() = hasActivePlayback && currentTrack?.artist?.trim()?.equals("underscores", ignoreCase = true) == true

    /**
     * True only when the special underscores look is turned on, so it matches the white background.
     * Stays off in AMOLED mode, where black text would sit on a black background.
     */
    val isSpecialUnderscores: Boolean
        get() = settings.specialArtistModes &&
            settings.baseTheme != dev.mish.player.MishBaseTheme.AMOLED &&
            isUnderscoresMode

    val isJaneRemoverMode: Boolean
        get() = hasActivePlayback && currentTrack?.artist?.trim()?.equals("Jane Remover", ignoreCase = true) == true

    val isSmilePlusMode: Boolean
        get() = settings.smilePlusWallEnabled && hasActivePlayback && currentTrack?.album?.trim()?.equals("SMILE! :D plus+", ignoreCase = true) == true

    private fun currentTrackIs(title: String, artist: String): Boolean {
        val t = currentTrack ?: return false
        return settings.specialArtistModes &&
            t.title.trim().equals(title, ignoreCase = true) &&
            t.artist.trim().equals(artist, ignoreCase = true)
    }

    /**
     * True when the Playing tab uses the full-bleed Apple Music style layout:
     * static art at the top edge, lyrics over the art, controls below.
     * Same conditions as the iOS playingFullBleed / appleMusicLayout.
     */
    val isFullBleedPlayer: Boolean
        get() {
            val track = currentTrack ?: return false
            if (track.artwork == null) return false
            if (settings.layout != dev.mish.player.MishLayoutStyle.CLASSIC) return false
            if (settings.baseTheme == dev.mish.player.MishBaseTheme.AMOLED) return false
            if (themeStore.activeTheme.backgroundImageFilename != null) return false
            if (isUnderscoresMode) return false
            if (settings.specialArtistModes && isJaneRemoverMode) return false
            if (isSmilePlusMode) return false
            if (currentTrackIs("Do It", "underscores")) return false
            if (currentTrackIs("Beauty Sleep", "Jane Remover")) return false
            return true
        }

    val queue: List<Track>
        get() = queueTracks

    val upNext: List<Track>
        get() {
            val list = queueTracks
            if (list.isEmpty()) return emptyList()
            val c = controller
            val startIdx = if (c != null && c.mediaItemCount == list.size) c.currentMediaItemIndex else currentQueueIndex
            val result = mutableListOf<Track>()
            var pos = startIdx.coerceAtLeast(0)
            var checked = 0
            while (checked < list.size && result.size < 3) {
                pos++
                if (pos >= list.size) {
                    if (repeatMode != RepeatMode.ALL) break
                    pos = 0
                }
                checked++
                val t = list[pos]
                if (t.id == currentTrack?.id) continue
                result.add(t)
            }
            return result
        }

    // MARK: - Private

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var activePlaylistPaths: List<String>? = null
    private var removedIds: MutableSet<String> = mutableSetOf()
    private var metadataJob: Job? = null
    private var scanJob: Job? = null
    private val coverCache = HashMap<String, Bitmap>()

    private val beatDetector = MishBeatDetector()
    private val autoMix = AutoMixEngine()
    private var autoMixArmedId: String? = null
    private var autoMixActive = false
    private var autoMixJob: Job? = null

    private var scratchEngine: MishScratchEngine? = null
    private var scratchJob: Job? = null
    private var scratchResumesPlayback = false
    private var scratchGeneration = 0

    private var listenedMs = 0L
    private var lastListenTick = 0L
    private var playStartedAtSec = 0L
    private var didScrobble = false

    private val downloadMutex = Mutex()
    private val downloadIndexLock = Any()

    private var discordJob: Job? = null
    private var discordLastStartMs = 0L
    private var discordLastSentAt = 0L
    private var discordLastDurationMs = 0L
    private var discordArtTrackId: String? = null
    private var discordArtUrl: String? = null

    private val spectrumTap = SpectrumTap { bands ->
        spectrum = bands.toList()
        beatDetector.process(bands, currentTimeMs / 1000.0)
        estimatedBPM = beatDetector.bpm
        beatIntensity = beatDetector.beatIntensity
    }

    init {
        MishAudioFX.processor.setBands(eqBands, eqEnabled)
        loadLibraryState()
        restorePlaylists()
        connectController()
        viewModelScope.launch {
            while (isActive) {
                tick()
                delay(100)
            }
        }
        rescan()
        if (discordEnabled) DiscordBridge.start(app)
    }

    // MARK: - Controller

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            this@PlayerViewModel.isPlaying = isPlaying
            if (isPlaying) {
                hasActivePlayback = true
                resetScrobble()
                currentTrack?.let { publishNowPlaying(it) }
            }
            updateDiscordPresence()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromController()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                hasActivePlayback = false
                isPlaying = false
                currentTimeMs = 0L
                beatDetector.reset()
                updateDiscordPresence()
            } else if (playbackState == Player.STATE_READY) {
                refreshDuration()
            }
        }
    }

    private fun connectController() {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(playerListener)
            c.repeatMode = exoRepeat(repeatMode)
            applyPlaybackParameters(c)
            if (c.mediaItemCount > 0) {
                val list = (0 until c.mediaItemCount).mapNotNull { i ->
                    c.getMediaItemAt(i).mediaId.let { id -> tracks.firstOrNull { it.id == id } }
                }
                if (list.isNotEmpty()) {
                    queueTracks = list
                    currentQueueIndex = c.currentMediaItemIndex.coerceIn(0, list.lastIndex)
                }
            }
            syncFromController()
            spectrumTap.attach(AudioSession.id)
        }, ContextCompat.getMainExecutor(app))
    }

    private fun exoRepeat(mode: RepeatMode): Int = when (mode) {
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun syncFromController() {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        val track = tracks.firstOrNull { it.id == item.mediaId } ?: currentTrack
        if (track == null) return
        val changed = track.id != currentTrack?.id
        currentQueueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
        currentTrack = track
        if (changed) {
            durationMs = if (c.duration > 0) c.duration else track.durationMs
            autoMixArmedId = null
            resetScrobble()
            beatDetector.reset()
            estimatedBPM = 0.0
            beatIntensity = 0f
            lyrics.clear()
            viewModelScope.launch { lyrics.load(track.artist, track.title) }
            publishNowPlaying(track)
            updateDiscordPresence()
        }
    }

    private fun refreshDuration() {
        val c = controller ?: return
        val d = c.duration
        val before = durationMs
        if (d > 0 && d != C.TIME_UNSET) durationMs = d
        else currentTrack?.let { if (it.durationMs > 0) durationMs = it.durationMs }
        if (durationMs != before && discordEnabled && discordReady) updateDiscordPresence()
    }

    private fun tick() {
        if (discordEnabled || discordReady) discordTick()
        val c = controller ?: return
        if (isScratching) {
            scratchEngine?.let { currentTimeMs = (it.currentSeconds * 1000.0).toLong().coerceAtLeast(0L) }
        } else if (c.mediaItemCount > 0) {
            currentTimeMs = c.currentPosition.coerceAtLeast(0L)
            refreshDuration()
        }
        spectrumTap.attach(AudioSession.id)
        if (isPlaying && !isScratching) {
            scrobbleTick()
            autoMixTick(c)
        }
    }

    // MARK: - Audio FX

    private fun loadEqBands(): FloatArray {
        val saved = prefs.getString("audioFxEqBands", null) ?: return MishAudioFX.flat()
        val parts = saved.split(",").mapNotNull { it.trim().toFloatOrNull() }
        if (parts.size != MishAudioFX.bandCount) return MishAudioFX.flat()
        return parts.toFloatArray()
    }

    private fun pitchFactor(): Float = 2.0.pow(pitchSemitones / 12.0).toFloat()

    private fun fxPlaybackParameters(): PlaybackParameters =
        PlaybackParameters(
            playbackSpeed.coerceIn(MishAudioFX.MIN_SPEED, MishAudioFX.MAX_SPEED),
            pitchFactor(),
        )

    /** Applies the current speed and pitch, unless a scratch or AutoMix transition is using them. */
    private fun applyPlaybackParameters(c: MediaController) {
        if (isScratching || autoMixActive) return
        runCatching { c.playbackParameters = fxPlaybackParameters() }
    }

    fun setSpeed(value: Float) {
        val clamped = value.coerceIn(MishAudioFX.MIN_SPEED, MishAudioFX.MAX_SPEED)
        val rounded = (clamped * 20f).roundToInt() / 20f
        if (rounded == playbackSpeed) return
        playbackSpeed = rounded
        prefs.edit().putFloat("audioFxSpeed", rounded).apply()
        controller?.let { applyPlaybackParameters(it) }
    }

    fun setPitch(semitones: Float) {
        val clamped = semitones.coerceIn(MishAudioFX.MIN_PITCH, MishAudioFX.MAX_PITCH)
        if (clamped == pitchSemitones) return
        pitchSemitones = clamped
        prefs.edit().putFloat("audioFxPitch", clamped).apply()
        controller?.let { applyPlaybackParameters(it) }
    }

    fun setEQEnabled(on: Boolean) {
        if (on == eqEnabled) return
        eqEnabled = on
        prefs.edit().putBoolean("audioFxEqEnabled", on).apply()
        MishAudioFX.processor.setBands(eqBands, on)
    }

    fun setEQBand(index: Int, gain: Float) {
        if (index !in eqBands.indices) return
        val clamped = gain.coerceIn(-MishAudioFX.MAX_GAIN, MishAudioFX.MAX_GAIN)
        if (clamped == eqBands[index]) return
        val next = eqBands.copyOf()
        next[index] = clamped
        setEQBands(next)
    }

    fun setEQBands(gains: FloatArray) {
        if (gains.size != MishAudioFX.bandCount) return
        val next = FloatArray(MishAudioFX.bandCount) {
            gains[it].coerceIn(-MishAudioFX.MAX_GAIN, MishAudioFX.MAX_GAIN)
        }
        eqBands = next
        prefs.edit().putString("audioFxEqBands", next.joinToString(",")).apply()
        MishAudioFX.processor.setBands(next, eqEnabled)
    }

    fun resetAudioFX() {
        playbackSpeed = 1f
        pitchSemitones = 0f
        eqEnabled = true
        eqBands = MishAudioFX.flat()
        prefs.edit()
            .putFloat("audioFxSpeed", 1f)
            .putFloat("audioFxPitch", 0f)
            .putBoolean("audioFxEqEnabled", true)
            .putString("audioFxEqBands", eqBands.joinToString(","))
            .apply()
        MishAudioFX.processor.setBands(eqBands, true)
        controller?.let { applyPlaybackParameters(it) }
    }

    // MARK: - Queue / playback

    private fun mediaItem(track: Track): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .apply { track.artworkUri?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
        return MediaItem.Builder()
            .setUri(track.uri)
            .setMediaId(track.id)
            .setMediaMetadata(meta)
            .build()
    }

    fun playTrack(track: Track) {
        val flat = tracks
        if (flat.none { it.id == track.id }) return
        cancelAutoMix()
        activePlaylistPaths = null
        startQueue(flat, track.id, 0L, true)
    }

    fun playPlaylist(id: String, startTrackId: String? = null) {
        val pl = playlists.firstOrNull { it.id == id } ?: return
        val available = pl.trackPaths.mapNotNull { path -> tracks.firstOrNull { it.id == path } }
        if (available.isEmpty()) return
        cancelAutoMix()
        activePlaylistPaths = available.map { it.id }
        val anchor = startTrackId?.takeIf { a -> available.any { it.id == a } } ?: available.first().id
        startQueue(available, anchor, 0L, true)
    }

    /** Plays a specific list of songs (an album, say) starting at one of them. */
    fun playTracks(list: List<Track>, startingAt: Track) {
        val available = list.filter { candidate -> tracks.any { it.id == candidate.id } }
        if (available.isEmpty()) return
        cancelAutoMix()
        activePlaylistPaths = available.map { it.id }
        val anchor = available.firstOrNull { it.id == startingAt.id } ?: available.first()
        startQueue(available, anchor.id, 0L, true)
    }

    private fun startQueue(base: List<Track>, anchorId: String, positionMs: Long, autoPlay: Boolean) {
        val anchor = base.firstOrNull { it.id == anchorId } ?: base.firstOrNull() ?: return
        val ordered = if (shuffleOn) {
            listOf(anchor) + base.filter { it.id != anchor.id }.shuffled()
        } else base
        val idx = ordered.indexOfFirst { it.id == anchor.id }.coerceAtLeast(0)
        applyQueue(ordered, idx, positionMs, autoPlay)
    }

    private fun applyQueue(ordered: List<Track>, index: Int, positionMs: Long, autoPlay: Boolean) {
        val c = controller ?: return
        queueTracks = ordered
        currentQueueIndex = index.coerceIn(0, max(ordered.lastIndex, 0))
        c.setMediaItems(ordered.map { mediaItem(it) }, currentQueueIndex, positionMs.coerceAtLeast(0L))
        c.volume = 1f
        applyPlaybackParameters(c)
        c.prepare()
        if (autoPlay) c.play()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            tracks.firstOrNull()?.let { playTrack(it) }
            return
        }
        if (c.playbackState == Player.STATE_ENDED) {
            c.seekTo(0, 0L)
            c.play()
            return
        }
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() {
        cancelAutoMix()
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        c.seekToNextMediaItem()
    }

    fun previous() {
        cancelAutoMix()
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        if (c.currentPosition > 3000) c.seekTo(0)
        else c.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) {
        val c = controller ?: return
        cancelAutoMix()
        c.seekTo(ms.coerceAtLeast(0L))
        currentTimeMs = ms.coerceAtLeast(0L)
    }

    // MARK: - Vinyl scratching
    //
    // While the record is held, normal playback pauses and MishScratchEngine plays the song
    // at whatever speed you spin the record: faster, slower, still, or backwards.

    /** Returns false if the song couldn't be opened for scratching (nothing changes then). */
    fun beginScratch(): Boolean {
        val c = controller ?: return false
        val track = currentTrack ?: return false
        if (isScratching) return true
        cancelAutoMix()

        val startMs = c.currentPosition.coerceAtLeast(0L)
        val generation = ++scratchGeneration
        scratchResumesPlayback = c.isPlaying
        c.pause()
        isPlaying = false
        isScratching = true

        val uri = Uri.parse(track.uri)
        scratchJob = viewModelScope.launch {
            val engine = MishScratchEngine()
            val ok = withContext(Dispatchers.IO) {
                runCatching { engine.begin(app, uri, startMs / 1000.0) }.getOrDefault(false)
            }
            if (!ok || generation != scratchGeneration || !isScratching) {
                withContext(Dispatchers.IO) { engine.end() }
                if (generation == scratchGeneration && isScratching) {
                    isScratching = false
                    val resume = scratchResumesPlayback
                    scratchResumesPlayback = false
                    if (resume) c.play()
                }
                return@launch
            }
            scratchEngine = engine
        }
        return true
    }

    /** Playback speed while scratching: 1 = normal, 2 = double, negative = backwards. */
    fun setScratchSpeed(speed: Double) {
        scratchEngine?.setScratchSpeed(speed)
    }

    fun endScratch() {
        if (!isScratching) return
        scratchGeneration++
        scratchJob = null

        val engine = scratchEngine
        scratchEngine = null
        isScratching = false
        val finalMs = engine?.end()?.let { (it * 1000.0).toLong() }

        val resume = scratchResumesPlayback
        scratchResumesPlayback = false

        val c = controller
        if (c != null) {
            val dur = durationMs
            val upper = if (dur > 300) dur - 300 else dur
            val target = (finalMs ?: c.currentPosition).coerceIn(0L, max(upper, 0L))
            c.seekTo(target)
            currentTimeMs = target
            if (resume) {
                c.play()
            } else {
                c.pause()
                currentTrack?.let { publishNowPlaying(it) }
            }
        }
    }

    fun toggleShuffle() {
        shuffleOn = !shuffleOn
        val c = controller ?: return
        if (c.mediaItemCount == 0 || currentTrack == null) return
        val wasPlaying = c.isPlaying
        val pos = c.currentPosition
        val base = activePlaylistPaths?.let { paths ->
            paths.mapNotNull { p -> tracks.firstOrNull { it.id == p } }
        } ?: tracks
        val anchorId = currentTrack?.id ?: return
        cancelAutoMix()
        startQueue(base, anchorId, pos, wasPlaying)
    }

    fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        controller?.repeatMode = exoRepeat(repeatMode)
    }

    fun removeFromQueue(track: Track) {
        val c = controller ?: return
        val current = queueTracks
        if (current.none { it.id == track.id }) return
        cancelAutoMix()
        val wasPlaying = c.isPlaying
        val pos = c.currentPosition
        val curId = currentTrack?.id
        val oldIdx = current.indexOfFirst { it.id == curId }
        val newList = current.filter { it.id != track.id }
        queueTracks = newList
        if (newList.isEmpty()) {
            c.clearMediaItems()
            currentTrack = null
            currentTimeMs = 0
            hasActivePlayback = false
            return
        }
        val newIdx = if (curId == track.id) {
            oldIdx.coerceIn(0, newList.lastIndex)
        } else {
            newList.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        }
        val anchor = newList[newIdx]
        val startPos = if (anchor.id == curId) pos else 0L
        applyQueue(newList, newIdx, startPos, wasPlaying)
    }

    // MARK: - Library scanning

    private fun logLib(msg: String) {
        Log.i("MishLibrary", msg)
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val text = synchronized(diagLines) {
            diagLines.add("$ts $msg")
            while (diagLines.size > 12) diagLines.removeAt(0)
            runCatching { diagFile.writeText(diagLines.joinToString("\n")) }
            diagLines.joinToString("\n")
        }
        viewModelScope.launch(Dispatchers.Main) { libraryLog = text }
    }

    private fun loadLibraryState() {
        runCatching {
            if (diagFile.exists()) diagLines.addAll(diagFile.readLines().filter { it.isNotBlank() }.takeLast(10))
        }
        libraryLog = diagLines.joinToString("\n")
        var saved = prefs.getString("roots", "") ?: ""
        if (saved.isBlank()) {
            // Backup copy in case the preferences file did not keep the folder list.
            saved = runCatching { rootsBackupFile.takeIf { it.exists() }?.readText() ?: "" }.getOrDefault("")
            if (saved.isNotBlank()) logLib("Restored folder list from backup file")
        }
        roots = saved.split("\n").filter { it.isNotBlank() }
        removedIds = (prefs.getString("removed", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableSet()
        retakeMissingPermissions()
        updateFolderPermissionState()
        loadCachedLibrary()
        logLib("Start v${BuildConfig.VERSION_NAME}: folders=${roots.size}, access=${hasDurableAccess}, cached=${tracks.size}")
        dev.mish.player.CrashLog.firstLine(app)?.let { logLib("Last crash: $it") }
        libraryStatus = when {
            roots.isEmpty() -> "No music folder picked"
            tracks.isNotEmpty() -> "${tracks.size} saved song(s), ${roots.size} folder(s)"
            else -> "${roots.size} folder(s) saved, no songs loaded"
        }
    }

    /** Tries to re-take durable access for any saved folder that lost it, then logs the result. */
    private fun retakeMissingPermissions() {
        val resolver = app.contentResolver
        for (rootStr in roots) {
            if (hasPersistedAccess(rootStr)) continue
            val uri = runCatching { Uri.parse(rootStr) }.getOrNull() ?: continue
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            logLib("Retake folder access: ok=${hasPersistedAccess(rootStr)}")
        }
    }

    private fun hasPersistedAccess(rootStr: String): Boolean {
        val uri = runCatching { Uri.parse(rootStr) }.getOrNull() ?: return false
        return app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }

    private fun updateFolderPermissionState() {
        needsFolderPermission = roots.any { !hasPersistedAccess(it) }
    }

    // The scanned library is saved as JSON so songs appear right away on the next launch,
    // even if the storage provider is slow to wake up or access has to be given again.
    private val libraryIndexFile: File
        get() = File(app.filesDir, "library.json")

    private fun writeLibraryIndex(list: List<Track>) {
        runCatching {
            val arr = JSONArray()
            for (t in list) {
                arr.put(JSONObject().apply {
                    put("id", t.id)
                    put("uri", t.uri)
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("durationMs", t.durationMs)
                    put("artworkUri", t.artworkUri ?: JSONObject.NULL)
                })
            }
            libraryIndexFile.writeText(arr.toString())
        }
    }

    private fun persistLibrary() {
        val snapshot = tracks
        viewModelScope.launch(Dispatchers.IO) { writeLibraryIndex(snapshot) }
    }

    private fun loadCachedLibrary(): Boolean {
        if (tracks.isNotEmpty()) return true
        val loaded = runCatching {
            if (!libraryIndexFile.exists()) return@runCatching emptyList<Track>()
            val arr = JSONArray(libraryIndexFile.readText())
            val list = mutableListOf<Track>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank() || id in removedIds) continue
                val artUri = if (o.isNull("artworkUri")) null else o.optString("artworkUri").takeIf { it.isNotBlank() }
                val art = artUri?.let { u ->
                    runCatching { Uri.parse(u).path?.let { path -> BitmapFactory.decodeFile(path) } }.getOrNull()
                }
                list += Track(
                    id = id,
                    uri = o.optString("uri", id),
                    title = o.optString("title").ifBlank { "Unknown Track" },
                    artist = o.optString("artist").ifBlank { "Unknown Artist" },
                    album = o.optString("album").ifBlank { "Unknown Album" },
                    durationMs = o.optLong("durationMs", 0L),
                    artwork = art,
                    artworkUri = artUri,
                )
            }
            list
        }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) {
            tracks = loaded
            logLib("Restored ${loaded.size} song(s) from saved library")
            return true
        }
        return false
    }

    // commit() instead of apply() so the folder list is on disk before the app can be swiped away.
    private fun saveRoots() {
        val data = roots.joinToString("\n")
        val ok = prefs.edit().putString("roots", data).commit()
        runCatching { rootsBackupFile.writeText(data) }
        if (!ok) logLib("Could not save music folders")
    }

    private fun saveRemoved() = prefs.edit().putString("removed", removedIds.joinToString("\n")).apply()

    /** Takes a durable URI permission for a picked folder or file. Returns true if it stuck. */
    private fun persistPermission(uri: Uri, flags: Int): Boolean {
        val resolver = app.contentResolver
        val modes = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val primary = if (modes == 0) Intent.FLAG_GRANT_READ_URI_PERMISSION else modes
        val first = runCatching { resolver.takePersistableUriPermission(uri, primary) }
        fun held() = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        if (first.isSuccess && held()) return true
        if (primary != Intent.FLAG_GRANT_READ_URI_PERMISSION) {
            val fallback = runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            if (fallback.isSuccess && held()) return true
        }
        logLib("Could not persist access to $uri")
        return false
    }

    fun addFolder(uri: Uri, persistFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION) {
        val stuck = persistPermission(uri, persistFlags)
        val key = uri.toString()
        if (key !in roots) {
            roots = roots + key
            saveRoots()
        }
        updateFolderPermissionState()
        logLib("Picked folder: access=${hasPersistedAccess(key)}")
        emptyRescanRetries = 0
        rescan()
    }

    fun addFiles(uris: List<Uri>, persistFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION) {
        var changed = false
        var allStuck = true
        for (uri in uris) {
            if (!persistPermission(uri, persistFlags)) allStuck = false
            val key = uri.toString()
            if (key !in roots) {
                roots = roots + key
                changed = true
            }
        }
        updateFolderPermissionState()
        if (!allStuck) logLib("Some picked files did not get durable access")
        if (changed) {
            saveRoots()
            emptyRescanRetries = 0
            rescan()
        }
    }

    fun removeFromLibrary(track: Track) {
        removedIds.add(track.id)
        saveRemoved()
        if (currentTrack?.id == track.id) {
            cancelAutoMix()
            controller?.let {
                it.pause()
                it.clearMediaItems()
            }
            queueTracks = emptyList()
            currentTrack = null
            currentTimeMs = 0L
            isPlaying = false
            hasActivePlayback = false
            durationMs = 0L
        } else if (queueTracks.any { it.id == track.id }) {
            removeFromQueue(track)
        }
        tracks = tracks.filterNot { it.id == track.id }
        persistLibrary()
        rescan()
    }

    private data class RootScan(val files: List<Pair<Uri, Uri?>>, val readable: Boolean)

    private fun rescan() {
        scanJob?.cancel()
        // Read the folder list on the calling thread. Compose state written during composition
        // is private to that snapshot and not visible to a background thread until it is applied.
        val savedRoots = roots.toList()
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            var scan = scanRoots(savedRoots)
            var attempt = 1
            while (savedRoots.isNotEmpty() && scan.files.isEmpty() && attempt < 6) {
                // Storage providers can take a moment to wake up after a cold start. Retry with backoff.
                delay(500L * attempt)
                scan = scanRoots(savedRoots)
                attempt++
            }
            val downloadFiles = downloadedPairs()
            val base = (scan.files + downloadFiles)
                .distinctBy { it.first.toString() }
                .filter { it.first.toString() !in removedIds }
                .sortedBy { it.first.toString().lowercase() }
            val initial = base.map { (uri, _) ->
                Track(
                    id = uri.toString(),
                    uri = uri.toString(),
                    title = displayNameFor(uri),
                )
            }
            if (initial.isNotEmpty()) writeLibraryIndex(initial)
            logLib("Scan: folders=${savedRoots.size}, readable=${scan.readable}, songs=${initial.size}, downloads=${downloadFiles.size}, tries=$attempt")
            withContext(Dispatchers.Main) {
                if (savedRoots.isEmpty()) {
                    if (roots.isNotEmpty()) {
                        // Folder list changed while we were scanning; scan again with the real list.
                        rescan()
                        return@withContext
                    }
                    if (initial.isNotEmpty()) {
                        tracks = initial
                        needsFolderPermission = false
                        libraryStatus = "Found ${initial.size} downloaded song(s)"
                        persistLibrary()
                        loadMetadata(base)
                        return@withContext
                    }
                    tracks = emptyList()
                    currentTrack = null
                    queueTracks = emptyList()
                    needsFolderPermission = false
                    libraryStatus = "No music folder picked"
                    persistLibrary()
                    return@withContext
                }
                if (initial.isNotEmpty()) {
                    emptyRescanRetries = 0
                    tracks = initial
                    needsFolderPermission = savedRoots.any { !hasPersistedAccess(it) }
                    libraryStatus = "Found ${initial.size} song(s) in ${savedRoots.size} folder(s)"
                    persistLibrary()
                    loadMetadata(base)
                    return@withContext
                }
                // Never wipe the saved library on its own. If the scan came back empty,
                // keep the saved song list and say what happened.
                val hadSaved = loadCachedLibrary()
                if (!scan.readable) {
                    needsFolderPermission = true
                    libraryStatus = if (hadSaved) {
                        "Folder could not be opened. Showing ${tracks.size} saved song(s)"
                    } else {
                        "Folder could not be opened"
                    }
                } else {
                    needsFolderPermission = savedRoots.any { !hasPersistedAccess(it) }
                    libraryStatus = if (hadSaved) {
                        "Folder opened but no songs showed up. Keeping ${tracks.size} saved song(s)"
                    } else {
                        "Folder opened but no songs found"
                    }
                    if (!hadSaved) {
                        tracks = emptyList()
                        currentTrack = null
                        queueTracks = emptyList()
                    }
                }
                logLib("Empty scan: readable=${scan.readable}, saved=${tracks.size}, access=${!needsFolderPermission}")
                // Try again in the background in case the phone's storage was just slow to start.
                if (emptyRescanRetries < 3) {
                    emptyRescanRetries++
                    val waitMs = 4000L * emptyRescanRetries
                    viewModelScope.launch {
                        delay(waitMs)
                        rescan()
                    }
                }
            }
        }
    }

    private fun scanRoots(source: List<String>): RootScan {
        val found = mutableListOf<Pair<Uri, Uri?>>()
        val seen = mutableSetOf<String>()
        var readable = source.isEmpty()
        for (rootStr in source) {
            val rootUri = runCatching { Uri.parse(rootStr) }.getOrNull() ?: continue
            val files = runCatching { collectAudioFiles(rootUri) }.getOrElse { error ->
                Log.w("MishLibrary", "Could not read folder $rootUri", error)
                null
            }
            if (files != null) {
                readable = true
                for (pair in files) {
                    if (seen.add(pair.first.toString())) found += pair
                }
            }
        }
        return RootScan(found, readable)
    }

    /** Lists every audio file under [rootUri]. Throws if the folder cannot be opened. */
    private fun collectAudioFiles(rootUri: Uri): List<Pair<Uri, Uri?>> {
        val resolver = app.contentResolver
        val mime = runCatching { resolver.getType(rootUri) }.getOrNull()
        val segment = rootUri.lastPathSegment ?: ""
        val ext = segment.substringAfterLast('.', "").lowercase()
        if (mime?.startsWith("audio/") == true || ext in AUDIO_EXTS) return listOf(rootUri to null)

        val isTree = runCatching { DocumentsContract.isTreeUri(rootUri) }.getOrDefault(false)
        if (!isTree) {
            // A single picked file.
            return if (mime?.startsWith("audio/") == true) listOf(rootUri to null) else emptyList()
        }

        val out = mutableListOf<Pair<Uri, Uri?>>()
        val visited = mutableSetOf<String>()
        fun walk(parentDocId: String, depth: Int) {
            if (depth > 24 || !visited.add(parentDocId)) return
            val children = queryTreeChildren(rootUri, parentDocId)
            val cover = children.firstOrNull { (_, name, childMime) ->
                childMime.startsWith("image/") && name.substringBeforeLast('.', "").lowercase() in COVER_NAMES
            }?.let { (docId, _, _) -> DocumentsContract.buildDocumentUriUsingTree(rootUri, docId) }
            for ((docId, name, childMime) in children) {
                if (childMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walk(docId, depth + 1)
                } else {
                    val e = name.substringAfterLast('.', "").lowercase()
                    if (e in AUDIO_EXTS || childMime.startsWith("audio/")) {
                        out += DocumentsContract.buildDocumentUriUsingTree(rootUri, docId) to cover
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(rootUri), 0)
        return out
    }

    /** Queries one folder level directly, so a failed listing throws instead of looking empty. */
    private fun queryTreeChildren(treeUri: Uri, parentDocId: String): List<Triple<String, String, String>> {
        val resolver = app.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val rows = mutableListOf<Triple<String, String, String>>()
        val cursor = resolver.query(childrenUri, projection, null, null, null)
            ?: throw IllegalStateException("Storage provider returned no listing for $parentDocId")
        cursor.use {
            while (it.moveToNext()) {
                val docId = it.getString(0) ?: continue
                rows += Triple(docId, it.getString(1) ?: "", it.getString(2) ?: "")
            }
        }
        return rows
    }

    private fun displayNameFor(uri: Uri): String {
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        val raw = name ?: Uri.decode(uri.lastPathSegment ?: "").substringAfterLast('/')
        return raw.substringBeforeLast('.').ifBlank { "Unknown Track" }
    }

    private fun loadMetadata(files: List<Pair<Uri, Uri?>>) {
        metadataJob?.cancel()
        metadataJob = viewModelScope.launch(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            val downloadMeta = readDownloadIndex()
            val batch = mutableListOf<Track>()
            for ((uri, coverUri) in files) {
                if (!isActive) break
                val id = uri.toString()
                val saved = downloadMeta[id]
                var title: String? = saved?.title
                var artist: String? = saved?.artist
                var album: String? = saved?.album
                var dur = saved?.durationMs ?: 0L
                var art: Bitmap? = saved?.artworkUri?.let { u ->
                    runCatching { Uri.parse(u).path?.let { path -> BitmapFactory.decodeFile(path) } }.getOrNull()
                }
                var artUri: String? = saved?.artworkUri
                if (saved == null) {
                    try {
                        retriever.setDataSource(app, uri)
                        title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
                        artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                        album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
                        dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        val embedded = retriever.embeddedPicture
                        if (embedded != null) art = decodeScaled(embedded)
                    } catch (_: Throwable) {
                        // unreadable file: fall back to the file name
                    }
                }
                if (art == null && coverUri != null) {
                    art = runCatching {
                        app.contentResolver.openInputStream(coverUri)?.use { stream -> decodeScaled(stream.readBytes()) }
                    }.getOrNull()
                }
                if (art != null) artUri = saveArtworkFile(id, art)

                batch += Track(
                    id = id,
                    uri = id,
                    title = title ?: displayNameFor(uri),
                    artist = artist ?: "Unknown Artist",
                    album = album ?: "Unknown Album",
                    durationMs = dur,
                    artwork = art,
                    artworkUri = artUri,
                )
                if (batch.size >= 20) {
                    val toApply = batch.toList()
                    batch.clear()
                    withContext(Dispatchers.Main) { applyMetadata(toApply) }
                }
            }
            runCatching { retriever.release() }
            if (batch.isNotEmpty()) {
                val toApply = batch.toList()
                batch.clear()
                withContext(Dispatchers.Main) { applyMetadata(toApply) }
            }
        }
    }

    private fun applyMetadata(batch: List<Track>) {
        if (batch.isEmpty()) return
        val byId = batch.associateBy { it.id }
        tracks = tracks.map { byId[it.id] ?: it }
        queueTracks = queueTracks.map { byId[it.id] ?: it }
        val cur = currentTrack
        if (cur != null) {
            val updated = byId[cur.id]
            if (updated != null && (updated.title != cur.title || updated.artist != cur.artist || updated.artwork != cur.artwork)) {
                currentTrack = updated
                if (isPlaying) {
                    publishNowPlaying(updated)
                    viewModelScope.launch { lyrics.load(updated.artist, updated.title) }
                }
            }
        }
        persistLibrary()
    }

    private fun decodeScaled(data: ByteArray, maxDim: Int = 320): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / sample > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
        val lm = max(bmp.width, bmp.height)
        return if (lm > maxDim) {
            Bitmap.createScaledBitmap(bmp, max(bmp.width * maxDim / lm, 1), max(bmp.height * maxDim / lm, 1), true)
        } else bmp
    }

    private fun saveArtworkFile(trackId: String, bitmap: Bitmap): String? {
        return runCatching {
            val dir = File(app.filesDir, "artwork").apply { mkdirs() }
            val file = File(dir, md5(trackId) + ".jpg")
            if (!file.exists()) {
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // MARK: - Playlists

    private fun restorePlaylists() {
        val raw = prefs.getString("playlists", null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<MishPlaylist>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val paths = mutableListOf<String>()
                val pArr = o.optJSONArray("trackPaths") ?: JSONArray()
                for (j in 0 until pArr.length()) paths += pArr.getString(j)
                list += MishPlaylist(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    trackPaths = paths,
                    coverFilename = if (o.isNull("coverFilename")) null else o.optString("coverFilename"),
                )
            }
            playlists = list
        }
    }

    private fun savePlaylists() {
        val arr = JSONArray()
        for (p in playlists) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("trackPaths", JSONArray(p.trackPaths))
                put("coverFilename", p.coverFilename ?: JSONObject.NULL)
            })
        }
        prefs.edit().putString("playlists", arr.toString()).apply()
    }

    private val coverDir: File
        get() = File(app.filesDir, "covers").apply { mkdirs() }

    private fun saveCover(bytes: ByteArray): String? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val side = minOf(bmp.width, bmp.height)
        if (side <= 0) return null
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val scaled = if (side > 900) Bitmap.createScaledBitmap(square, 900, 900, true) else square
        val name = UUID.randomUUID().toString() + ".jpg"
        return runCatching {
            File(coverDir, name).outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            name
        }.getOrNull()
    }

    fun playlistCover(playlist: MishPlaylist): Bitmap? {
        val name = playlist.coverFilename ?: return null
        coverCache[name]?.let { return it }
        val file = File(coverDir, name)
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.path) ?: return null
        coverCache[name] = bmp
        return bmp
    }

    fun tracksIn(playlist: MishPlaylist): List<Track> =
        playlist.trackPaths.mapNotNull { path -> tracks.firstOrNull { it.id == path } }

    fun createPlaylist(name: String, coverBytes: ByteArray? = null): String? {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return null
        val playlist = MishPlaylist(
            name = cleaned,
            coverFilename = coverBytes?.let { saveCover(it) },
        )
        playlists = playlists + playlist
        savePlaylists()
        return playlist.id
    }

    fun renamePlaylist(id: String, name: String) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        playlists = playlists.map { if (it.id == id) it.copy(name = cleaned) else it }
        savePlaylists()
    }

    fun deletePlaylist(id: String) {
        val victim = playlists.firstOrNull { it.id == id }
        victim?.coverFilename?.let { name ->
            coverCache.remove(name)
            File(coverDir, name).delete()
        }
        playlists = playlists.filterNot { it.id == id }
        savePlaylists()
    }

    fun addToPlaylist(id: String, track: Track) {
        playlists = playlists.map { p ->
            if (p.id == id && track.id !in p.trackPaths) {
                p.copy(trackPaths = (p.trackPaths + track.id).toMutableList())
            } else p
        }
        savePlaylists()
    }

    fun removeFromPlaylist(id: String, index: Int) {
        playlists = playlists.map { p ->
            if (p.id == id && index in p.trackPaths.indices) {
                val next = p.trackPaths.toMutableList().also { it.removeAt(index) }
                p.copy(trackPaths = next)
            } else p
        }
        savePlaylists()
    }

    fun setPlaylistTracks(id: String, ordered: List<Track>) {
        playlists = playlists.map { p ->
            if (p.id == id) p.copy(trackPaths = ordered.map { it.id }.toMutableList()) else p
        }
        savePlaylists()
    }

    fun setPlaylistCover(id: String, bytes: ByteArray) {
        val current = playlists.firstOrNull { it.id == id } ?: return
        val newName = saveCover(bytes) ?: return
        current.coverFilename?.let { old ->
            coverCache.remove(old)
            File(coverDir, old).delete()
        }
        playlists = playlists.map { if (it.id == id) it.copy(coverFilename = newName) else it }
        savePlaylists()
    }

    fun clearPlaylistCover(id: String) {
        val current = playlists.firstOrNull { it.id == id } ?: return
        current.coverFilename?.let { old ->
            coverCache.remove(old)
            File(coverDir, old).delete()
        }
        playlists = playlists.map { if (it.id == id) it.copy(coverFilename = null) else it }
        savePlaylists()
    }

    // MARK: - Downloads (YouTube / SoundCloud)

    /** Adds a download for a YouTube or SoundCloud link. Returns false when the text has no link. */
    fun enqueueDownload(raw: String): Boolean {
        val link = AudioDownloader.extractLink(raw) ?: return false
        val id = UUID.randomUUID().toString()
        downloads = downloads + DownloadItem(id = id, link = link, state = DownloadState.WAITING)
        viewModelScope.launch {
            downloadMutex.withLock { runDownload(id, link) }
        }
        return true
    }

    fun dismissDownload(id: String) {
        downloads = downloads.filterNot {
            it.id == id && (it.state == DownloadState.DONE || it.state == DownloadState.FAILED)
        }
    }

    fun clearFinishedDownloads() {
        downloads = downloads.filterNot {
            it.state == DownloadState.DONE || it.state == DownloadState.FAILED
        }
    }

    private fun updateDownload(id: String, change: (DownloadItem) -> DownloadItem) {
        downloads = downloads.map { if (it.id == id) change(it) else it }
    }

    private fun failDownload(id: String, message: String) {
        updateDownload(id) {
            it.copy(state = DownloadState.FAILED, error = message, progress = 0f)
        }
    }

    private suspend fun runDownload(id: String, link: String) {
        updateDownload(id) { it.copy(state = DownloadState.RESOLVING, error = null) }
        val resolved = try {
            AudioDownloader.resolve(link)
        } catch (e: Exception) {
            failDownload(id, e.message ?: "Could not resolve that link.")
            return
        }
        updateDownload(id) {
            it.copy(
                state = DownloadState.DOWNLOADING,
                title = resolved.title,
                artist = resolved.artist,
                progress = 0f,
            )
        }
        val temp = File(downloadsDir, "tmp-${id}.${resolved.extension}")
        try {
            AudioDownloader.downloadToFile(resolved, temp) { value ->
                viewModelScope.launch(Dispatchers.Main) {
                    updateDownload(id) {
                        if (it.state == DownloadState.DOWNLOADING) it.copy(progress = value.coerceIn(0f, 1f))
                        else it
                    }
                }
            }
        } catch (e: Exception) {
            temp.delete()
            failDownload(id, e.message ?: "The download failed.")
            return
        }
        try {
            val cleanBase = sanitizeFileName("${resolved.artist} - ${resolved.title}")
                .ifEmpty { "mish-download" }
            var target = File(downloadsDir, "$cleanBase.${resolved.extension}")
            var n = 2
            while (target.exists()) {
                target = File(downloadsDir, "$cleanBase ($n).${resolved.extension}")
                n++
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            val trackId = Uri.fromFile(target).toString()
            var artUri: String? = null
            resolved.artworkUrl?.let { artUrl ->
                val bytes = withContext(Dispatchers.IO) {
                    AudioDownloader.fetchBytes(artUrl) ?: if (artUrl.contains("-t500x500")) {
                        AudioDownloader.fetchBytes(artUrl.replace("-t500x500", "-large"))
                    } else null
                }
                val bitmap = bytes?.let { decodeScaled(it) }
                if (bitmap != null) artUri = saveArtworkFile(trackId, bitmap)
            }
            synchronized(downloadIndexLock) {
                val map = readDownloadIndex().toMutableMap()
                map[trackId] = DownloadMeta(
                    title = resolved.title,
                    artist = resolved.artist,
                    album = resolved.album,
                    durationMs = resolved.durationMs,
                    artworkUri = artUri,
                )
                writeDownloadIndex(map)
            }
            updateDownload(id) {
                it.copy(state = DownloadState.DONE, progress = 1f, title = resolved.title, artist = resolved.artist)
            }
            withContext(Dispatchers.Main) {
                libraryStatus = "Downloaded ${resolved.title}"
                rescan()
            }
        } catch (e: Exception) {
            temp.delete()
            failDownload(id, e.message ?: "Could not save the download.")
        }
    }

    private fun sanitizeFileName(raw: String): String {
        return raw
            .replace(Regex("[\\\\/:*?\"<>|\u0000-\u001F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(80)
            .trim()
    }

    private data class DownloadMeta(
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val artworkUri: String?,
    )

    private val downloadsDir: File
        get() = File(app.filesDir, "downloads").apply { mkdirs() }

    private val downloadsIndexFile: File
        get() = File(app.filesDir, "downloads.json")

    private fun readDownloadIndex(): Map<String, DownloadMeta> {
        val map = LinkedHashMap<String, DownloadMeta>()
        runCatching {
            if (!downloadsIndexFile.exists()) return@runCatching
            val arr = JSONArray(downloadsIndexFile.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                map[id] = DownloadMeta(
                    title = o.optString("title").ifBlank { "Unknown Track" },
                    artist = o.optString("artist").ifBlank { "Unknown Artist" },
                    album = o.optString("album").ifBlank { "Unknown Album" },
                    durationMs = o.optLong("durationMs", 0L),
                    artworkUri = if (o.isNull("artworkUri")) null else o.optString("artworkUri").takeIf { it.isNotBlank() },
                )
            }
        }
        return map
    }

    private fun writeDownloadIndex(map: Map<String, DownloadMeta>) {
        runCatching {
            val arr = JSONArray()
            for ((id, meta) in map) {
                arr.put(JSONObject().apply {
                    put("id", id)
                    put("title", meta.title)
                    put("artist", meta.artist)
                    put("album", meta.album)
                    put("durationMs", meta.durationMs)
                    put("artworkUri", meta.artworkUri ?: JSONObject.NULL)
                })
            }
            downloadsIndexFile.writeText(arr.toString())
        }
    }

    /** Audio files saved by the downloader, shown in the library even without a music folder. */
    private fun downloadedPairs(): List<Pair<Uri, Uri?>> {
        val files = downloadsDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in AUDIO_EXTS && !it.name.startsWith("tmp-") }
            ?: return emptyList()
        val meta = readDownloadIndex()
        return files.map { file ->
            val uri = Uri.fromFile(file)
            val art = meta[uri.toString()]?.artworkUri?.let { Uri.parse(it) }
            uri to art
        }
    }

    // MARK: - Discord Rich Presence

    fun toggleDiscord() {
        if (discordEnabled) {
            discordEnabled = false
            prefs.edit().putBoolean("discordEnabled", false).apply()
            discordJob?.cancel()
            DiscordBridge.signOut(app)
            discordReady = false
            discordLastStartMs = 0L
            discordArtTrackId = null
            discordArtUrl = null
        } else {
            discordEnabled = true
            prefs.edit().putBoolean("discordEnabled", true).apply()
            DiscordBridge.start(app)
            discordReady = DiscordBridge.isReady
            updateDiscordPresence()
        }
    }

    private fun discordTick() {
        DiscordBridge.tick()
        val ready = DiscordBridge.isReady
        if (ready != discordReady) {
            discordReady = ready
            if (ready) updateDiscordPresence()
        }
        // If the song was scrubbed, re-sync the presence timer.
        if (ready && isPlaying && discordLastStartMs > 0 && System.currentTimeMillis() - discordLastSentAt > 5000) {
            val expected = (System.currentTimeMillis() - discordLastStartMs) / 1000.0
            if (kotlin.math.abs(expected - currentTimeMs / 1000.0) > 2) updateDiscordPresence()
        }
    }

    private fun updateDiscordPresence() {
        discordJob?.cancel()
        if (!discordEnabled || !discordReady) return
        val track = currentTrack
        if (track == null || !isPlaying) {
            DiscordBridge.clear()
            discordLastStartMs = 0L
            return
        }
        val haveArt = discordArtTrackId == track.id
        val knownArt = if (haveArt) discordArtUrl else null
        // Send right away so Discord shows the song even while the cover uploads.
        sendDiscordPresence(track, knownArt)
        if (haveArt) return
        discordJob = viewModelScope.launch {
            // Let duration/currentTime settle and swallow bursts of updates.
            delay(400)
            val art = withContext(Dispatchers.IO) {
                DiscordArtworkCache.url(app, track.artist, track.album, track.title, track.artwork)
            }
            if (DiscordArtworkCache.lastDetail.isNotEmpty()) {
                DiscordBridge.note("Art: ${DiscordArtworkCache.lastDetail}")
            }
            if (currentTrack?.id == track.id) {
                discordArtTrackId = track.id
                discordArtUrl = art
            }
            if (!discordEnabled || !discordReady || !isPlaying) return@launch
            if (currentTrack?.id != track.id) return@launch
            sendDiscordPresence(track, art)
        }
    }

    private fun sendDiscordPresence(track: Track, art: String?) {
        val dur = durationMs
        if (dur <= 0) return
        val nowMs = System.currentTimeMillis()
        val startMs = nowMs - currentTimeMs.coerceAtLeast(0L)
        val endMs = startMs + dur
        DiscordBridge.nowPlaying(app, track.title, track.artist, track.album, art, startMs, endMs)
        discordLastStartMs = startMs
        discordLastSentAt = nowMs
        discordLastDurationMs = dur
    }

    // MARK: - Last.fm

    private fun resetScrobble() {
        listenedMs = 0L
        lastListenTick = SystemClock.elapsedRealtime()
        playStartedAtSec = System.currentTimeMillis() / 1000
        didScrobble = false
    }

    private fun scrobbleTick() {
        val now = SystemClock.elapsedRealtime()
        val delta = (now - lastListenTick).coerceIn(0L, 1000L)
        lastListenTick = now
        if (!isPlaying) return
        listenedMs += delta
        val track = currentTrack ?: return
        val dur = durationMs
        if (!didScrobble && dur > 30_000 && listenedMs >= minOf(dur / 2, 240_000L) && LastFm.isRealArtist(track.artist)) {
            didScrobble = true
            viewModelScope.launch {
                LastFm.addScrobble(
                    LastFMScrobble(
                        artist = track.artist,
                        title = track.title,
                        album = if (track.album == "Unknown Album") "" else track.album,
                        duration = (dur / 1000).toInt(),
                        timestamp = playStartedAtSec.toInt(),
                    )
                )
            }
        }
    }

    private fun publishNowPlaying(track: Track) {
        val dur = durationMs / 1000.0
        viewModelScope.launch {
            LastFm.updateNowPlaying(track.title, track.artist, track.album, dur)
        }
    }

    // MARK: - AutoMix

    private fun cancelAutoMix() {
        autoMixJob?.cancel()
        autoMixJob = null
        autoMixActive = false
        autoMixArmedId = null
        controller?.let { c ->
            c.volume = 1f
            applyPlaybackParameters(c)
        }
    }

    private fun autoMixTick(c: MediaController) {
        if (!settings.autoMixEnabled || !isPlaying || isScratching || autoMixActive || repeatMode == RepeatMode.ONE) return
        val track = currentTrack ?: return
        val next = upNext.firstOrNull() ?: return
        if (next.id == track.id) return
        val dur = durationMs
        if (dur <= 0) return
        if (currentTimeMs > 2000) {
            autoMix.prefetch(app, track.id)
            autoMix.prefetch(app, next.id)
        }
        if (autoMixArmedId == track.id) return
        val a = autoMix.profile(track.id) ?: return
        val b = autoMix.profile(next.id) ?: return
        val plan = AutoMixRouter.plan(a, b, settings.autoMixStyle)
        val remaining = dur - currentTimeMs
        if (dur <= plan.leadMs + 8000 || remaining > plan.leadMs || remaining <= 400) return
        autoMixArmedId = track.id
        autoMixActive = true
        autoMixJob = viewModelScope.launch { runTransition(plan.style, remaining, c) }
    }

    private suspend fun runTransition(style: TransitionStyle, remainingMs: Long, c: MediaController) {
        try {
            when (style) {
                TransitionStyle.TAPE_STOP -> {
                    val total = 1000L
                    var t = 0L
                    while (t < total) {
                        val frac = t.toFloat() / total
                        val speed = (playbackSpeed * (1f - 0.9f * frac)).coerceAtLeast(0.1f)
                        runCatching { c.playbackParameters = PlaybackParameters(speed, pitchFactor()) }
                        delay(30)
                        t += 30
                    }
                    c.volume = 0f
                    c.seekToNextMediaItem()
                    runCatching { c.playbackParameters = fxPlaybackParameters() }
                    delay(40)
                    c.volume = 1f
                }
                else -> {
                    val fadeMs = (remainingMs - 300).coerceAtLeast(300)
                    val steps = (fadeMs / 40).coerceAtLeast(1)
                    val stepMs = fadeMs / steps
                    for (i in 1..steps) {
                        c.volume = (1f - i / steps.toFloat()).coerceIn(0f, 1f)
                        delay(stepMs)
                    }
                    c.seekToNextMediaItem()
                    delay(30)
                    for (i in 0..8) {
                        c.volume = i / 8f
                        delay(35)
                    }
                    c.volume = 1f
                }
            }
        } finally {
            autoMixActive = false
            applyPlaybackParameters(c)
            c.volume = 1f
        }
    }

    override fun onCleared() {
        scratchEngine?.end()
        scratchEngine = null
        spectrumTap.release()
        super.onCleared()
    }

    companion object {
        private const val MishSpectrumAnalyzerBandCount = 512
        private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "wav", "aif", "aiff", "caf", "flac", "ogg", "opus", "alac")
        private val COVER_NAMES = setOf("cover", "folder", "album", "albumart", "front", "artwork")
    }
}
