package com.lucasrennok.cleaner.core.net

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.net.wifi.WifiConfiguration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import androidx.annotation.Keep
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess
import org.json.JSONArray
import org.json.JSONObject

/**
 * Roda em outro processo, com o usuário "shell" que o Shizuku empresta. Só ele pode ler as redes salvas:
 * o Android não entrega essa lista a apps comuns. Aqui não há Context, por isso o serviço é chamado direto.
 */
@Keep
@Suppress("DEPRECATION")
@SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi")
class WifiShell : IWifiShell.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun networks(): String {
        val result = JSONArray()
        configured().groupBy { it.networkId }.forEach { (id, versions) ->
            val first = versions.first()
            result.put(
                JSONObject().put("id", id).put("ssid", first.SSID).put("hidden", first.hiddenSSID)
                    // A mesma rede pode aparecer duas vezes, uma em WPA2 e outra em WPA3.
                    .put("security", JSONArray(versions.map(::securityOf).distinct()))
                    .put("bssid", first.BSSID ?: JSONObject.NULL)
                    .put("hasPassword", versions.any { passwordOf(it) != null })
                    .put("uses", field(first, "numAssociation") ?: 0)
                    .put("creator", field(first, "creatorName") ?: JSONObject.NULL)
                    .put("autojoin", field(first, "allowAutojoin") ?: true)
                    .put("randomMac", (field(first, "macRandomizationSetting") as? Int ?: 0) != 0)
            )
        }
        return result.toString()
    }

    override fun password(id: Int): String? = configured().filter { it.networkId == id }.firstNotNullOfOrNull(::passwordOf)

    override fun forget(id: Int): Boolean {
        val process = ProcessBuilder("cmd", "wifi", "forget-network", "$id").redirectErrorStream(true).start()
        process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        return configured().none { it.networkId == id }
    }

    private fun configured(): List<WifiConfiguration> {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "wifi") as IBinder
        val service = Class.forName("android.net.wifi.IWifiManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        // Os parâmetros mudam entre versões do Android: o pacote, depois a etiqueta e, no 13, quem está pedindo.
        val method = Class.forName("android.net.wifi.IWifiManager").methods.first { it.name == "getPrivilegedConfiguredNetworks" }
        var isPackage = true
        val arguments = method.parameterTypes.map { type ->
            when (type) {
                String::class.java -> if (isPackage) SHELL.also { isPackage = false } else null
                Bundle::class.java -> attribution()
                else -> null
            }
        }
        val result = try {
            method.invoke(service, *arguments.toTypedArray())
        } catch (error: InvocationTargetException) {
            throw SecurityException(error.targetException.message)
        }
        val list = result?.javaClass?.getMethod("getList")?.invoke(result) as? List<*>
        return list.orEmpty().filterIsInstance<WifiConfiguration>()
    }

    private fun attribution() = Bundle().apply {
        if (Build.VERSION.SDK_INT >= 31) putParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE", AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build())
    }

    private fun passwordOf(network: WifiConfiguration): String? =
        listOfNotNull(network.preSharedKey, network.wepKeys?.getOrNull(network.wepTxKeyIndex.coerceAtLeast(0))).firstOrNull { it.isNotEmpty() && it != "*" }

    private fun securityOf(network: WifiConfiguration): String {
        val keys = network.allowedKeyManagement
        return when {
            keys.get(WifiConfiguration.KeyMgmt.SAE) -> "WPA3"
            keys.get(WifiConfiguration.KeyMgmt.OWE) -> "OWE"
            keys.get(WifiConfiguration.KeyMgmt.WPA_EAP) || keys.get(WifiConfiguration.KeyMgmt.IEEE8021X) || keys.get(WifiConfiguration.KeyMgmt.SUITE_B_192) -> "EAP"
            keys.get(WifiConfiguration.KeyMgmt.WPA_PSK) || network.preSharedKey != null -> "WPA2"
            network.wepKeys?.any { it != null } == true -> "WEP"
            else -> "OPEN"
        }
    }

    private fun field(network: WifiConfiguration, name: String): Any? = runCatching { WifiConfiguration::class.java.getField(name).get(network) }.getOrNull()

    private companion object {
        const val SHELL = "com.android.shell"
    }
}
