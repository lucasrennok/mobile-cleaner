package com.lucasrennok.cleaner.core.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONException
import org.json.JSONObject

/** O que qualquer site enxerga da sua conexão. */
data class PublicIp(
    val address: String,
    val version: String?,
    val provider: String?,
    val organization: String?,
    val asn: String?,
    val domain: String?,
    val city: String?,
    val region: String?,
    val country: String?,
    val continent: String?,
    val postalCode: String?,
    val latitude: Double?,
    val longitude: Double?,
    val timeZone: String?
) {
    companion object {
        const val SERVICE = "ipwho.is"

        /** Pergunta ao serviço, que só recebe o que todo site recebe: o endereço de onde veio o pedido. */
        @Throws(IOException::class)
        fun lookUp(): PublicIp {
            val connection = URL("https://$SERVICE/").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", "MobileCleaner")
                if (connection.responseCode == 429) throw IOException("O serviço recebeu consultas demais. Tente mais tarde.")
                if (connection.responseCode != 200) throw IOException("O serviço de consulta está fora do ar.")
                val body = connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0
                    while (size < buffer.size) {
                        val read = input.read(buffer, size, buffer.size - size)
                        if (read < 0) break
                        size += read
                    }
                    String(buffer, 0, size)
                }
                return parse(body)
            } finally {
                connection.disconnect()
            }
        }

        @Throws(IOException::class)
        fun parse(json: String): PublicIp {
            val root = try {
                JSONObject(json)
            } catch (error: JSONException) {
                throw IOException("O serviço mandou uma resposta que o app não entende.", error)
            }
            val address = root.text("ip")
            if (!root.optBoolean("success", true) || address == null) throw IOException("O serviço não conseguiu consultar o seu endereço.")
            val connection = root.optJSONObject("connection")
            val zone = root.optJSONObject("timezone")
            return PublicIp(
                address, root.text("type"), connection?.text("isp"), connection?.text("org"), connection?.text("asn")?.let { "AS$it" }, connection?.text("domain"),
                root.text("city"), root.text("region"), root.text("country"), root.text("continent"), root.text("postal"),
                root.optDouble("latitude").takeUnless { it.isNaN() }, root.optDouble("longitude").takeUnless { it.isNaN() },
                listOfNotNull(zone?.text("id"), zone?.text("utc")?.let { "UTC$it" }).joinToString(", ").ifEmpty { null }
            )
        }

        private fun JSONObject.text(name: String): String? = if (isNull(name)) null else opt(name)?.toString()?.trim()?.ifEmpty { null }
    }
}
