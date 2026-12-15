package dev.akiyy.vrcat

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

enum class Probe(val address: String) {
    CHECK("/vrcat/probe"),
    JUMP("/input/Jump"),
    ROD("/input/UseRight")
}

object Osc {
    private val loopback = InetAddress.getByName("127.0.0.1")

    /** Run on the countdown worker. Interrupt it to cancel a pending or held press. */
    fun send(probe: Probe) = sendLocal(probe, 9000)

    internal fun sendLocal(probe: Probe, port: Int) {
        // OSC strings always include a NUL terminator, even at a four-byte boundary.
        val address = probe.address.toByteArray(Charsets.US_ASCII)
        val padded = address.copyOf((address.size / 4 + 1) * 4)
        fun packet(value: Int): DatagramPacket {
            val bytes = ByteBuffer.allocate(padded.size + 8)
                .put(padded)
                .put(",i\u0000\u0000".toByteArray(Charsets.US_ASCII))
                .putInt(value) // OSC int32 is big endian, ByteBuffer's default.
                .array()
            return DatagramPacket(bytes, bytes.size, loopback, port)
        }

        val down = packet(1)
        val up = if (probe == Probe.CHECK) null else packet(0)
        DatagramSocket(0, loopback).use { socket ->
            if (Thread.interrupted()) throw InterruptedException()
            socket.send(down)
            if (up != null) {
                try {
                    Thread.sleep(150)
                } finally {
                    socket.send(up)
                }
            }
        }
    }
}
