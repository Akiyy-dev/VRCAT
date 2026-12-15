package dev.akiyy.vrcat

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

private const val RATE = 48000
private const val WINDOW = 4096
private const val HOP = 240
private const val BANDS = 96
private const val COOLDOWN_FRAMES = 2500 * RATE / 1000 / HOP

/** AudioRecord returns a whole number of interleaved PCM frames. Mix in place. */
internal fun downmixPcm16(samples: ShortArray, count: Int, channels: Int): Int {
    require(channels == 1 || channels == 2)
    require(count in 0..samples.size && count % channels == 0)
    if (channels == 1) return count
    for (i in 0 until count / 2) {
        samples[i] = ((samples[i * 2].toInt() + samples[i * 2 + 1]) / 2).toShort()
    }
    return count / 2
}

/** One instance per capture. Feed signed 16-bit, 48 kHz mono PCM from a single thread. */
class BiteDetector(wav: ByteArray, private val threshold: Double = 0.68) {
    private val mel = MelFrontend()
    private val template = mel.template(readTemplate(wav))
    private val history = DoubleArray(template.size)
    private var nextRow = 0
    private val input = DoubleArray(WINDOW)
    private var buffered = 0
    private var frame = 0L
    private var readyAt = 0L
    private var streak = 0

    /** Reports similarity, RMS dBFS and whether a hit occurred on each 240-sample hop. */
    fun push(pcm: ShortArray, count: Int, onFrame: (Double, Double, Boolean) -> Unit) {
        require(count in 0..pcm.size)
        for (i in 0 until count) {
            input[buffered++] = pcm[i] / 32768.0
            if (buffered < WINDOW) continue

            val db = mel.analyze(input, 0, history, nextRow)
            nextRow = (nextRow + BANDS) % history.size
            // StreamMatcher starts scoring on the first hop after its history fills.
            val score = if (frame < template.size / BANDS) 0.0 else similarity()
            streak = if (score >= threshold && db >= -60.0 && frame >= readyAt) streak + 1 else 0
            val hit = streak >= 2
            if (hit) {
                readyAt = frame + COOLDOWN_FRAMES
                streak = 0
            }
            frame++
            input.copyInto(input, 0, HOP, WINDOW)
            buffered -= HOP
            onFrame(score, db, hit)
        }
    }

    private fun similarity(): Double {
        val mean = history.sum() / history.size
        var energy = 0.0
        var dot = 0.0
        var index = nextRow // Oldest row in the circular history.
        for (weight in template) {
            val value = history[index] - mean
            energy += value * value
            dot += value * weight
            if (++index == history.size) index = 0
        }
        return if (energy < 1e-16) 0.0 else (dot / sqrt(energy)).coerceIn(-1.0, 1.0)
    }
}

/** The bundled template is PCM16 mono. Skip optional RIFF metadata chunks. */
private fun readTemplate(wav: ByteArray): DoubleArray {
    val data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
    fun tag(offset: Int) = String(wav, offset, 4, Charsets.US_ASCII)
    require(wav.size >= 12 && tag(0) == "RIFF" && tag(8) == "WAVE")
    var start = 12
    var validFormat = false
    while (start <= wav.size - 8) {
        val size = data.getInt(start + 4)
        val body = start + 8
        require(size in 0..wav.size - body)
        when (tag(start)) {
            "fmt " -> {
                require(size >= 16 && data.getShort(body).toInt() == 1 &&
                    data.getShort(body + 2).toInt() == 1 && data.getInt(body + 4) == RATE &&
                    data.getShort(body + 14).toInt() == 16) { "Expected 48 kHz mono PCM16 WAV" }
                validFormat = true
            }
            "data" -> {
                require(validFormat && size > 0 && size % 2 == 0)
                return DoubleArray(size / 2) { data.getShort(body + 2 * it) / 32768.0 }
            }
        }
        start = body + size + size % 2
    }
    throw IllegalArgumentException("No WAV data chunk")
}

// Match atlib.trim_silence: 10 ms RMS blocks, 28 dB below peak, 60 ms padding.
private fun trim(samples: DoubleArray): DoubleArray {
    val block = RATE / 100
    if (samples.size < 3 * block) return samples
    val levels = DoubleArray(samples.size / block) { i ->
        var power = 0.0
        for (j in i * block until (i + 1) * block) power += samples[j] * samples[j]
        20 * log10(sqrt(power / block + 1e-12) + 1e-12)
    }
    val threshold = levels.maxOrNull()!! - 28.0
    val start = maxOf(0, levels.indexOfFirst { it >= threshold } - 6) * block
    val end = minOf(samples.size, (levels.indexOfLast { it >= threshold } + 7) * block)
    return samples.copyOfRange(start, end)
}

private class MelFrontend {
    private val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1)) }
    private val reversed = IntArray(WINDOW) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(WINDOW)) }
    private val cosine = DoubleArray(WINDOW / 2) { cos(-2 * PI * it / WINDOW) }
    private val sine = DoubleArray(WINDOW / 2) { sin(-2 * PI * it / WINDOW) }
    private val real = DoubleArray(WINDOW)
    private val imag = DoubleArray(WINDOW)

    // Uniform mel steps are geometric in (Hz + 700). Keep only each triangle's FFT bins.
    private val edges = DoubleArray(BANDS + 2) {
        val low = 60.0 + 700.0
        val high = 16000.0 + 700.0
        low * (high / low).pow(it.toDouble() / (BANDS + 1)) - 700.0
    }
    private val first = IntArray(BANDS) { ceil(edges[it] * WINDOW / RATE).toInt() }
    private val filters = Array(BANDS) { band ->
        val lo = edges[band]
        val mid = edges[band + 1]
        val hi = edges[band + 2]
        val last = floor(hi * WINDOW / RATE).toInt()
        val weights = DoubleArray(last - first[band] + 1) {
            val hz = (first[band] + it) * RATE.toDouble() / WINDOW
            minOf((hz - lo) / (mid - lo), (hi - hz) / (hi - mid)).coerceAtLeast(0.0)
        }
        val sum = weights.sum()
        for (i in weights.indices) weights[i] /= sum
        weights
    }

    fun template(samples: DoubleArray): DoubleArray {
        val trimmed = trim(samples)
        val wave = if (trimmed.size < WINDOW) trimmed.copyOf(WINDOW) else trimmed
        val frames = minOf(400, 1 + (wave.size - WINDOW) / HOP)
        val patch = DoubleArray(frames * BANDS)
        for (i in 0 until frames) analyze(wave, i * HOP, patch, i * BANDS)
        val mean = patch.sum() / patch.size
        var energy = 0.0
        for (i in patch.indices) {
            patch[i] -= mean
            energy += patch[i] * patch[i]
        }
        val norm = sqrt(energy) + 1e-9
        for (i in patch.indices) patch[i] /= norm
        return patch
    }

    fun analyze(samples: DoubleArray, start: Int, output: DoubleArray, row: Int): Double {
        var power = 0.0
        for (i in 0 until WINDOW) {
            val sample = samples[start + i]
            power += sample * sample
            real[reversed[i]] = sample * hann[i]
        }
        if (power == 0.0) {
            output.fill(ln(1e-10), row, row + BANDS)
        } else {
            fft()
            for (i in 0..WINDOW / 2) real[i] = real[i] * real[i] + imag[i] * imag[i]
            for (band in filters.indices) {
                val weights = filters[band]
                var sum = 0.0
                for (j in weights.indices) sum += weights[j] * real[first[band] + j]
                output[row + band] = ln(maxOf(sum, 1e-10))
            }
        }
        return 20 * log10(sqrt(power / WINDOW + 1e-12) + 1e-12)
    }

    // Iterative radix-2 FFT. Input is already in bit-reversed order.
    private fun fft() {
        imag.fill(0.0)
        var half = 1
        while (half < WINDOW) {
            val stride = WINDOW / (2 * half)
            var base = 0
            while (base < WINDOW) {
                for (k in 0 until half) {
                    val a = base + k
                    val b = a + half
                    val c = cosine[k * stride]
                    val s = sine[k * stride]
                    val x = real[b] * c - imag[b] * s
                    val y = real[b] * s + imag[b] * c
                    real[b] = real[a] - x
                    imag[b] = imag[a] - y
                    real[a] += x
                    imag[a] += y
                }
                base += 2 * half
            }
            half *= 2
        }
    }
}
