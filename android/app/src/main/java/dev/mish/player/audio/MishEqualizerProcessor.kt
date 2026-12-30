package dev.mish.player.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

class MishEQPreset(val id: String, val name: String, val gains: FloatArray)

/** Shared values for the 9-band EQ and the pitch / speed controls. */
object MishAudioFX {
    /** Nine graphic EQ bands, from low to high. */
    val frequencies = floatArrayOf(60f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val labels = listOf("60", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val bandCount = frequencies.size
    const val MAX_GAIN = 12f
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.0f
    const val MIN_PITCH = -12f
    const val MAX_PITCH = 12f

    fun flat(): FloatArray = FloatArray(bandCount)

    val presets = listOf(
        MishEQPreset("flat", "Flat", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        MishEQPreset("bass", "Bass", floatArrayOf(7f, 6f, 4f, 2f, 0f, 0f, 0f, 0f, 0f)),
        MishEQPreset("warm", "Warm", floatArrayOf(4f, 3f, 2f, 1f, 0f, -1f, -1f, 0f, 1f)),
        MishEQPreset("vocal", "Vocal", floatArrayOf(-1f, 0f, 1f, 3f, 4f, 3f, 1f, 0f, -1f)),
        MishEQPreset("rock", "Rock", floatArrayOf(4f, 3f, 1f, -1f, -2f, 1f, 3f, 4f, 4f)),
        MishEQPreset("air", "Air", floatArrayOf(-1f, -1f, 0f, 0f, 1f, 2f, 3f, 5f, 6f)),
        MishEQPreset("lofi", "Lo-fi", floatArrayOf(5f, 4f, 2f, 0f, -2f, -4f, -6f, -8f, -10f)),
    )

    /**
     * One processor shared by ExoPlayer (PlaybackService) and the UI (PlayerViewModel).
     * Both run in the same app process, so changes made in the UI reach the audio pipeline.
     */
    val processor = MishEqualizerProcessor()
}

/**
 * ExoPlayer audio processor that applies a 9-band peaking EQ.
 * Band gains can change while audio plays; coefficients are rebuilt on the audio thread
 * the next time a buffer arrives, so there is no restart or gap.
 */
@OptIn(UnstableApi::class)
class MishEqualizerProcessor : BaseAudioProcessor() {

    private class Coefficients {
        var active = false
        var b0 = 0f
        var b1 = 0f
        var b2 = 0f
        var a1 = 0f
        var a2 = 0f
    }

    @Volatile private var gains: FloatArray = MishAudioFX.flat()
    @Volatile private var enabled: Boolean = true
    @Volatile private var version: Int = 0

    private var appliedVersion = -1
    private var sampleRate = 0f
    private var channels = 0
    private var isFloat = false
    private val coefficients = Array(MishAudioFX.bandCount) { Coefficients() }
    private var states: Array<FloatArray>? = null
    private var anyActive = false

    /** Gains in dB (-12 ... +12) for the nine bands. */
    fun setBands(gains: FloatArray, enabled: Boolean) {
        this.gains = gains.copyOf(MishAudioFX.bandCount)
        this.enabled = enabled
        version++
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate.toFloat()
        channels = inputAudioFormat.channelCount
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        states = Array(channels.coerceAtLeast(1)) { FloatArray(MishAudioFX.bandCount * 2) }
        appliedVersion = -1
        return inputAudioFormat
    }

    override fun onFlush() {
        states?.forEach { it.fill(0f) }
        appliedVersion = -1
    }

    override fun onReset() {
        states = null
        appliedVersion = -1
    }

    private fun rebuild() {
        appliedVersion = version
        anyActive = false
        val snapshot = gains
        for (i in 0 until MishAudioFX.bandCount) {
            val c = coefficients[i]
            val gain = if (i < snapshot.size) {
                snapshot[i].coerceIn(-MishAudioFX.MAX_GAIN, MishAudioFX.MAX_GAIN)
            } else 0f
            val freq = MishAudioFX.frequencies[i]
            val off = !enabled || abs(gain) < 0.05f || sampleRate <= 0f || freq >= sampleRate * 0.45f
            if (off) {
                c.active = false
                continue
            }
            anyActive = true

            // Peaking EQ biquad (RBJ cookbook), one octave wide.
            val a = 10.0.pow(gain / 40.0)
            val w0 = 2.0 * PI * freq / sampleRate
            val alpha = sin(w0) / (2.0 * 1.4)
            val cosW = cos(w0)
            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW
            val a2 = 1.0 - alpha / a
            c.b0 = (b0 / a0).toFloat()
            c.b1 = (b1 / a0).toFloat()
            c.b2 = (b2 / a0).toFloat()
            c.a1 = (a1 / a0).toFloat()
            c.a2 = (a2 / a0).toFloat()
            c.active = true
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        if (appliedVersion != version) rebuild()

        val out = replaceOutputBuffer(remaining)
        val ch = channels.coerceAtLeast(1)
        val bytesPerSample = if (isFloat) 4 else 2
        val frameSize = ch * bytesPerSample
        val frames = remaining / frameSize
        val state = states
        val processing = anyActive && state != null && frames > 0

        if (!processing) {
            out.put(inputBuffer)
            inputBuffer.position(inputBuffer.limit())
            out.flip()
            return
        }

        val st = state!!
        for (f in 0 until frames) {
            for (c in 0 until ch) {
                var sample: Float
                if (isFloat) {
                    sample = inputBuffer.getFloat()
                } else {
                    sample = inputBuffer.getShort().toFloat() / 32768f
                }
                val bandState = st[c % st.size]
                for (b in 0 until MishAudioFX.bandCount) {
                    val co = coefficients[b]
                    if (!co.active) continue
                    val z1 = bandState[b * 2]
                    val z2 = bandState[b * 2 + 1]
                    val y = co.b0 * sample + z1
                    bandState[b * 2] = co.b1 * sample - co.a1 * y + z2
                    bandState[b * 2 + 1] = co.b2 * sample - co.a2 * y
                    sample = y
                }
                if (isFloat) {
                    out.putFloat(sample.coerceIn(-1f, 1f))
                } else {
                    out.putShort((sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
                }
            }
        }

        // Copy any leftover bytes that don't make a full frame.
        var left = remaining - frames * frameSize
        while (left > 0) {
            out.put(inputBuffer.get())
            left--
        }
        out.flip()
    }
}
