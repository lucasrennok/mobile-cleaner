package com.lucasrennok.cleaner.core.net

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiTest {
    private fun field(id: Int, value: ByteArray) = byteArrayOf((id shr 8).toByte(), id.toByte(), (value.size shr 8).toByte(), value.size.toByte()) + value
    private val header = byteArrayOf(0x00, 0x50, 0xf2.toByte(), 0x04)

    @Test fun leOBlocoWps() {
        val data = field(0x1011, "Roteador da sala".toByteArray()) + field(0x1021, "TP-Link".toByteArray()) + field(0x1023, "Archer C6".toByteArray()) + field(0x1024, "3.0".toByteArray()) +
            field(0x1042, "ABC123".toByteArray()) + field(0x1044, byteArrayOf(2)) + field(0x1057, byteArrayOf(1)) + field(0x1008, byteArrayOf(0x00, 0x84.toByte()))
        val wps = WpsInfo.parse(listOf(0 to "nome".toByteArray(), 221 to byteArrayOf(0, 0x50, 0xf2.toByte(), 2, 1), 221 to header + data))!!
        assertEquals(WpsInfo("Roteador da sala", "TP-Link", "Archer C6 3.0", "ABC123", true, true, listOf("botão no roteador", "PIN da etiqueta")), wps)
        val split = WpsInfo.parse(listOf(221 to header + data.copyOf(30), 221 to header + data.copyOfRange(30, data.size)))
        assertEquals("ABC123", split?.serial)
    }

    @Test fun wpsVazioOuCortadoNaoQuebra() {
        assertNull(WpsInfo.parse(listOf(221 to byteArrayOf(1, 2, 3))))
        assertNull(WpsInfo.parse(listOf(221 to header + field(0x1042, " ".toByteArray())))?.serial)
        assertEquals(WpsInfo(), WpsInfo.parse(listOf(221 to header + byteArrayOf(0x10, 0x42, 0x7f, 0x7f, 1))))
    }

    @Test fun reconheceAProtecao() {
        assertEquals(WifiType.OPEN, WifiType.of("[ESS]"))
        assertEquals(WifiType.WPA2, WifiType.of("[WPA-PSK-TKIP][WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS][WPS]"))
        assertEquals(WifiType.WPA2_WPA3, WifiType.of("[RSN-PSK+SAE-CCMP][ESS][MFPC]"))
        assertEquals(WifiType.WPA3, WifiType.of("[RSN-SAE-CCMP][ESS][MFPR]"))
        assertEquals(WifiType.WPA, WifiType.of("[WPA-PSK-TKIP][ESS]"))
        assertEquals(WifiType.ENTERPRISE, WifiType.of("[RSN-EAP/SHA1-CCMP][ESS]"))
        assertEquals(WifiType.WEP, WifiType.of("[WEP][ESS]"))
    }

    private fun network(name: String, bssid: String, level: Int, wps: Boolean = false, type: WifiType = WifiType.WPA2) = NearbyNetwork(name, bssid, type, wps, null, level, 2437, null, null, 0)

    @Test fun filtraEOrdena() {
        val list = listOf(network("Zeca", "a", -40), network("ana", "b", -80, wps = true), network("", "c", -30), network("Bar", "d", -60, type = WifiType.OPEN))
        assertEquals(listOf("c", "a", "d", "b"), list.select("", false, false, WifiSort.NEAREST).map { it.bssid })
        assertEquals(listOf("b", "d", "a", "c"), list.select("", false, false, WifiSort.NAME).map { it.bssid })
        assertEquals(listOf("b"), list.select("", true, false, WifiSort.NAME).map { it.bssid })
        assertEquals(listOf("d"), list.select("", false, true, WifiSort.NAME).map { it.bssid })
        assertEquals(listOf("a"), list.select(" zec ", false, false, WifiSort.NAME).map { it.bssid })
    }

    @Test fun calculaSinalECanal() {
        assertEquals(100, NearbyNetwork.signalOf(-45))
        assertEquals(0, NearbyNetwork.signalOf(-100))
        assertEquals(6, NearbyNetwork.channelOf(2437))
        assertEquals(36, NearbyNetwork.channelOf(5180))
        assertEquals(1, NearbyNetwork.channelOf(5955))
        assertFalse(NearbyWifi.isValidPassword("1234567"))
        assertTrue(NearbyWifi.isValidPassword("senha boa"))
        assertFalse(NearbyWifi.isValidPassword("senhação"))
    }

    @Test fun leAsRedesSalvas() {
        val saved = SavedNetwork.parse(
            """[{"id":3,"ssid":"\"Casa \"5G\"\"","hidden":false,"security":["WPA2","WPA3"],"bssid":null,"hasPassword":true,"uses":12,"creator":"com.android.settings","autojoin":true,"randomMac":true},
            {"id":4,"ssid":"436166c3a9","hidden":true,"security":["OPEN"],"bssid":"any","hasPassword":false,"uses":0,"creator":null,"autojoin":false,"randomMac":false}]"""
        )
        assertEquals("Casa \"5G\"", saved[0].name)
        assertEquals(listOf("WPA2", "WPA3"), saved[0].security)
        assertEquals("Café", saved[1].name)
        assertNull(saved[1].bssid)
        assertNull(saved[1].creator)
        assertEquals("senha", SavedNetwork.plainPassword("\"senha\""))
    }

    @Test fun leOQrCodeDeWifi() {
        assertEquals(WifiQr("Casa;1", "se:nha\\", "WPA", false), WifiQr.parse("WIFI:S:Casa\\;1;T:WPA;P:se\\:nha\\\\;;"))
        assertEquals(WifiQr("Praça", null, "nopass", true), WifiQr.parse("WIFI:T:nopass;S:Praça;H:true;;"))
        assertEquals("com:dois", WifiQr.parse("WIFI:S:a;P:com:dois;;")?.password)
        assertNull(WifiQr.parse("https://exemplo.com"))
        assertNull(WifiQr.parse("WIFI:T:WPA;;"))
    }

    @Test fun leARespostaDoIpPublico() {
        val ip = PublicIp.parse(
            """{"ip":"177.1.2.3","success":true,"type":"IPv4","continent":"South America","country":"Brazil","region":"São Paulo","city":"Campinas","latitude":-22.9,"longitude":-47.06,"postal":"",
            "connection":{"asn":27699,"org":"Vivo","isp":"Telefonica Brasil","domain":"vivo.com.br"},"timezone":{"id":"America/Sao_Paulo","utc":"-03:00"}}"""
        )
        assertEquals("AS27699", ip.asn)
        assertEquals("Telefonica Brasil", ip.provider)
        assertEquals("America/Sao_Paulo, UTC-03:00", ip.timeZone)
        assertNull(ip.postalCode)
        assertThrows(IOException::class.java) { PublicIp.parse("""{"success":false,"message":"limite"}""") }
        assertThrows(IOException::class.java) { PublicIp.parse("<html>") }
    }
}
