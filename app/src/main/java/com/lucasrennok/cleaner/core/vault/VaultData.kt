package com.lucasrennok.cleaner.core.vault

import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class PasswordItem(
    val title: String,
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
    val updatedAt: Long = 0,
    val id: String = UUID.randomUUID().toString()
)

data class OtpItem(val spec: OtpSpec, val id: String = UUID.randomUUID().toString())

data class VaultData(val passwords: List<PasswordItem> = emptyList(), val codes: List<OtpItem> = emptyList())

data class VaultManifest(val vaultId: String, val createdAt: Long, val passwords: Int, val codes: Int)

data class MergeSummary(val addedPasswords: Int, val addedCodes: Int, val alreadyPresent: Int, val differentPasswords: Int)

/** Converte e valida o conteúdo. Nada que venha de um arquivo entra no cofre sem passar por estes limites. */
object VaultCodec {
    private const val MAX_ITEMS = 10_000

    fun encode(data: VaultData): ByteArray = JSONObject()
        .put("passwords", JSONArray(data.passwords.map {
            JSONObject().put("id", it.id).put("title", it.title).put("username", it.username).put("password", it.password)
                .put("url", it.url).put("notes", it.notes).put("updatedAt", it.updatedAt)
        }))
        .put("codes", JSONArray(data.codes.map {
            JSONObject().put("id", it.id).put("issuer", it.spec.issuer).put("account", it.spec.account).put("secret", it.spec.secret)
                .put("algorithm", it.spec.algorithm.name).put("digits", it.spec.digits).put("period", it.spec.periodSeconds)
        }))
        .toString().toByteArray()

    fun decode(bytes: ByteArray): VaultData = checked {
        val root = JSONObject(String(bytes))
        VaultData(
            passwords = root.getJSONArray("passwords").items().map {
                validate(
                    PasswordItem(
                        title = it.getString("title"), username = it.getString("username"), password = it.getString("password"),
                        url = it.getString("url"), notes = it.getString("notes"), updatedAt = it.getLong("updatedAt"), id = uuid(it.getString("id"))
                    )
                )
            },
            codes = root.getJSONArray("codes").items().map {
                OtpItem(
                    Totp.validate(
                        OtpSpec(
                            it.getString("issuer"), it.getString("account"), it.getString("secret"),
                            OtpAlgorithm.valueOf(it.getString("algorithm")), it.getInt("digits"), it.getInt("period")
                        )
                    ),
                    uuid(it.getString("id"))
                )
            }
        )
    }

    fun encodeManifest(manifest: VaultManifest): ByteArray = JSONObject()
        .put("vaultId", manifest.vaultId).put("createdAt", manifest.createdAt)
        .put("passwords", manifest.passwords).put("codes", manifest.codes).toString().toByteArray()

    fun decodeManifest(bytes: ByteArray): VaultManifest = checked {
        val json = JSONObject(String(bytes))
        VaultManifest(uuid(json.getString("vaultId")), json.getLong("createdAt"), json.getInt("passwords"), json.getInt("codes"))
    }

    fun validate(item: PasswordItem): PasswordItem {
        require(item.title.isNotBlank()) { "Dê um nome para a senha." }
        require(item.title.length <= 200 && item.username.length <= 500 && item.password.length <= 2000 && item.url.length <= 2000 && item.notes.length <= 10_000) {
            "Um dos campos é longo demais."
        }
        return item
    }

    /** Soma o backup ao cofre. Nenhuma senha ou código que já existe é trocado ou apagado. */
    fun merge(current: VaultData, incoming: VaultData): Pair<VaultData, MergeSummary> {
        var present = 0
        var different = 0
        val passwords = current.passwords.toMutableList()
        incoming.passwords.forEach { item ->
            val same = passwords.filter { it.title == item.title && it.username == item.username && it.url == item.url }
            when {
                same.any { it.password == item.password && it.notes == item.notes } -> present++
                same.isNotEmpty() -> {
                    different++
                    passwords += item.copy(title = "${item.title} (do backup)".take(200), id = UUID.randomUUID().toString())
                }
                else -> passwords += item.copy(id = UUID.randomUUID().toString())
            }
        }
        val codes = current.codes.toMutableList()
        incoming.codes.forEach { item ->
            if (codes.any { it.spec == item.spec }) present++ else codes += item.copy(id = UUID.randomUUID().toString())
        }
        val merged = VaultData(passwords, codes)
        return merged to MergeSummary(passwords.size - current.passwords.size, codes.size - current.codes.size, present, different)
    }

    private fun JSONArray.items(): List<JSONObject> {
        if (length() > MAX_ITEMS) throw InvalidVaultFileException("O arquivo tem itens demais.")
        return (0 until length()).map { getJSONObject(it) }
    }

    private fun uuid(text: String): String = UUID.fromString(text).toString()

    private fun <T> checked(block: () -> T): T = try {
        block()
    } catch (_: JSONException) {
        throw InvalidVaultFileException("O conteúdo do arquivo é inválido.")
    } catch (_: IllegalArgumentException) {
        throw InvalidVaultFileException("O arquivo tem um item inválido e foi recusado.")
    }
}

object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#$%&*-_=+?"

    /** Sem letras que se confundem (l, I, O, 0, 1) e com pelo menos um caractere de cada tipo. */
    fun generate(length: Int = 20, random: java.security.SecureRandom = java.security.SecureRandom()): String {
        val groups = listOf(LOWER, UPPER, DIGITS, SYMBOLS)
        require(length >= groups.size)
        val all = groups.joinToString("")
        val chars = groups.map { it[random.nextInt(it.length)] } + List(length - groups.size) { all[random.nextInt(all.length)] }
        return chars.toMutableList().also { java.util.Collections.shuffle(it, random) }.joinToString("")
    }

    /** Motivo para recusar uma senha mestra, ou null se ela serve. */
    fun masterProblem(password: String): String? = when {
        password.length < 10 -> "Use pelo menos 10 caracteres. Uma frase com quatro palavras funciona bem."
        password.toSet().size < 5 -> "Essa senha repete caracteres demais."
        password.lowercase() in COMMON -> "Essa senha está entre as mais usadas."
        password.all { it.isDigit() } && password.length < 16 -> "Só números é fácil de adivinhar. Misture letras."
        else -> null
    }

    private val COMMON = setOf("1234567890", "qwertyuiop", "senha12345", "password123", "minhasenha", "minhasenha123", "senhasenha", "qwerty12345", "brasil2026", "flamengo123", "corinthians")
}
