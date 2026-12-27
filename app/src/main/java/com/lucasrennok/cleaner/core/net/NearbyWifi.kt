package com.lucasrennok.cleaner.core.net

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

enum class WifiType(val label: String, val isSafe: Boolean) {
    OPEN("Aberta, sem senha", false),
    OWE("Aberta com criptografia (OWE)", true),
    WEP("WEP, quebrada há anos", false),
    WPA("WPA, antiga e fraca", false),
    WPA2("WPA2", true),
    WPA2_WPA3("WPA2 e WPA3", true),
    WPA3("WPA3", true),
    ENTERPRISE("Corporativa (WPA-EAP)", true);

    val needsPassword: Boolean get() = this == WPA || this == WPA2 || this == WPA2_WPA3 || this == WPA3

    companion object {
        /** Lê o texto do Android, como "[WPA2-PSK-CCMP][RSN-PSK+SAE-CCMP][WPS][ESS]". */
        fun of(capabilities: String): WifiType = when {
            "EAP" in capabilities -> ENTERPRISE
            "SAE" in capabilities -> if ("PSK" in capabilities) WPA2_WPA3 else WPA3
            "WPA2-PSK" in capabilities || "RSN-PSK" in capabilities -> WPA2
            "PSK" in capabilities -> WPA
            "WEP" in capabilities -> WEP
            "OWE" in capabilities -> OWE
            else -> OPEN
        }
    }
}

/** O que o roteador anuncia sobre si no bloco WPS, junto com o nome da rede. */
data class WpsInfo(
    val deviceName: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val configured: Boolean? = null,
    val locked: Boolean = false,
    val methods: List<String> = emptyList()
) {
    companion object {
        private val HEADER = byteArrayOf(0x00, 0x50, 0xf2.toByte(), 0x04)
        private const val VENDOR = 221

        /** [elements]: número e conteúdo de cada bloco do anúncio. Um bloco WPS grande pode vir partido em vários. */
        fun parse(elements: List<Pair<Int, ByteArray>>): WpsInfo? {
            val parts = elements.filter { (id, bytes) -> id == VENDOR && bytes.size > 4 && bytes.copyOf(4).contentEquals(HEADER) }
            if (parts.isEmpty()) return null
            val data = ByteArrayOutputStream().apply { parts.forEach { (_, bytes) -> write(bytes, 4, bytes.size - 4) } }.toByteArray()
            fun number(at: Int) = (data[at].toInt() and 0xff shl 8) or (data[at + 1].toInt() and 0xff)
            val fields = HashMap<Int, ByteArray>()
            var position = 0
            while (position + 4 <= data.size) {
                val size = number(position + 2)
                if (position + 4 + size > data.size) break
                fields[number(position)] = data.copyOfRange(position + 4, position + 4 + size)
                position += 4 + size
            }
            // Muitos roteadores mandam o campo vazio, com zeros ou com um espaço.
            fun text(id: Int) = fields[id]?.toString(Charsets.UTF_8)?.filterNot { it.isISOControl() }?.trim()?.takeIf { value -> value.any { it.isLetterOrDigit() } }
            val methods = fields[0x1008]?.takeIf { it.size == 2 }?.let { (it[0].toInt() and 0xff shl 8) or (it[1].toInt() and 0xff) } ?: 0
            return WpsInfo(
                deviceName = text(0x1011), manufacturer = text(0x1021),
                model = listOfNotNull(text(0x1023), text(0x1024)).distinct().joinToString(" ").ifEmpty { null },
                serial = text(0x1042), configured = fields[0x1044]?.firstOrNull()?.let { it.toInt() == 2 }, locked = fields[0x1057]?.firstOrNull()?.toInt() == 1,
                methods = buildList {
                    if (methods and 0x0080 != 0) add("botão no roteador")
                    if (methods and 0x0004 != 0) add("PIN da etiqueta")
                    if (methods and 0x0008 != 0) add("PIN na tela")
                    if (methods and 0x0100 != 0) add("PIN digitado no roteador")
                }
            )
        }
    }
}

data class NearbyNetwork(
    val name: String,
    val bssid: String,
    val type: WifiType,
    val hasWps: Boolean,
    val wps: WpsInfo?,
    /** Força do sinal em dBm: quanto mais perto de zero, mais forte. */
    val level: Int,
    val frequency: Int,
    val width: String?,
    val standard: String?,
    val seenAt: Long
) {
    val isHidden: Boolean get() = name.isEmpty()
    val title: String get() = name.ifEmpty { "Rede escondida" }
    val signal: Int get() = signalOf(level)
    val bars: Int get() = when { signal >= 75 -> 4; signal >= 50 -> 3; signal >= 25 -> 2; else -> 1 }
    val band: String get() = when { frequency < 3000 -> "2,4 GHz"; frequency < 5925 -> "5 GHz"; frequency < 7200 -> "6 GHz"; else -> "60 GHz" }
    val channel: Int get() = channelOf(frequency)

    companion object {
        /** -50 dBm ou mais é sinal cheio, -100 é nada. */
        fun signalOf(level: Int): Int = ((level + 100) * 2).coerceIn(0, 100)

        fun channelOf(frequency: Int): Int = when (frequency) {
            2484 -> 14
            in 2412..2472 -> (frequency - 2407) / 5
            in 5000..5924 -> (frequency - 5000) / 5
            in 5925..7125 -> (frequency - 5950) / 5
            else -> 0
        }
    }
}

enum class WifiSort(val label: String) { NEAREST("Mais perto"), NAME("Nome") }

fun List<NearbyNetwork>.select(search: String, onlyWps: Boolean, onlyOpen: Boolean, sort: WifiSort): List<NearbyNetwork> {
    val text = search.trim()
    val chosen = filter { network ->
        (text.isEmpty() || network.title.contains(text, ignoreCase = true) || network.bssid.contains(text, ignoreCase = true)) &&
            (!onlyWps || network.hasWps) && (!onlyOpen || network.type == WifiType.OPEN)
    }
    return when (sort) {
        WifiSort.NEAREST -> chosen.sortedWith(compareByDescending<NearbyNetwork> { it.level }.thenBy { it.bssid })
        WifiSort.NAME -> chosen.sortedWith(compareBy<NearbyNetwork> { it.isHidden }.thenBy { it.name.lowercase() }.thenByDescending { it.level })
    }
}

enum class ScanProblem { PERMISSION, LOCATION_OFF, WIFI_OFF }

@Suppress("DEPRECATION")
class NearbyWifi(private val context: Context) {
    private val wifi = context.getSystemService(WifiManager::class.java)

    fun problem(): ScanProblem? = when {
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> ScanProblem.PERMISSION
        !context.getSystemService(LocationManager::class.java).isLocationEnabled -> ScanProblem.LOCATION_OFF
        !wifi.isWifiEnabled && !wifi.isScanAlwaysAvailable -> ScanProblem.WIFI_OFF
        else -> null
    }

    /** False quando o Android segura a busca: são quatro a cada dois minutos. A lista mostrada é a última. */
    fun requestScan(): Boolean = wifi.startScan()

    /** Avisa a cada busca terminada, do app ou do próprio sistema. */
    fun updates(): Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    /** O roteador em que o celular está conectado agora. */
    @SuppressLint("MissingPermission")
    fun connectedBssid(): String? = wifi.connectionInfo?.bssid?.takeIf { it != "02:00:00:00:00:00" }

    @SuppressLint("MissingPermission")
    fun results(): List<NearbyNetwork> = wifi.scanResults.orEmpty().map(::describe).distinctBy { it.bssid }

    private fun describe(result: ScanResult): NearbyNetwork {
        val wps = if (Build.VERSION.SDK_INT >= 30) {
            WpsInfo.parse(elementsOf(result).map { element -> element.id to element.bytes.let { buffer -> ByteArray(buffer.remaining()).also(buffer::get) } })
        } else {
            null
        }
        return NearbyNetwork(
            name = nameOf(result), bssid = result.BSSID.orEmpty(), type = WifiType.of(result.capabilities.orEmpty()), hasWps = wps != null || "[WPS" in result.capabilities.orEmpty(),
            wps = wps,
            level = result.level, frequency = result.frequency,
            width = when (result.channelWidth) {
                ScanResult.CHANNEL_WIDTH_20MHZ -> "20 MHz"
                ScanResult.CHANNEL_WIDTH_40MHZ -> "40 MHz"
                ScanResult.CHANNEL_WIDTH_80MHZ -> "80 MHz"
                ScanResult.CHANNEL_WIDTH_160MHZ -> "160 MHz"
                ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80 + 80 MHz"
                ScanResult.CHANNEL_WIDTH_320MHZ -> "320 MHz"
                else -> null
            },
            standard = if (Build.VERSION.SDK_INT >= 30) {
                when (result.wifiStandard) {
                    ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4 (802.11n)"
                    ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5 (802.11ac)"
                    ScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6 (802.11ax)"
                    ScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7 (802.11be)"
                    ScanResult.WIFI_STANDARD_LEGACY -> "Antigo (802.11a/b/g)"
                    else -> null
                }
            } else {
                null
            },
            seenAt = System.currentTimeMillis() - SystemClock.elapsedRealtime() + result.timestamp / 1000
        )
    }

    /** Uma rede vista sem nenhum bloco de dados faz o próprio Android falhar aqui, em vez de devolver uma lista vazia. */
    @RequiresApi(30)
    private fun elementsOf(result: ScanResult): List<ScanResult.InformationElement> = try {
        result.informationElements
    } catch (_: NullPointerException) {
        emptyList()
    }

    private fun nameOf(result: ScanResult): String {
        if (Build.VERSION.SDK_INT < 33) return result.SSID.orEmpty()
        return result.wifiSsid?.let { SavedNetwork.plain(it.toString()) }.orEmpty().trim('\u0000')
    }

    /** No Android 11 em diante, o próprio sistema mostra a rede e pede a confirmação. */
    fun connectIntent(network: NearbyNetwork, password: String): Intent? {
        if (Build.VERSION.SDK_INT < 30) return null
        return Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion(network, password)))
    }

    @RequiresApi(29)
    private fun suggestion(network: NearbyNetwork, password: String): WifiNetworkSuggestion {
        val builder = WifiNetworkSuggestion.Builder().setSsid(network.name)
        when (network.type) {
            WifiType.WPA3 -> builder.setWpa3Passphrase(password)
            WifiType.WPA, WifiType.WPA2, WifiType.WPA2_WPA3 -> builder.setWpa2Passphrase(password)
            WifiType.OWE -> builder.setIsEnhancedOpen(true)
            else -> Unit
        }
        return builder.build()
    }

    /** Android 9 e 10, que não têm a tela de confirmação. Devolve o que dizer ao usuário. */
    @SuppressLint("MissingPermission")
    @Throws(IOException::class)
    fun connectOld(network: NearbyNetwork, password: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val list = listOf(suggestion(network, password))
            wifi.removeNetworkSuggestions(list)
            if (wifi.addNetworkSuggestions(list) != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) throw IOException("O Android recusou a rede.")
            return "Aceite o aviso do Android para o celular entrar nessa rede."
        }
        val configuration = WifiConfiguration().apply {
            SSID = "\"${network.name}\""
            if (network.type.needsPassword) preSharedKey = "\"$password\"" else allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
        }
        val id = wifi.addNetwork(configuration)
        if (id < 0 || !wifi.enableNetwork(id, true)) throw IOException("O Android recusou a rede.")
        return "Conectando a ${network.name}."
    }

    companion object {
        /** Regras do próprio WPA: de 8 a 63 letras sem acento. */
        fun isValidPassword(password: String) = password.length in 8..63 && password.all { it in ' '..'~' }

        fun messageOf(resultCode: Int, data: Intent?): String? {
            if (resultCode != Activity.RESULT_OK || Build.VERSION.SDK_INT < 30) return null
            return when (data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)?.firstOrNull()) {
                Settings.ADD_WIFI_RESULT_SUCCESS -> "Rede salva. O celular vai se conectar."
                Settings.ADD_WIFI_RESULT_ALREADY_EXISTS -> "Essa rede já estava salva no celular."
                else -> "O Android não conseguiu salvar a rede."
            }
        }
    }
}
