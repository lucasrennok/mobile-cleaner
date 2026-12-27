package com.lucasrennok.cleaner.core.net

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import rikka.shizuku.Shizuku

data class SavedNetwork(
    val id: Int,
    val name: String,
    val security: List<String>,
    val hidden: Boolean,
    val bssid: String?,
    val hasPassword: Boolean,
    /** Quantas vezes o celular se conectou. */
    val uses: Int,
    val creator: String?,
    val autojoin: Boolean,
    val randomMac: Boolean
) {
    companion object {
        fun parse(json: String): List<SavedNetwork> {
            val list = JSONArray(json)
            return (0 until list.length()).map { index ->
                val item = list.getJSONObject(index)
                val security = item.getJSONArray("security")
                SavedNetwork(
                    id = item.getInt("id"), name = plain(item.optString("ssid")), security = (0 until security.length()).map { security.getString(it) },
                    hidden = item.optBoolean("hidden"), bssid = item.text("bssid")?.takeIf { it != "any" }, hasPassword = item.optBoolean("hasPassword"),
                    uses = item.optInt("uses"), creator = item.text("creator"), autojoin = item.optBoolean("autojoin", true), randomMac = item.optBoolean("randomMac")
                )
            }
        }

        private fun org.json.JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name).ifEmpty { null }

        /** O Android põe aspas em nomes e senhas de texto. Sem aspas, o nome está em hexadecimal. */
        fun plain(value: String): String {
            if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) return value.substring(1, value.length - 1)
            if (value.length % 2 != 0 || value.isEmpty() || !value.all { it.digitToIntOrNull(16) != null }) return value
            return value.chunked(2).map { it.toInt(16).toByte() }.toByteArray().toString(Charsets.UTF_8)
        }

        fun plainPassword(value: String): String = if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) value.substring(1, value.length - 1) else value
    }
}

/** O conteúdo do QR Code que o Android mostra ao compartilhar uma rede. */
data class WifiQr(val name: String, val password: String?, val security: String, val hidden: Boolean) {
    companion object {
        fun parse(text: String): WifiQr? {
            if (!text.startsWith("WIFI:", ignoreCase = true)) return null
            val fields = HashMap<String, String>()
            val current = StringBuilder()
            var key: String? = null
            var index = 5
            while (index < text.length) {
                val char = text[index]
                when {
                    char == '\\' && index + 1 < text.length -> current.append(text[++index])
                    char == ':' && key == null -> { key = current.toString().uppercase(); current.clear() }
                    char == ';' -> { key?.let { fields.putIfAbsent(it, current.toString()) }; key = null; current.clear() }
                    else -> current.append(char)
                }
                index++
            }
            val name = fields["S"]?.ifEmpty { null } ?: return null
            return WifiQr(name.removeSurrounding("\""), fields["P"]?.ifEmpty { null }, fields["T"]?.ifEmpty { null } ?: "nopass", fields["H"].equals("true", ignoreCase = true))
        }
    }
}

enum class ShellAccess { UNSUPPORTED, MISSING, STOPPED, DENIED, READY }

/** Redes salvas pelo Shizuku, um app que empresta a outros o mesmo acesso que o cabo USB dá a um computador. */
class SavedWifi(private val context: Context) {

    fun access(): ShellAccess = when {
        Build.VERSION.SDK_INT < 30 -> ShellAccess.UNSUPPORTED
        Shizuku.pingBinder() && Shizuku.isPreV11() -> ShellAccess.STOPPED
        Shizuku.pingBinder() -> if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) ShellAccess.READY else ShellAccess.DENIED
        isInstalled() -> ShellAccess.STOPPED
        else -> ShellAccess.MISSING
    }

    private fun isInstalled() = try {
        context.packageManager.getPackageInfo(SHIZUKU, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    suspend fun networks(): List<SavedNetwork> = use { shell -> SavedNetwork.parse(shell.networks()).sortedBy { it.name.lowercase() } }

    suspend fun password(id: Int): String? = use { it.password(id)?.let(SavedNetwork::plainPassword) }

    suspend fun forget(id: Int): Boolean = use { it.forget(id) }

    /** O processo com acesso maior existe só enquanto a operação dura. */
    private suspend fun <T> use(block: (IWifiShell) -> T): T {
        val arguments = Shizuku.UserServiceArgs(ComponentName(context.packageName, WifiShell::class.java.name)).daemon(false).processNameSuffix("wifi").version(VERSION)
        var connection: ServiceConnection? = null
        try {
            val binder = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine { waiting ->
                    connection = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                            if (waiting.isActive) waiting.resume(service)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) = Unit
                    }.also { Shizuku.bindUserService(arguments, it) }
                }
            }
            if (binder == null || !binder.pingBinder()) throw IOException("O Shizuku não respondeu. Abra o app dele e veja se está em execução.")
            return block(IWifiShell.Stub.asInterface(binder))
        } catch (error: RemoteException) {
            throw IOException("O Shizuku parou no meio da leitura.", error)
        } catch (error: IllegalStateException) {
            throw IOException("O Shizuku não respondeu. Abra o app dele e veja se está em execução.", error)
        } finally {
            connection?.let { bound -> runCatching { Shizuku.unbindUserService(arguments, bound, true) } }
        }
    }

    companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"
        /** Mude quando o WifiShell mudar, para o Shizuku trocar o processo antigo. */
        private const val VERSION = 1
    }
}
