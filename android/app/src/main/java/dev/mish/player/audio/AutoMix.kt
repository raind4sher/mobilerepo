package dev.mish.player.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.mish.player.TransitionStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class TrackProfile(
    val bpm: Double,
    val introEnergy: Float,
    val outroEnergy: Float,
    val introBrightness: Float,
    val outroBrightness: Float,
    val durationMs: Long,
)

data class TransitionPlan(
    val style: TransitionStyle,
    val leadMs: Long,
    val reason: String,
)

/** Decodes a song and computes tempo, loudness and brightness. */
object TrackAnalyzer {
    private const val HOP = 512
    private const val EDGE_SECONDS = 15.0

    private class FloatList(capacity: Int = 4096) {
        var data = FloatArray(capacity)
        var size = 0
            private set

        fun add(value: Float) {
            if (size == data.size) data = data.copyOf(size * 2)
            data[size++] = value
        }

        operator fun get(index: Int) = data[index]
        fun toArray() = data.copyOf(size)
    }

    fun analyze(context: Context, uri: Uri): TrackProfile? {
        val extractor = MediaExtractor()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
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

            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).toDouble()
            } else 44_100.0
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            if (channels < 1) channels = 1

            val rms = FloatList()
            val low = FloatList()
            val diff = FloatList()

            var alpha = (1 - exp(-2 * Math.PI * 150 / sampleRate)).toFloat()
            var accSq = 0f
            var accLow = 0f
            var accDiff = 0f
            var accCount = 0
            var lowpassed = 0f
            var previous = 0f
            var totalFrames = 0L

            fun feed(x: Float) {
                lowpassed += alpha * (x - lowpassed)
                val d = x - previous
                previous = x
                accSq += x * x
                accLow += lowpassed * lowpassed
                accDiff += d * d
                accCount++
                totalFrames++
                if (accCount == HOP) {
                    val h = HOP.toFloat()
                    rms.add(sqrt(accSq / h))
                    low.add(sqrt(accLow / h))
                    diff.add(sqrt(accDiff / h))
                    accSq = 0f
                    accLow = 0f
                    accDiff = 0f
                    accCount = 0
                }
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var guard = 0
            while (!outputDone && guard < 200_000) {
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
                        val newRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).toDouble()
                        if (newRate > 0 && newRate != sampleRate) {
                            sampleRate = newRate
                            alpha = (1 - exp(-2 * Math.PI * 150 / sampleRate)).toFloat()
                        }
                    }
                    if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                } else if (outIdx >= 0) {
                    if (info.size > 0) {
                        val buf = codec.getOutputBuffer(outIdx)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        val pcmEncoding = if (info.size > 0) 0 else 0
                        // Most decoders output 16-bit PCM.
                        val shorts = buf.asShortBuffer()
                        val frameCount = shorts.remaining() / channels
                        for (f in 0 until frameCount) {
                            var mixed = 0f
                            for (c in 0 until channels) {
                                if (shorts.hasRemaining()) mixed += shorts.get() / 32768f
                            }
                            feed(mixed / channels)
                            if (!shorts.hasRemaining()) break
                        }
                        if (pcmEncoding == -1) Unit
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }

            val hopsPerSecond = sampleRate / HOP
            if (rms.size <= (hopsPerSecond * 10).toInt()) return null

            val edge = max(1, (hopsPerSecond * EDGE_SECONDS).toInt()).coerceAtMost(rms.size)
            val introEnd = min(edge, rms.size)
            val outroStart = max(0, rms.size - edge)

            fun energy(start: Int, end: Int): Float {
                var sum = 0f
                for (i in start until end) sum += rms[i] * rms[i]
                val mean = sum / max(end - start, 1)
                return 20f * log10(sqrt(mean) + 1e-6f)
            }

            fun brightness(start: Int, end: Int): Float {
                var d = 0f
                var r = 0f
                for (i in start until end) {
                    d += diff[i] * diff[i]
                    r += rms[i] * rms[i]
                }
                return sqrt(d / (r + 1e-9f))
            }

            val bpm = estimateBpm(low.toArray(), hopsPerSecond)
            return TrackProfile(
                bpm = bpm,
                introEnergy = energy(0, introEnd),
                outroEnergy = energy(outroStart, rms.size),
                introBrightness = brightness(0, introEnd),
                outroBrightness = brightness(outroStart, rms.size),
                durationMs = (totalFrames * 1000 / sampleRate).toLong(),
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

    /** Autocorrelation of the bass-band onset curve, searched over 70...180 BPM. */
    private fun estimateBpm(low: FloatArray, hopsPerSecond: Double): Double {
        if (low.size <= 400) return 0.0
        val flux = FloatArray(low.size)
        for (i in 1 until low.size) flux[i] = max(0f, low[i] - low[i - 1])
        val mean = flux.sum() / flux.size
        for (i in flux.indices) flux[i] -= mean

        val minLag = max(2, (hopsPerSecond * 60 / 180).toInt())
        val maxLag = (hopsPerSecond * 60 / 70).toInt()
        if (maxLag + 2 >= flux.size || minLag >= maxLag) return 0.0

        val scores = FloatArray(maxLag + 3)
        for (lag in (minLag - 1)..(maxLag + 1)) {
            var sum = 0f
            for (i in lag until flux.size) sum += flux[i] * flux[i - lag]
            scores[lag] = sum / (flux.size - lag)
        }

        var bestLag = minLag
        var best = Float.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            if (scores[lag] > best) {
                best = scores[lag]
                bestLag = lag
            }
        }
        if (best <= 0f) return 0.0

        var lagF = bestLag.toDouble()
        val l = scores[bestLag - 1]
        val c = scores[bestLag]
        val r = scores[bestLag + 1]
        val denom = l - 2 * c + r
        if (denom != 0f) lagF += 0.5 * (l - r) / denom
        if (lagF <= 0) return 0.0
        return 60 * hopsPerSecond / lagF
    }
}

object AutoMixRouter {
    private const val TEMPO_TOLERANCE = 0.08
    private const val ENERGY_TOLERANCE = 4f
    private const val AGGRESSIVE_LOUDNESS = -12f
    private const val AGGRESSIVE_BRIGHTNESS = 0.35f
    private const val BLEND_SECONDS = 6.0

    fun plan(a: TrackProfile, b: TrackProfile, forced: TransitionStyle): TransitionPlan {
        val gap = tempoGap(a.bpm, b.bpm)
        val energyGap = abs(a.outroEnergy - b.introEnergy)
        val aggressive = a.outroEnergy > AGGRESSIVE_LOUDNESS || a.outroBrightness > AGGRESSIVE_BRIGHTNESS

        val style: TransitionStyle
        val reason: String
        if (forced != TransitionStyle.AUTO) {
            style = forced
            reason = "forced by setting"
        } else if (gap <= TEMPO_TOLERANCE && energyGap <= ENERGY_TOLERANCE) {
            style = TransitionStyle.BLEND
            reason = "tempo gap ${(gap * 100).toInt()}%, energy gap ${energyGap.toInt()} dB"
        } else if (aggressive) {
            style = TransitionStyle.HIGH_PASS_CUT
            reason = "tempo gap ${(gap * 100).toInt()}%, hot outro"
        } else {
            style = TransitionStyle.ECHO_FREEZE
            reason = "tempo gap ${(gap * 100).toInt()}%, calm outro"
        }
        return TransitionPlan(style, leadMs(style, a.bpm), reason)
    }

    fun leadMs(style: TransitionStyle, bpm: Double): Long = when (style) {
        TransitionStyle.AUTO, TransitionStyle.BLEND -> (BLEND_SECONDS * 1000).toLong()
        TransitionStyle.HIGH_PASS_CUT -> {
            val fourBeats = if (bpm > 0) 4 * 60 / bpm else 3.0
            (min(4.0, max(2.0, fourBeats)) * 1000).toLong()
        }
        TransitionStyle.ECHO_FREEZE -> 1600
        TransitionStyle.TAPE_STOP -> 1500
    }

    fun tempoGap(a: Double, b: Double): Double {
        if (a <= 0 || b <= 0) return 1.0
        return minOf(abs(b / a - 1), abs(b / (2 * a) - 1), abs(2 * b / a - 1))
    }
}

/** Shares the audio session id from the playback service with the UI. */
object AudioSession {
    @Volatile
    var id: Int = 0
}

/** Caches background analyses for AutoMix. */
class AutoMixEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val profiles = ConcurrentHashMap<String, TrackProfile>()
    private val requested = Collections.synchronizedSet(mutableSetOf<String>())

    fun profile(uri: String): TrackProfile? = profiles[uri]

    fun prefetch(context: Context, uri: String) {
        if (profiles.containsKey(uri) || !requested.add(uri)) return
        scope.launch {
            val result = runCatching { TrackAnalyzer.analyze(context, Uri.parse(uri)) }.getOrNull()
            if (result != null) profiles[uri] = result
        }
    }
}
