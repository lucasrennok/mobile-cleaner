package com.lucasrennok.cleaner.core.net

import android.content.Context
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

enum class WifiSecurity(val label: String, val isSafe: Boolean) {
    OPEN("rede aberta, sem senha", false),
    WEP("proteção WEP, quebrada há anos", false),
    WPA2("WPA2", true),
    WPA3("WPA3", true),
    ENTERPRISE("proteção corporativa", true),
    UNKNOWN("proteção desconhecida", false);

    companion object {
        /** Null quando não há Wi-Fi. */
        fun current(context: Context): WifiSecurity? {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return null
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
            if (Build.VERSION.SDK_INT < 31) return UNKNOWN
            // Atrás de uma VPN, as capacidades não trazem o Wi-Fi: usa a leitura direta.
            @Suppress("DEPRECATION")
            val info = capabilities.transportInfo as? WifiInfo ?: context.getSystemService(WifiManager::class.java)?.connectionInfo
            return of(info?.currentSecurityType ?: -1)
        }

        fun of(type: Int): WifiSecurity = when (type) {
            0, 6 -> OPEN // OPEN e OWE: OWE cifra, mas qualquer um entra.
            1 -> WEP
            2 -> WPA2
            4 -> WPA3
            3, 5, 9 -> ENTERPRISE
            else -> UNKNOWN
        }
    }
}

data class NetworkSummary(
    val kind: String,
    val address: String?,
    val gateway: String?,
    val dns: List<String>,
    val privateDns: Boolean,
    val wifiSecurity: WifiSecurity?,
    val prefixLength: Int?
)

data class LanDevice(val address: String, val name: String?, val role: String?)

class NetworkReader(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    fun summary(): NetworkSummary? {
        val network = connectivity.activeNetwork ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        val link = connectivity.getLinkProperties(network)
        val own = link?.ownAddress()
        return NetworkSummary(
            kind = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Dados móveis"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Cabo de rede"
                else -> "Outra"
            },
            address = own?.first?.hostAddress,
            gateway = link?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress,
            dns = link?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
            privateDns = link?.isPrivateDnsActive == true,
            wifiSecurity = WifiSecurity.current(context),
            prefixLength = own?.second
        )
    }

    fun usbDevices(): List<String> = context.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty()
        .map { listOfNotNull(it.manufacturerName, it.productName).joinToString(" ").ifBlank { "Dispositivo USB sem nome" } }

    private fun LinkProperties.ownAddress() = linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }?.let { it.address to it.prefixLength }
}

/** Procura aparelhos só na rede local do usuário. */
class LanScanner(private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(48)) {

    suspend fun scan(own: String, gateway: String?, onProgress: (Int) -> Unit = {}): List<LanDevice> = coroutineScope {
        val done = java.util.concurrent.atomic.AtomicInteger()
        neighbours(own).map { address ->
            async(dispatcher) {
                val found = if (address == own || isAlive(address)) {
                    LanDevice(address, nameOf(address), roleOf(address, own, gateway))
                } else {
                    null
                }
                onProgress(done.incrementAndGet())
                found
            }
        }.awaitAll().filterNotNull()
    }

    private fun roleOf(address: String, own: String, gateway: String?) = when (address) {
        own -> "Este celular"
        gateway -> "Roteador"
        else -> null
    }

    private fun isAlive(address: String): Boolean {
        val target = InetAddress.getByName(address)
        if (runCatching { target.isReachable(TIMEOUT) }.getOrDefault(false)) return true
        return PORTS.any { port ->
            try {
                Socket().use { it.connect(InetSocketAddress(target, port), TIMEOUT) }
                true
            } catch (error: java.net.ConnectException) {
                // "Recusado" vem do próprio aparelho, então ele existe. "Sem rota" não.
                error.message.orEmpty().contains("ECONNREFUSED")
            } catch (_: java.io.IOException) {
                false
            }
        }
    }

    private fun nameOf(address: String): String? =
        InetAddress.getByName(address).canonicalHostName.takeIf { it != address }

    companion object {
        private const val TIMEOUT = 350
        private val PORTS = listOf(80, 443, 7, 445)

        /** Os 254 endereços do mesmo bloco /24. Vazio se o endereço não for de rede particular. */
        fun neighbours(own: String): List<String> {
            val parts = own.split('.').mapNotNull { it.toIntOrNull()?.takeIf { part -> part in 0..255 } }
            if (parts.size != 4) return emptyList()
            val isPrivate = parts[0] == 10 || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168)
            if (!isPrivate) return emptyList()
            val prefix = parts.take(3).joinToString(".")
            return (1..254).map { "$prefix.$it" }
        }
    }
}
