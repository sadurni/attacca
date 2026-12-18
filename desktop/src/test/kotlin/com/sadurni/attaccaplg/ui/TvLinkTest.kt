package com.sadurni.attaccaplg.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Attacca TV's link, with this test as the Wii: the state arrives, a command comes back. */
class TvLinkTest {
    @Test
    fun stateGoesOutAndCommandsComeBack() {
        val tv = DatagramSocket(null).apply { reuseAddress = true; soTimeout = 3000; bind(InetSocketAddress(com.sadurni.attacca.tv.TvProtocol.STATE_PORT)) }
        val got = CountDownLatch(3)
        val heard = java.util.Collections.synchronizedList(ArrayList<String>())
        try {
            assertTrue(TvLink.start(state = { com.sadurni.attacca.tv.TvProtocol.State("Canción “Ñandú” – ¡Sí!", "", "", 0, 0, true) }, extra = { null }, command = { heard.add(it); got.countDown() }))
            val buf = ByteArray(512)
            val packet = DatagramPacket(buf, buf.size)
            tv.receive(packet)
            val text = String(packet.data, 0, packet.length, Charsets.US_ASCII)
            assertTrue(text, text.startsWith("ATV1\n"))
            assertTrue(text, "t=Cancion \"Nandu\" - ?Si!" in text)
            // Unnumbered, then a numbered one sent twice (as the Wii sends it straight and to everyone), then another.
            for (line in listOf("ATV1 CMD next", "ATV1 CMD fav 7", "ATV1 CMD fav 7", "ATV1 CMD prev 8")) {
                val cmd = line.toByteArray()
                tv.send(DatagramPacket(cmd, cmd.size, InetAddress.getLoopbackAddress(), com.sadurni.attacca.tv.TvProtocol.COMMAND_PORT))
                Thread.sleep(50)
            }
            assertTrue(got.await(3, TimeUnit.SECONDS))
            Thread.sleep(300)
            assertEquals(listOf("next", "fav", "prev"), heard.toList())
            assertTrue(TvLink.tv != null)
        } finally {
            TvLink.stop()
            tv.close()
        }
    }

    /** O'rama: nothing until the TV asks; then whole frames at the size asked, numbered upwards. */
    @Test
    fun oramaGoesOnlyWhenAsked() {
        val tv = DatagramSocket(null).apply { reuseAddress = true; soTimeout = 3000; bind(InetSocketAddress(com.sadurni.attacca.tv.TvProtocol.STATE_PORT)) }
        val sizes = java.util.Collections.synchronizedList(ArrayList<Pair<Float, Float>>())
        val list = com.sadurni.attacca.diorama.DrawList()
        list.clear()
        list.gradient(0xFF336699.toInt(), 0xFFDDEEFF.toInt(), 0f, 0f, 854f, 300f)
        list.polygon(0xFF448844.toInt())
        for (x in 0..854 step 3) list.point(x.toFloat(), 300f + 20f * kotlin.math.sin(x / 40f))
        list.point(854f, 480f); list.point(0f, 480f)
        list.text(0xFFFFFFFF.toInt(), 400f, 100f, 20f, "Señal")
        try {
            assertTrue(
                TvLink.start(
                    state = { com.sadurni.attacca.tv.TvProtocol.State("A", "", "", 0, 0, true) }, extra = { null }, command = {},
                    orama = { w, h -> sizes.add(w to h); com.sadurni.attacca.tv.TvDraw.datagrams(list, sizes.size, w, h) },
                ),
            )
            Thread.sleep(600)
            assertTrue("drawn before being asked", sizes.isEmpty())
            val ask = "ATV1 WANT orama 854 480".toByteArray()
            tv.send(DatagramPacket(ask, ask.size, InetAddress.getLoopbackAddress(), com.sadurni.attacca.tv.TvProtocol.COMMAND_PORT))
            val buf = ByteArray(20_000)
            val frames = HashMap<Int, MutableSet<Int>>()
            val counts = HashMap<Int, Int>()
            val end = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < end) {
                val packet = DatagramPacket(buf, buf.size)
                tv.receive(packet)
                val b = java.nio.ByteBuffer.wrap(packet.data, 0, packet.length)
                if (b.getInt(0) != com.sadurni.attacca.tv.TvDraw.MAGIC) continue
                val n = b.getInt(4)
                frames.getOrPut(n) { HashSet() }.add(packet.data[8].toInt())
                counts[n] = packet.data[9].toInt()
            }
            val whole = frames.count { (n, got) -> got.size == counts[n] }
            assertTrue("whole frames: $whole", whole >= 15)
            assertEquals(854f to 480f, sizes.first())
        } finally {
            TvLink.stop()
            tv.close()
        }
    }
}
