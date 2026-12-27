package com.lucasrennok.cleaner.core.vault

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TotpTest {
    private fun spec(seed: String, algorithm: OtpAlgorithm) = OtpSpec("teste", "", Base32.encode(seed.toByteArray()), algorithm, digits = 8)

    /** Tabela do apêndice B da RFC 6238. */
    @Test fun `codigos da RFC 6238`() {
        val sha1 = spec("12345678901234567890", OtpAlgorithm.SHA1)
        val sha256 = spec("12345678901234567890123456789012", OtpAlgorithm.SHA256)
        val sha512 = spec("1234567890123456789012345678901234567890123456789012345678901234", OtpAlgorithm.SHA512)
        listOf(
            Triple(59L, "94287082", "46119246" to "90693936"),
            Triple(1111111109L, "07081804", "68084774" to "25091201"),
            Triple(1111111111L, "14050471", "67062674" to "99943326"),
            Triple(1234567890L, "89005924", "91819424" to "93441116"),
            Triple(2000000000L, "69279037", "90698825" to "38618901"),
            Triple(20000000000L, "65353130", "77737706" to "47863826")
        ).forEach { (time, first, others) ->
            assertEquals(first, Totp.code(sha1, time * 1000))
            assertEquals(others.first, Totp.code(sha256, time * 1000))
            assertEquals(others.second, Totp.code(sha512, time * 1000))
        }
        assertEquals("287082", Totp.code(sha1.copy(digits = 6), 59_000))
        assertEquals(1, Totp.secondsLeft(sha1, 59_000))
        assertEquals(30, Totp.secondsLeft(sha1, 60_000))
    }

    @Test fun `le o QR Code de um site`() {
        val spec = OtpUri.parse("otpauth://totp/Loja%20X:ana%2Bsite@exemplo.com?secret=jbsw y3dp-ehpk3pxp&issuer=Loja%20X&digits=8&period=60&algorithm=SHA256").single()
        assertEquals(OtpSpec("Loja X", "ana+site@exemplo.com", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA256, 8, 60), spec)
        assertEquals("GitHub", OtpUri.parse("otpauth://totp/GitHub:lucas?secret=JBSWY3DPEHPK3PXP").single().issuer)
    }

    @Test fun `recusa QR Codes errados`() {
        listOf(
            "https://exemplo.com", "otpauth://hotp/a?secret=JBSWY3DPEHPK3PXP&counter=1", "otpauth://totp/a", "otpauth://totp/a?secret=189",
            "otpauth://totp/a?secret=JBSWY3DP", "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP&digits=1", "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP&period=0",
            "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP&digits=x", "otpauth://totp/a?secret=JBSWY3DPEHPK3PXP&algorithm=MD5", "otpauth://totp/%zz?secret=JBSWY3DPEHPK3PXP",
            "otpauth-migration://offline?data=%%%", "otpauth-migration://offline?data=CgU%3D", "otpauth-migration://offline", ""
        ).forEach { assertThrows(it, OtpFormatException::class.java) { OtpUri.parse(it) } }
    }

    @Test fun `importa do Google Authenticator so as contas por tempo`() {
        fun field(number: Int, data: ByteArray) = byteArrayOf((number shl 3 or 2).toByte(), data.size.toByte()) + data
        fun value(number: Int, value: Int) = byteArrayOf((number shl 3).toByte(), value.toByte())
        val secret = "12345678901234567890".toByteArray()
        val totp = field(1, secret) + field(2, "Site:ana".toByteArray()) + field(3, "Site".toByteArray()) + value(4, 1) + value(5, 1) + value(6, 2)
        val hotp = field(1, secret) + field(2, "outro".toByteArray()) + value(6, 1)
        val data = Base64.getEncoder().encodeToString(field(1, totp) + field(1, hotp) + value(2, 1))
        val result = OtpUri.parse("otpauth-migration://offline?data=" + java.net.URLEncoder.encode(data, "UTF-8"))
        assertEquals(listOf(OtpSpec("Site", "ana", Base32.encode(secret))), result)
    }

    @Test fun `base32 vai e volta`() {
        for (size in 0..40) {
            val data = ByteArray(size) { (it * 37).toByte() }
            assertEquals(data.toList(), Base32.decode(Base32.encode(data)).toList())
        }
    }
}
