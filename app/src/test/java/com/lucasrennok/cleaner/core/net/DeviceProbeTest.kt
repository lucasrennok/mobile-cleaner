package com.lucasrennok.cleaner.core.net

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** As respostas vêm de outros aparelhos, então os leitores precisam aguentar qualquer coisa. */
class DeviceProbeTest {
    private fun netbios(name: String, mac: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(ByteArray(56))
        write(2)
        write("GRUPO".padEnd(15).toByteArray() + byteArrayOf(0, 0x84.toByte(), 0))
        write(name.padEnd(15).toByteArray() + byteArrayOf(0, 4, 0))
        write(mac)
    }.toByteArray()

    @Test fun `netbios da o nome e o endereco fisico`() {
        assertEquals(50, NetBios.query().size)
        val answer = NetBios.parse(netbios("PC-SALA", byteArrayOf(0x12, 0x34, 0xAB.toByte(), 0, 1, 2)))!!
        assertEquals("PC-SALA", answer.name)
        assertEquals("12:34:AB:00:01:02", answer.mac)
    }

    @Test fun `mdns da o nome mesmo com ponteiro`() {
        val question = MiniDns.reverseQuery("192.168.0.9")
        val answer = question.copyOf().also { it[7] = 1 } + byteArrayOf(0xc0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 9, 0, 12) +
            byteArrayOf(4) + "nome".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)
        assertEquals("nome.local", MiniDns.firstName(answer))
    }

    @Test fun `respostas cortadas ou malucas nao quebram`() {
        val good = netbios("PC", ByteArray(6) { 1 })
        for (size in 0..good.size) NetBios.parse(good.copyOf(size))
        val random = java.util.Random(7)
        repeat(3000) {
            val bytes = ByteArray(random.nextInt(120)).also(random::nextBytes)
            NetBios.parse(bytes)
            MiniDns.firstName(bytes)
            HttpAnswer.parse(bytes)
        }
        // Um nome que aponta para si mesmo não pode prender o app.
        val loop = MiniDns.reverseQuery("192.168.0.9").also { it[7] = 1 } + byteArrayOf(0xc0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 9, 0, 2, 0xc0.toByte(), 53)
        assertNull(MiniDns.firstName(loop))
    }

    @Test fun `le a pagina e a descricao do aparelho`() {
        val answer = HttpAnswer.parse("HTTP/1.1 200 OK\r\nServer: lighttpd\r\nLOCATION: http://192.168.0.1:80/d.xml\r\n\r\ncorpo".toByteArray())
        assertEquals("lighttpd", answer.header("server"))
        assertEquals("http://192.168.0.1:80/d.xml", answer.header("location"))
        assertEquals("corpo", answer.body)
        val device = UpnpDevice.parse("<device><friendlyName>TV da sala</friendlyName><manufacturer>Marca</manufacturer><modelName>X1</modelName><modelNumber>2</modelNumber></device>", null)
        assertEquals("TV da sala", device.name)
        assertEquals("X1 2", device.model)
        assertEquals("a b", DeviceProbe.plain("a\nb"))
    }

    @Test fun `palpite do tipo`() {
        assertEquals("Roteador", DeviceProbe.guess(setOf(80), false, true, ""))
        assertEquals("Impressora", DeviceProbe.guess(setOf(80, 9100), false, false, ""))
        assertEquals("TV ou aparelho de mídia", DeviceProbe.guess(setOf(8008, 8009), false, false, ""))
        assertEquals("Computador ou servidor de arquivos", DeviceProbe.guess(emptySet(), true, false, "PC-SALA"))
        assertNull(DeviceProbe.guess(emptySet(), false, false, "algo"))
    }

    @Test fun `so pergunta a quem esta na mesma rede`() {
        listOf("8.8.8.8", "192.168.1.5", "exemplo.com").forEach { address ->
            assertThrows(address, IllegalArgumentException::class.java) { runBlocking { DeviceProbe().probe("192.168.0.2", address, false) } }
        }
        assertTrue("192.168.0.5" in LanScanner.neighbours("192.168.0.2"))
    }
}
