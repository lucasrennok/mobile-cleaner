package com.lucasrennok.cleaner.core.vault

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

enum class OtpAlgorithm(val label: String, val macName: String) {
    SHA1("SHA1", "HmacSHA1"), SHA256("SHA256", "HmacSHA256"), SHA512("SHA512", "HmacSHA512")
}

data class OtpSpec(
    val issuer: String,
    val account: String,
    val secret: String,
    val algorithm: OtpAlgorithm = OtpAlgorithm.SHA1,
    val digits: Int = 6,
    val periodSeconds: Int = 30
)

class OtpFormatException(message: String) : IllegalArgumentException(message)

object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun normalize(text: String): String = text.filterNot { it.isWhitespace() || it == '-' || it == '=' }.uppercase()

    fun decode(text: String): ByteArray {
        val clean = normalize(text)
        val output = ByteArray(clean.length * 5 / 8)
        var buffer = 0
        var bits = 0
        var index = 0
        for (char in clean) {
            val value = ALPHABET.indexOf(char)
            if (value < 0) throw OtpFormatException("A chave só pode ter letras de A a Z e números de 2 a 7.")
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                output[index++] = (buffer shr bits).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return output
    }

    fun encode(data: ByteArray): String = buildString {
        var buffer = 0
        var bits = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                append(ALPHABET[(buffer shr bits) and 31])
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (bits > 0) append(ALPHABET[(buffer shl (5 - bits)) and 31])
    }
}

/** Códigos de uso único por tempo, conforme a RFC 6238. */
object Totp {
    fun code(spec: OtpSpec, timeMillis: Long): String {
        val counter = Math.floorDiv(timeMillis / 1000, spec.periodSeconds.toLong())
        val mac = Mac.getInstance(spec.algorithm.macName)
        mac.init(SecretKeySpec(Base32.decode(spec.secret), spec.algorithm.macName))
        val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array())
        val offset = hash.last().toInt() and 0x0f
        val number = ByteBuffer.wrap(hash, offset, 4).int and 0x7fffffff
        return (number % 10.0.pow(spec.digits).toInt()).toString().padStart(spec.digits, '0')
    }

    fun secondsLeft(spec: OtpSpec, timeMillis: Long): Int =
        spec.periodSeconds - Math.floorMod(timeMillis / 1000, spec.periodSeconds.toLong()).toInt()

    fun validate(spec: OtpSpec): OtpSpec {
        val secret = Base32.normalize(spec.secret)
        val size = Base32.decode(secret).size
        if (size < 10) throw OtpFormatException("A chave é curta demais. Confira se copiou inteira.")
        if (size > 128) throw OtpFormatException("A chave é longa demais.")
        if (spec.digits !in 6..8) throw OtpFormatException("O código precisa ter de 6 a 8 números.")
        if (spec.periodSeconds !in 15..120) throw OtpFormatException("O intervalo precisa ficar entre 15 e 120 segundos.")
        if (spec.issuer.length > 200 || spec.account.length > 200) throw OtpFormatException("O nome da conta é longo demais.")
        if (spec.issuer.isBlank() && spec.account.isBlank()) throw OtpFormatException("Dê um nome para a conta.")
        return spec.copy(secret = secret, issuer = spec.issuer.trim(), account = spec.account.trim())
    }
}

/** Lê o texto dos QR Codes: otpauth:// de um site ou a exportação do Google Authenticator. */
object OtpUri {
    fun parse(text: String): List<OtpSpec> {
        val trimmed = text.trim()
        return when {
            trimmed.startsWith("otpauth://", ignoreCase = true) -> listOf(parseSingle(trimmed))
            trimmed.startsWith("otpauth-migration://", ignoreCase = true) -> parseMigration(trimmed)
            else -> throw OtpFormatException("Este QR Code não é de um autenticador.")
        }
    }

    private fun parseSingle(text: String): OtpSpec {
        val uri = toUri(text)
        if (!uri.host.orEmpty().equals("totp", ignoreCase = true)) {
            throw OtpFormatException("Só códigos por tempo (TOTP) são aceitos.")
        }
        val query = queryOf(uri)
        val label = decode(uri.rawPath.orEmpty().removePrefix("/"))
        val issuerInLabel = label.substringBefore(':', "")
        return Totp.validate(
            OtpSpec(
                issuer = query["issuer"] ?: issuerInLabel,
                account = label.substringAfter(':').trim(),
                secret = query["secret"] ?: throw OtpFormatException("O QR Code não tem a chave."),
                algorithm = query["algorithm"]?.let { name ->
                    OtpAlgorithm.entries.firstOrNull { it.label.equals(name, ignoreCase = true) }
                        ?: throw OtpFormatException("Algoritmo não suportado: $name")
                } ?: OtpAlgorithm.SHA1,
                digits = number(query["digits"], 6),
                periodSeconds = number(query["period"], 30)
            )
        )
    }

    private fun parseMigration(text: String): List<OtpSpec> {
        val data = queryOf(toUri(text))["data"] ?: throw OtpFormatException("A exportação está vazia.")
        val bytes = try {
            Base64.getDecoder().decode(data.replace(' ', '+'))
        } catch (_: IllegalArgumentException) {
            throw OtpFormatException("A exportação está corrompida.")
        }
        val accounts = ProtoReader(bytes).fields().filter { it.number == 1 && it.bytes != null }
            .mapNotNull { migrationAccount(it.bytes!!) }
        if (accounts.isEmpty()) throw OtpFormatException("Nenhuma conta por tempo foi encontrada na exportação.")
        return accounts
    }

    private fun migrationAccount(bytes: ByteArray): OtpSpec? {
        val fields = ProtoReader(bytes).fields().associateBy { it.number }
        val type = fields[6]?.value ?: 2L
        if (type != 2L) return null // 1 é HOTP, por contador.
        val algorithm = when (fields[4]?.value ?: 1L) {
            0L, 1L -> OtpAlgorithm.SHA1
            2L -> OtpAlgorithm.SHA256
            3L -> OtpAlgorithm.SHA512
            else -> return null
        }
        val name = fields[2]?.bytes?.toString(Charsets.UTF_8).orEmpty()
        val issuer = fields[3]?.bytes?.toString(Charsets.UTF_8).orEmpty()
        return Totp.validate(
            OtpSpec(
                issuer = issuer.ifBlank { name.substringBefore(':', "") },
                account = name.substringAfter(':').trim(),
                secret = Base32.encode(fields[1]?.bytes ?: return null),
                algorithm = algorithm,
                digits = if (fields[5]?.value == 2L) 8 else 6
            )
        )
    }

    private fun toUri(text: String): URI = try {
        URI(text.replace(" ", "%20"))
    } catch (_: java.net.URISyntaxException) {
        throw OtpFormatException("O QR Code está com o formato errado.")
    }

    private fun queryOf(uri: URI): Map<String, String> = uri.rawQuery.orEmpty().split('&')
        .filter { '=' in it }
        .associate { decode(it.substringBefore('=')).lowercase() to decode(it.substringAfter('=')) }

    private fun decode(text: String): String = try {
        URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        throw OtpFormatException("O QR Code está com o formato errado.")
    }

    private fun number(text: String?, default: Int): Int =
        if (text == null) default else text.toIntOrNull() ?: throw OtpFormatException("Número inválido no QR Code.")
}

/** O mínimo de protobuf para ler a exportação do Google Authenticator, sem trazer uma biblioteca inteira. */
private class ProtoReader(private val data: ByteArray) {
    class Field(val number: Int, val value: Long?, val bytes: ByteArray?)

    private var position = 0

    fun fields(): List<Field> {
        val result = ArrayList<Field>()
        while (position < data.size) {
            val key = varint()
            val number = (key ushr 3).toInt()
            result += when ((key and 7).toInt()) {
                0 -> Field(number, varint(), null)
                2 -> Field(number, null, take(varint()))
                1 -> Field(number, null, take(8))
                5 -> Field(number, null, take(4))
                else -> throw OtpFormatException("A exportação está corrompida.")
            }
        }
        return result
    }

    private fun varint(): Long {
        var result = 0L
        for (shift in 0..63 step 7) {
            if (position >= data.size) break
            val byte = data[position++].toInt()
            result = result or ((byte and 0x7f).toLong() shl shift)
            if (byte and 0x80 == 0) return result
        }
        throw OtpFormatException("A exportação está corrompida.")
    }

    private fun take(length: Long): ByteArray {
        if (length < 0 || length > data.size - position) throw OtpFormatException("A exportação está corrompida.")
        return data.copyOfRange(position, position + length.toInt()).also { position += length.toInt() }
    }
}
