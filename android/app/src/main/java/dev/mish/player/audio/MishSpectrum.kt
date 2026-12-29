package dev.mish.player.audio

import android.media.audiofx.Visualizer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Converts mono PCM samples into frequency magnitudes. Ported from the iOS analyzer. */
object MishSpectrumAnalyzer {
    const val fftSize = 2048
    const val bandCount = 512

    private val window = FloatArray(fftSize) { i ->
        0.5f - 0.5f * cos(2f * PI.toFloat() * i / (fftSize - 1))
    }

    private val bandRanges: List<Pair<Int, Int>> = run {
        val sampleRate = 44_100.0
        val maxHz = min(16_000.0, sampleRate / 2)
        val logRange = ln(maxHz / 20.0)
        (0 until bandCount).map { band ->
            val lowerHz = 20.0 * exp(logRange * band / bandCount)
            val upperHz = 20.0 * exp(logRange * (band + 1) / bandCount)
            val lower = max(1, (lowerHz * fftSize / sampleRate).toInt())
            val upper = min(fftSize / 2, max(lower, (upperHz * fftSize / sampleRate).toInt()))
            lower to upper
        }
    }

    fun analyze(samples: FloatArray, sampleRate: Double): FloatArray {
        if (sampleRate <= 0.0 || samples.isEmpty()) return FloatArray(bandCount)
        val n = fftSize
        val real = FloatArray(n)
        val imag = FloatArray(n)
        val count = min(samples.size, n)
        val offset = samples.size - count
        for (i in 0 until count) real[i] = samples[offset + i] * window[i]

        // Bit-reversal permutation.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        // Iterative radix-2 FFT.
        var length = 2
        while (length <= n) {
            val angle = -2f * PI.toFloat() / length
            val half = length / 2
            var start = 0
            while (start < n) {
                for (k in 0 until half) {
                    val phase = angle * k
                    val wr = cos(phase)
                    val wi = sin(phase)
                    val even = start + k
                    val odd = even + half
                    val tr = wr * real[odd] - wi * imag[odd]
                    val ti = wr * imag[odd] + wi * real[odd]
                    val er = real[even]
                    val ei = imag[even]
                    real[even] = er + tr
                    imag[even] = ei + ti
                    real[odd] = er - tr
                    imag[odd] = ei - ti
                }
                start += length
            }
            length *= 2
        }

        val nyquist = sampleRate / 2
        val maxHz = min(16_000.0, nyquist)
        val logRange = if (maxHz > 20) ln(maxHz / 20) else 0.0
        if (logRange <= 0.0) return FloatArray(bandCount)

        val bands = FloatArray(bandCount)
        val standardRate = kotlin.math.abs(sampleRate - 44_100.0) < 1
        for (band in 0 until bandCount) {
            val range = if (standardRate) {
                bandRanges[band]
            } else {
                val lowerHz = 20.0 * exp(logRange * band / bandCount)
                val upperHz = 20.0 * exp(logRange * (band + 1) / bandCount)
                val lower = max(1, (lowerHz * n / sampleRate).toInt())
                val upper = min(n / 2, max(lower, (upperHz * n / sampleRate).toInt()))
                lower to upper
            }
            var peak = 0f
            for (bin in range.first..range.second) {
                val magnitude = sqrt(real[bin] * real[bin] + imag[bin] * imag[bin]) / n
                if (magnitude > peak) peak = magnitude
            }
            bands[band] = min(1f, (kotlin.math.ln(1.0 + peak * 80.0) / kotlin.math.ln(81.0)).toFloat())
        }
        return bands
    }
}

/**
 * Taps Android's audio output for the media player's session and turns the
 * waveform into spectrum bands. Needs RECORD_AUDIO permission; if missing the
 * analyzer just stays idle and returns a flat spectrum.
 */
class SpectrumTap(private val onSpectrum: (FloatArray) -> Unit) {
    private var visualizer: Visualizer? = null
    private var sessionId: Int = 0

    val isActive: Boolean get() = visualizer != null

    fun attach(id: Int) {
        if (id <= 0) return
        if (id == sessionId && visualizer != null) return
        release()
        sessionId = id
        try {
            val v = Visualizer(id)
            val captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtLeast(128)
            v.captureSize = captureSize
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform == null) return
                        val samples = FloatArray(MishSpectrumAnalyzer.fftSize)
                        val n = min(waveform.size, samples.size)
                        for (i in 0 until n) samples[i] = (waveform[i].toInt() and 0xFF) / 128f - 1f
                        onSpectrum(MishSpectrumAnalyzer.analyze(samples, 44_100.0))
                    }

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {}
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,
                false
            )
            v.enabled = true
            visualizer = v
        } catch (_: Throwable) {
            visualizer = null
        }
    }

    fun release() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
    }
}

/** Detects beats from bass energy in the spectrum. Ported from the iOS version. */
class MishBeatDetector {
    private var previousBassEnergy: Float = 0f
    private val energyHistory = ArrayDeque<Pair<Double, Float>>()
    private val beatTimes = ArrayDeque<Double>()

    var bpm: Double = 0.0
        private set
    var beatIntensity: Float = 0f
        private set

    fun process(spectrum: FloatArray, time: Double) {
        val bassCount = min(12, spectrum.size)
        if (bassCount == 0) return
        var sum = 0f
        for (i in 0 until bassCount) sum += spectrum[i]
        val bassEnergy = sum / bassCount

        energyHistory.addLast(time to bassEnergy)
        while (energyHistory.isNotEmpty() && time - energyHistory.first().first > 2.0) {
            energyHistory.removeFirst()
        }

        val averageEnergy = energyHistory.sumOf { it.second.toDouble() }.toFloat() / maxOf(energyHistory.size, 1)
        val rise = bassEnergy - previousBassEnergy
        previousBassEnergy = bassEnergy

        val threshold = maxOf(0.025f, averageEnergy * 0.35f)
        if (rise > threshold && time - (beatTimes.lastOrNull() ?: -10.0) > 0.25) {
            beatTimes.addLast(time)
            while (beatTimes.isNotEmpty() && time - beatTimes.first() > 10.0) beatTimes.removeFirst()
        }

        if (beatTimes.size >= 3) {
            val intervals = mutableListOf<Double>()
            val list = beatTimes.toList()
            for (i in 1 until list.size) intervals += list[i] - list[i - 1]
            val valid = intervals.filter { it in 0.33..1.0 }
            if (valid.isNotEmpty()) {
                val avg = valid.sum() / valid.size
                bpm = 60.0 / avg
            }
        }
        beatIntensity = min(1f, max(0f, rise * 8f))
    }

    fun reset() {
        previousBassEnergy = 0f
        energyHistory.clear()
        beatTimes.clear()
        bpm = 0.0
        beatIntensity = 0f
    }
}
