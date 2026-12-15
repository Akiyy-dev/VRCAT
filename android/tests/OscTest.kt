package dev.akiyy.vrcat

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val CHECK = "/vrcat/probe\u0000\u0000\u0000\u0000,i\u0000\u0000"
private const val JUMP = "/input/Jump\u0000,i\u0000\u0000"
private const val ROD = "/input/UseRight\u0000,i\u0000\u0000"
private const val DOWN = "\u0000\u0000\u0000\u0001"
private const val UP = "\u0000\u0000\u0000\u0000"

private fun DatagramSocket.expectPacket(expected: String) {
    soTimeout = 2000
    val packet = DatagramPacket(ByteArray(256), 256)
    receive(packet)
    check(packet.address == localAddress)
    check(packet.data.copyOf(packet.length).contentEquals(expected.toByteArray())) {
        "Unexpected OSC packet: ${packet.data.take(packet.length)}"
    }
}

private fun DatagramSocket.expectNoPacket() {
    soTimeout = 100
    try {
        receive(DatagramPacket(ByteArray(256), 256))
        error("Unexpected extra OSC packet")
    } catch (_: SocketTimeoutException) {
        // No action or duplicate release was queued.
    }
}

private fun DatagramSocket.testPress(probe: Probe, prefix: String, cancel: Boolean) {
    val send = FutureTask<Unit> { Osc.sendLocal(probe, localPort) }
    val worker = thread(isDaemon = true) { send.run() }
    expectPacket(prefix + DOWN)
    val pressed = System.nanoTime()
    if (cancel) worker.interrupt()
    expectPacket(prefix + UP)
    val heldMs = (System.nanoTime() - pressed) / 1_000_000
    try {
        send.get(2, TimeUnit.SECONDS)
        check(!cancel) { "Cancellation was swallowed" }
        check(heldMs in 120..500) { "Expected a 150 ms press, observed $heldMs ms" }
    } catch (e: ExecutionException) {
        if (!cancel || e.cause !is InterruptedException) throw e
    }
    expectNoPacket()
}

@Suppress("UNUSED_PARAMETER")
fun main(args: Array<String>) {
    DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { receiver ->
        check(receiver.localPort != 9000)
        for (probe in Probe.values()) {
            Thread.currentThread().interrupt()
            try {
                Osc.sendLocal(probe, receiver.localPort)
                error("Pre-cancelled $probe did not stop")
            } catch (_: InterruptedException) {
                // Expected before sending even the first packet.
            } finally {
                Thread.interrupted()
            }
        }
        receiver.expectNoPacket()
        Osc.sendLocal(Probe.CHECK, receiver.localPort)
        receiver.expectPacket(CHECK + DOWN)
        receiver.expectNoPacket()
        for (cancel in listOf(false, true)) {
            receiver.testPress(Probe.JUMP, JUMP, cancel)
            receiver.testPress(Probe.ROD, ROD, cancel)
        }
        println("OSC OK on 127.0.0.1:${receiver.localPort} (bytes, counts, timing, cancellation and release)")
    }
}
