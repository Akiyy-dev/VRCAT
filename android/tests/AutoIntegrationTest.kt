package dev.akiyy.vrcat

import dev.akiyy.vrcat.RodAction.*
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun DatagramSocket.pressAndVerify(action: RodAction) {
    Osc.sendLocal(Probe.ROD, localPort)
    soTimeout = 2000
    for (value in intArrayOf(1, 0)) {
        val packet = DatagramPacket(ByteArray(256), 256)
        receive(packet)
        val expected = ByteBuffer.allocate(24)
            .put("/input/UseRight\u0000,i\u0000\u0000".toByteArray(Charsets.US_ASCII))
            .putInt(value).array()
        check(packet.address == localAddress && packet.data.copyOf(packet.length).contentEquals(expected)) {
            "Expected $action UseRight $value, received ${packet.data.take(packet.length)}"
        }
    }
    soTimeout = 100
    try {
        receive(DatagramPacket(ByteArray(256), 256))
        error("Extra packet after $action")
    } catch (_: SocketTimeoutException) {
        // Exactly one press and release for this action.
    }
}

fun main(args: Array<String>) {
    val wav = File(args.first()).readBytes()
    val detector = BiteDetector(wav)
    val loop = FishingLoop(FishingConfig(delayMs = 2000, retry = true, timeoutMs = 10000))
    // The checked-in template is mono PCM16 with a 44-byte header.
    val data = ByteBuffer.wrap(wav, 44, wav.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val bite = ShortArray(data.remaining()).also { data.get(it) }
    val pcm = ShortArray(36 * 48000)
    for (second in intArrayOf(0, 1, 4, 29, 33)) bite.copyInto(pcm, second * 48000 + 24000)

    // Time zero is the first detector callback. The second sound is inside cooldown.
    // A fresh hit cancels the first retry at 13000, leaving only the one at 17000.
    val expected = mapOf(
        700L to REEL, 2850L to CAST,
        4700L to REEL, 6850L to CAST, 17000L to RETRY,
        29700L to REEL // Stop before the cast. The last sound must also be ignored.
    )
    DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { receiver ->
        check(receiver.localPort != 9000)
        var now = 0L
        var releaseAt = -1L
        var held: RodAction? = null
        var sent = 0
        val hits = mutableListOf<Long>()
        val chunk = ShortArray(960)
        for (offset in pcm.indices step chunk.size) {
            pcm.copyInto(chunk, 0, offset, offset + chunk.size)
            detector.push(chunk, chunk.size) { _, _, hit ->
                if (hit) hits.add(now)
                if (now == releaseAt) {
                    loop.completed(checkNotNull(held), now)
                    held = null
                }
                if (now == 30000L) loop.stop()
                val action = loop.tick(now, hit)
                check(action == expected[now]) { "At $now ms expected ${expected[now]}, got $action" }
                if (action != null) {
                    receiver.pressAndVerify(action)
                    sent++
                    held = action
                    releaseAt = now + 150
                }
                now += 5 // One 240-sample hop at 48 kHz.
            }
        }
        check(hits == listOf(700L, 4700L, 29700L, 33700L)) { hits }
        check(sent == expected.size && held == null)
        println("AutoIntegrationTest passed ($sent UseRight pairs on 127.0.0.1:${receiver.localPort})")
    }
}
