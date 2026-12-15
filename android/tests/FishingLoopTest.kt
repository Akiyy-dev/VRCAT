package dev.akiyy.vrcat

import dev.akiyy.vrcat.RodAction.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun configBounds() {
    FishingConfig(threshold = 0.30, delayMs = 500, timeoutMs = 10000)
    FishingConfig(threshold = 0.98, delayMs = 15000, timeoutMs = 300000)
    for (value in listOf(0.299, 0.981, Double.NaN)) {
        check(runCatching { FishingConfig(threshold = value) }.exceptionOrNull() is IllegalArgumentException)
    }
    for (value in listOf(499L, 15001L)) {
        check(runCatching { FishingConfig(delayMs = value) }.exceptionOrNull() is IllegalArgumentException)
    }
    for (value in listOf(9999L, 300001L)) {
        check(runCatching { FishingConfig(timeoutMs = value) }.exceptionOrNull() is IllegalArgumentException)
    }
}

private fun recordedBiteStartsOneCycle(wav: ByteArray) {
    val loop = FishingLoop(FishingConfig())
    val detector = BiteDetector(wav)
    // The checked-in 48 kHz mono template has a 44-byte PCM header.
    val data = ByteBuffer.wrap(wav, 44, wav.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val sample = ShortArray(4 * 48000)
    data.get(sample, 24000, data.remaining())
    val actions = mutableListOf<Pair<Long, RodAction>>()
    var now = 0L
    var releaseAt = -1L
    detector.push(sample, sample.size) { _, _, hit ->
        if (now == releaseAt) loop.completed(actions.last().second, now)
        loop.tick(now, hit)?.let {
            actions.add(now to it)
            releaseAt = now + 150
        }
        now += 5 // One detector hop.
    }
    // The reference sample hits at hop 140. Delay begins after the simulated release.
    check(actions == listOf(700L to REEL, 2850L to CAST)) { actions }
    check(loop.inFlight == null && loop.pending == null && loop.deadlineMs == null)
    check(loop.tick(1000000, false) == null) // Retry is opt-in.
    check(loop.tick(1000001, true) == REEL)
}

private fun waitingForRetry(): FishingLoop {
    val loop = FishingLoop(FishingConfig(delayMs = 500, retry = true, timeoutMs = 10000))
    check(loop.tick(60000, false) == null && loop.deadlineMs == null) // First cast is manual.
    check(loop.tick(60000, true) == REEL && loop.inFlight == REEL)
    loop.completed(CAST, 60001) // Unrelated callback cannot finish the reel.
    check(loop.tick(60100, true) == null && loop.inFlight == REEL)
    loop.completed(REEL, 60150)
    check(loop.pending == CAST && loop.deadlineMs == 60650L)
    check(loop.tick(60649, true) == null)
    check(loop.tick(60650, true) == CAST) // Hits are ignored throughout recast.
    check(loop.pending == null && loop.deadlineMs == null && loop.inFlight == CAST)
    check(loop.tick(60700, true) == null)
    loop.completed(CAST, 60800)
    check(loop.pending == RETRY && loop.deadlineMs == 70800L)
    return loop
}

private fun retryOnlyOncePerRound() {
    val loop = waitingForRetry()
    check(loop.tick(70799, false) == null)
    check(loop.tick(70800, false) == RETRY)
    check(loop.tick(70800, false) == null && loop.tick(70801, true) == null)
    loop.completed(RETRY, 70950)
    check(loop.pending == null && loop.deadlineMs == null)
    check(loop.tick(100000, false) == null)
    check(loop.tick(100000, true) == REEL)
    loop.completed(REEL, 100150)
    check(loop.tick(100670, false) == CAST) // A late tick still runs the action.
    loop.completed(CAST, 100820)
    check(loop.tick(110830, false) == RETRY)
}

private fun hitCancelsRetry() {
    // Both reports arrive on the UI thread after 70800. Use the audio timestamps.
    val queued = waitingForRetry()
    val reports = listOf(70740L to false, 70780L to true, 70820L to false)
    check(reports.mapNotNull { (time, hit) -> queued.tick(time, hit) } == listOf(REEL))
    for (time in listOf(70799L, 70800L, 70801L)) {
        val loop = waitingForRetry()
        check(loop.tick(time, true) == REEL)
        check(loop.pending == null && loop.deadlineMs == null)
        loop.completed(REEL, time + 150)
        check(loop.tick(time + 650, false) == CAST)
    }
}

private fun stopDropsPendingAndInFlightActions() {
    // Stop before the first hit, then at every press and release in a default-timing cycle.
    for (step in 0..6) {
        val loop = FishingLoop(FishingConfig(retry = true))
        if (step >= 1) check(loop.tick(0, true) == REEL)
        if (step >= 2) loop.completed(REEL, 150)
        if (step >= 3) check(loop.tick(2150, false) == CAST)
        if (step >= 4) loop.completed(CAST, 2300)
        if (step >= 5) check(loop.tick(62300, false) == RETRY)
        if (step >= 6) loop.completed(RETRY, 62450)
        val interrupted = loop.inFlight
        loop.stop()
        loop.stop()
        if (interrupted != null) loop.completed(interrupted, 71000)
        check(loop.inFlight == null && loop.pending == null && loop.deadlineMs == null)
        check(loop.tick(200000, false) == null && loop.tick(200001, true) == null)
        val fresh = FishingLoop(loop.config)
        check(fresh.tick(200002, false) == null && fresh.tick(200003, true) == REEL)
    }
}

fun main(args: Array<String>) {
    configBounds()
    recordedBiteStartsOneCycle(File(args.first()).readBytes())
    retryOnlyOncePerRound()
    hitCancelsRetry()
    stopDropsPendingAndInFlightActions()
    println("FishingLoopTest passed (WAV, press timing, retry, hit priority, stop and restart)")
}
