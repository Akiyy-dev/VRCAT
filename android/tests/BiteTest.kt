package dev.akiyy.vrcat

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs

private data class Frame(val score: Double, val db: Double, val hit: Boolean)

private fun detect(wav: ByteArray, samples: ShortArray, vararg chunks: Int): List<Frame> {
    val detector = BiteDetector(wav)
    val frames = mutableListOf<Frame>()
    val buffer = ShortArray(chunks.maxOrNull()!!) { Short.MAX_VALUE }
    var offset = 0
    var i = 0
    while (offset < samples.size) {
        val size = minOf(chunks[i++ % chunks.size], samples.size - offset)
        samples.copyInto(buffer, 0, offset, offset + size)
        detector.push(buffer, size) { score, db, hit -> frames.add(Frame(score, db, hit)) }
        offset += size
    }
    return frames
}

fun main(args: Array<String>) {
    val stereo = shortArrayOf(32767, 32767, -32768, -32768, 24000, -23000, 100, 100)
    check(downmixPcm16(stereo, 6, 2) == 3)
    check(stereo.take(3) == listOf<Short>(32767, -32768, 500))
    val mono = shortArrayOf(1, -2, 3)
    check(downmixPcm16(mono, 2, 1) == 2 && mono.contentEquals(shortArrayOf(1, -2, 3)))
    check(downmixPcm16(stereo, 0, 2) == 0)
    val wav = File(args.first()).readBytes()
    // Decode the known 44-byte PCM header independently of the detector.
    val pcm = ByteBuffer.wrap(wav, 44, wav.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val bite = ShortArray(pcm.remaining()).also { pcm.get(it) }
    val sample = ShortArray(24000) + bite + ShortArray(24000)

    // atlib.StreamingMel + StreamMatcher, with the checked-in diaoyu.wav and config.json.
    val frames = detect(wav, sample, 960)
    val twoChannels = ShortArray(sample.size * 2) { sample[it / 2] }
    val monoLength = downmixPcm16(twoChannels, twoChannels.size, 2)
    check(detect(wav, twoChannels.copyOf(monoLength), 960) == frames)
    check(frames.size == 245)
    check(frames.indices.filter { frames[it].hit } == listOf(140))
    check(abs(frames[139].score - 0.686181) < 0.0001)
    check(abs(frames[140].score - 0.772385) < 0.0001)
    check(abs(frames[140].db + 29.65441) < 0.001)
    check(frames[144].score > 0.99999)
    val strict = mutableListOf<Double>()
    BiteDetector(wav, 0.95).push(sample, sample.size) { score, _, hit -> if (hit) strict += score }
    check(strict.all { it >= 0.95 } && strict.none { it == frames[140].score })
    val relaxed = mutableListOf<Double>()
    BiteDetector(wav, 0.45).push(sample, sample.size) { score, _, hit -> if (hit) relaxed += score }
    check(relaxed.single() < frames[140].score)
    check(detect(wav, sample, 0, 1, 239, 7, 4096, 23, 517) == frames)

    val soft = detect(wav, ShortArray(sample.size) { (sample[it] / 8).toShort() }, 960)
    check(soft.indices.filter { soft[it].hit } == listOf(141))
    check(abs(soft[141].score - 0.814492) < 0.0001)
    val quiet = ShortArray(sample.size) { (sample[it] / 100).toShort() }
    val belowGate = detect(wav, quiet, 960)
    check(belowGate[144].score > 0.95 && belowGate.none { it.hit })
    val silence = detect(wav, ShortArray(48000), 960)
    check(silence.size == 183 && silence.all { !it.hit && it.db < -119.9 && it.score == 0.0 })
    val random = Random(42)
    val noise = ShortArray(48000) { (random.nextInt(8001) - 4000).toShort() }
    check(detect(wav, noise, 960).all { !it.hit && it.score < 0.68 && it.db > -60.0 })

    // Three sounds starting 0, 1 and 2.5 s apart from the first. At 2.5 s
    // a new two-frame streak can start, so the next hit is one hop later.
    val repeated = ShortArray(4 * 48000)
    for (start in intArrayOf(24000, 72000, 144000)) bite.copyInto(repeated, start)
    val sequence = detect(wav, repeated, 960)
    check(sequence.indices.filter { sequence[it].hit } == listOf(140, 641))
    check(runCatching { BiteDetector(wav.copyOf(wav.size - 1)) }.exceptionOrNull() is IllegalArgumentException)
    println("BiteTest passed. Frame 140 = ${frames[140]}, peak = ${frames[144].score}")
}
