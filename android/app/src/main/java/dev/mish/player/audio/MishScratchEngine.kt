package dev.mish.player.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import java.util.Arrays
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Plays the current song at any speed, forwards or backwards, for vinyl scratching.
 * Port of the iOS MishScratchEngine.
 *
 * It decodes a ~60 second window of the song around the playhead into memory, then a
 * custom audio source reads through it at a speed you set: 1 is normal, 2 is double
 * (higher pitch), negative plays backwards, 0 is silence. The speed eases toward whatever
 * you set and falls back to 0 if you stop updating it, like a hand holding the record still.
 */
class MishScratchEngine {
    private val state = ScratchState()
    private val loading = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private var loader = Executors.newSingleThreadExecutor()
    private var renderThread: Thread? = null
    private var audioTrack: AudioTrack? = null
    private var appContext: Context? = null
    private var trackUri: Uri? = null

    /** Starts scratch playback at [atSeconds]. Returns false if the song could not be opened. */
    fun begin(context: Context, uri: Uri, atSeconds: Double): Boolean {
        val ctx = context.applicationContext
        val decoded = decodeWindow(ctx, uri, atSeconds) ?: return false
        appContext = ctx
        trackUri = uri

        state.configure(
            sampleRate = decoded.sampleRate.toDouble(),
            channels = decoded.channels,
            totalFrames = decoded.totalFrames,
            startSeconds = atSeconds,
        )
        state.install(
            pcm = decoded.pcm,
            channels = decoded.channels,
            frames = decoded.frames,
            start = decoded.windowStartFrame,
            fallbackAbsolute = atSeconds * decoded.sampleRate,
            sampleRate = decoded.sampleRate.toDouble(),
            totalFrames = decoded.totalFrames,
        )

        val mask = if (decoded.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(decoded.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val bufferBytes = max(minBuf, 1024 * decoded.channels * 2)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(decoded.sampleRate)
                        .setChannelMask(mask)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        }.getOrNull() ?: return false

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return false
        }

        audioTrack = track
        runCatching { track.play() }
        running.set(true)
        val thread = Thread({ renderLoop(track, decoded.channels) }, "mish-scratch")
        thread.isDaemon = true
        renderThread = thread
        thread.start()
        return true
    }

    /** Playback speed in "song seconds per real second". Negative = backwards. */
    fun setScratchSpeed(speed: Double) {
        state.setTarget(speed)
    }

    /** Where the playhead is in the song, in seconds. */
    val currentSeconds: Double
        get() = state.currentSeconds

    /** Stops everything and returns where the playhead ended up, in seconds. */
    fun end(): Double {
        val seconds = state.currentSeconds
        running.set(false)
        val thread = renderThread
        renderThread = null
        if (thread != null) runCatching { thread.join(400) }
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
        runCatching { loader.shutdownNow() }
        state.clear()
        return seconds
    }

    // MARK: Audio thread

    private fun renderLoop(track: AudioTrack, channels: Int) {
        val chunkFrames = 512
        val out = ShortArray(chunkFrames * channels)
        while (running.get()) {
            if (state.needsRecenter() && loading.compareAndSet(false, true)) {
                requestRecenter(channels)
            }
            val frames = state.render(chunkFrames, out)
            if (frames <= 0) break
            val written = track.write(out, 0, frames * channels, AudioTrack.WRITE_BLOCKING)
            if (written < 0) break
        }
    }

    /** Loads a fresh window in the background when the playhead gets near an edge. */
    private fun requestRecenter(channels: Int) {
        val center = state.currentSeconds
        val ctx = appContext
        val uri = trackUri
        if (ctx == null || uri == null) {
            loading.set(false)
            return
        }
        try {
            loader.execute {
                try {
                    val decoded = decodeWindow(ctx, uri, center)
                    if (decoded != null) {
                        state.install(
                            pcm = decoded.pcm,
                            channels = decoded.channels,
                            frames = decoded.frames,
                            start = decoded.windowStartFrame,
                            fallbackAbsolute = center * decoded.sampleRate,
                            sampleRate = decoded.sampleRate.toDouble(),
                            totalFrames = decoded.totalFrames,
                        )
                    } else {
                        Thread.sleep(500)
                    }
                } catch (_: Throwable) {
                    runCatching { Thread.sleep(500) }
                } finally {
                    loading.set(false)
                }
            }
        } catch (_: Throwable) {
            loading.set(false)
        }
    }

    // MARK: Shared state
    // Touched by the audio thread, the loader thread and the UI, so everything is behind a lock.

    private class ScratchState {
        private val lock = Any()

        private var pcm: ShortArray = ShortArray(0)
        private var channels: Int = 2
        private var sampleRate: Double = 44100.0
        private var totalFrames: Double = 0.0

        /** Frames from the start of the loaded window. */
        private var position: Double = 0.0
        /** Frames of the whole song where the window begins. */
        private var windowStart: Double = 0.0
        private var windowFrames: Int = 0

        private var velocity: Double = 0.0
        private var target: Double = 0.0
        private var framesSinceTarget: Int = 0

        private var smoothing: Double = 0.002
        private var holdFrames: Int = 3000

        fun configure(sampleRate: Double, channels: Int, totalFrames: Double, startSeconds: Double) {
            synchronized(lock) {
                this.sampleRate = sampleRate
                this.channels = channels.coerceAtLeast(1)
                this.totalFrames = totalFrames

                // Speed eases toward the target over about 12 ms; it drops to 0 if not refreshed for 80 ms.
                smoothing = 1.0 - exp(-1.0 / (0.012 * sampleRate))
                holdFrames = (sampleRate * 0.08).toInt()

                position = 0.0
                windowStart = startSeconds * sampleRate
                windowFrames = 0
                pcm = ShortArray(0)
                velocity = 0.0
                target = 0.0
                framesSinceTarget = 0
            }
        }

        fun install(
            pcm: ShortArray,
            channels: Int,
            frames: Int,
            start: Double,
            fallbackAbsolute: Double,
            sampleRate: Double,
            totalFrames: Double,
        ) {
            synchronized(lock) {
                // Keep the playhead exactly where it was in the song.
                val absolute = if (windowFrames == 0) fallbackAbsolute else windowStart + position

                this.pcm = pcm
                this.channels = channels.coerceAtLeast(1)
                this.sampleRate = sampleRate
                this.totalFrames = totalFrames
                windowStart = start
                windowFrames = frames

                val relative = absolute - start
                position = min(max(relative, 0.0), max(frames - 2, 0).toDouble())
            }
        }

        fun setTarget(speed: Double) {
            synchronized(lock) {
                target = min(max(speed, -8.0), 8.0)
                framesSinceTarget = 0
            }
        }

        val currentSeconds: Double
            get() = synchronized(lock) {
                if (sampleRate <= 0.0) 0.0 else (windowStart + position) / sampleRate
            }

        /** True when the playhead is within a few seconds of an edge that isn't the song's start or end. */
        fun needsRecenter(): Boolean {
            synchronized(lock) {
                if (windowFrames <= 0) return false
                val margin = sampleRate * 6.0
                val nearStart = position < margin && windowStart > 0.0
                val windowEnd = windowStart + windowFrames
                val nearEnd = (windowFrames - position) < margin && windowEnd < totalFrames - 1.0
                return nearStart || nearEnd
            }
        }

        fun clear() {
            synchronized(lock) {
                pcm = ShortArray(0)
                windowFrames = 0
                position = 0.0
                velocity = 0.0
                target = 0.0
            }
        }

        fun render(frames: Int, out: ShortArray): Int {
            synchronized(lock) {
                val ch = channels
                if (pcm.isEmpty() || windowFrames <= 4) {
                    Arrays.fill(out, 0, min(frames * ch, out.size), 0.toShort())
                    return frames
                }

                framesSinceTarget += frames
                if (framesSinceTarget > holdFrames) target = 0.0

                val lastIndex = windowFrames - 2
                val lastPosition = lastIndex.toDouble()
                val goal = target
                var pos = position
                var vel = velocity

                for (frame in 0 until frames) {
                    vel += (goal - vel) * smoothing
                    pos += vel

                    if (pos < 0.0) {
                        pos = 0.0
                        vel = 0.0
                    } else if (pos > lastPosition) {
                        pos = lastPosition
                        vel = 0.0
                    }

                    val index = pos.toInt().coerceIn(0, lastIndex)
                    val fraction = (pos - index).toFloat()

                    // Quiet when nearly still, so holding the record doesn't hum or click.
                    val loudness = (min(1.0, abs(vel) / 0.12) * 0.9).toFloat()

                    val frameBase = frame * ch
                    val sourceA = index * ch
                    val sourceB = (index + 1) * ch
                    for (c in 0 until ch) {
                        val a = pcm[sourceA + c].toFloat()
                        val b = pcm[sourceB + c].toFloat()
                        val sample = (a + (b - a) * fraction) * loudness
                        out[frameBase + c] = sample.toInt().coerceIn(-32768, 32767).toShort()
                    }
                }

                position = pos
                velocity = vel
                return frames
            }
        }
    }
}

// MARK: - Decoding a window

private const val WINDOW_SECONDS = 60.0

private data class DecodedWindow(
    val pcm: ShortArray,
    val frames: Int,
    val channels: Int,
    val sampleRate: Int,
    val windowStartFrame: Double,
    val totalFrames: Double,
)

private fun floatToShort(x: Float): Short =
    (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

/**
 * Decodes about [WINDOW_SECONDS] of the song around [centerSeconds] into PCM.
 * Returns null if the song can't be opened or decoded.
 */
private fun decodeWindow(context: Context, uri: Uri, centerSeconds: Double): DecodedWindow? {
    val extractor = MediaExtractor()
    val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(pfd.fileDescriptor)

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) return null

        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        extractor.selectTrack(trackIndex)

        var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else 44100
        if (sampleRate <= 0) sampleRate = 44100

        var sourceChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else 2
        if (sourceChannels < 1) sourceChannels = 1
        val outChannels = if (sourceChannels == 1) 1 else 2

        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION)
        } else 0L
        val totalFrames = if (durationUs > 0) durationUs * sampleRate / 1_000_000.0 else 0.0
        if (totalFrames > 0.0 && totalFrames < 8.0) return null

        val wanted = (sampleRate * WINDOW_SECONDS).toInt()
        var startFrame = centerSeconds * sampleRate - wanted / 2.0
        if (totalFrames > 0.0) startFrame = min(startFrame, totalFrames - 8.0)
        startFrame = max(0.0, startFrame)
        val targetFrames = if (totalFrames > 0.0) {
            min(wanted.toDouble(), totalFrames - startFrame).toInt()
        } else wanted
        if (targetFrames <= 8) return null

        val startUs = (startFrame * 1_000_000.0 / sampleRate).toLong()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        var outPcm = ShortArray(targetFrames * outChannels)
        var writtenFrames = 0

        var decodedSampleRate = sampleRate
        var decodedChannels = sourceChannels
        var pcmFloat = false

        var streamBaseFrame: Double? = null
        var decodedFrames = 0.0

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var guard = 0

        while (!outputDone && writtenFrames < targetFrames && guard < 30_000) {
            guard++
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val outFormat = codec.outputFormat
                if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    val r = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (r > 0) decodedSampleRate = r
                }
                if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    decodedChannels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                }
                if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    pcmFloat = runCatching {
                        outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }.getOrDefault(false)
                }
            } else if (outIdx >= 0) {
                if (info.size > 0) {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.LITTLE_ENDIAN)

                    val srcCh = decodedChannels
                    val bytesPerSample = if (pcmFloat) 4 else 2
                    val framesInBuf = info.size / (bytesPerSample * srcCh)

                    if (streamBaseFrame == null) {
                        streamBaseFrame = info.presentationTimeUs * decodedSampleRate / 1_000_000.0
                    }
                    val bufferStart = streamBaseFrame + decodedFrames
                    decodedFrames += framesInBuf

                    val skip = max(0, ceil(startFrame - bufferStart).toInt())
                    val room = targetFrames - writtenFrames
                    val take = min(framesInBuf - skip, room)
                    if (take > 0) {
                        if (pcmFloat) {
                            val fb = buf.asFloatBuffer()
                            for (i in 0 until take) {
                                val base = (skip + i) * srcCh
                                val dst = (writtenFrames + i) * outChannels
                                if (outChannels == 2) {
                                    val l = fb.get(base)
                                    val r = if (srcCh >= 2) fb.get(base + 1) else l
                                    outPcm[dst] = floatToShort(l)
                                    outPcm[dst + 1] = floatToShort(r)
                                } else {
                                    outPcm[dst] = floatToShort(fb.get(base))
                                }
                            }
                        } else {
                            val sb = buf.asShortBuffer()
                            for (i in 0 until take) {
                                val base = (skip + i) * srcCh
                                val dst = (writtenFrames + i) * outChannels
                                if (outChannels == 2) {
                                    val l = sb.get(base)
                                    val r = if (srcCh >= 2) sb.get(base + 1) else l
                                    outPcm[dst] = l
                                    outPcm[dst + 1] = r
                                } else {
                                    outPcm[dst] = sb.get(base)
                                }
                            }
                        }
                        writtenFrames += take
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }

        if (writtenFrames < 8) return null
        if (writtenFrames < targetFrames) outPcm = outPcm.copyOf(writtenFrames * outChannels)
        val finalTotal = if (totalFrames > 0.0) totalFrames else startFrame + writtenFrames
        return DecodedWindow(
            pcm = outPcm,
            frames = writtenFrames,
            channels = outChannels,
            sampleRate = decodedSampleRate,
            windowStartFrame = startFrame,
            totalFrames = finalTotal,
        )
    } catch (_: Throwable) {
        return null
    } finally {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor.release() }
        runCatching { pfd.close() }
    }
}
