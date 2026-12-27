package com.lucasrennok.cleaner.core.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class OpenPort(val port: Int, val service: String, val warning: String? = null)

data class DeviceDetails(
    val address: String,
    val responseMillis: Long?,
    val kind: String?,
    val names: List<String>,
    val manufacturer: String?,
    val model: String?,
    val serial: String?,
    val macAddress: String?,
    val system: String?,
    val pageTitle: String?,
    val pageUrl: String?,
    val ports: List<OpenPort>
) {
    val hasDetails: Boolean get() = names.isNotEmpty() || manufacturer != null || model != null || ports.isNotEmpty()
}

/**
 * Pergunta a um aparelho da rede local o que ele mesmo anuncia: portas comuns, página, UPnP, NetBIOS e mDNS.
 * Não tenta senha nem falha nenhuma. As respostas vêm de outro aparelho, então têm limite de tamanho e são só texto.
 */
class DeviceProbe(private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(32)) {

    suspend fun probe(own: String, address: String, isRouter: Boolean): DeviceDetails = coroutineScope {
        require(address in LanScanner.neighbours(own)) { "Só aparelhos da rede local." }
        val target = InetAddress.getByName(address)
        val ports = KNOWN_PORTS.map { known -> async(dispatcher) { known.takeIf { isOpen(target, it.port) } } }
        val time = async(dispatcher) { responseTime(target) }
        val upnp = async(dispatcher) { quietly { upnp(target) } }
        val netbios = async(dispatcher) { quietly { ask(target, 137, NetBios.query())?.let(NetBios::parse) } }
        val mdns = async(dispatcher) { quietly { ask(target, 5353, MiniDns.reverseQuery(address))?.let(MiniDns::firstName) } }
        val dns = async(dispatcher) { target.canonicalHostName.takeIf { it != address } }

        val open = ports.awaitAll().filterNotNull()
        val webPort = open.firstOrNull { it.port in WEB_PORTS }?.port
        val page = webPort?.let { port -> async(dispatcher) { quietly { http(target, port, "/") } } }?.await()
        val device = upnp.await()
        val windows = netbios.await()
        val names = listOfNotNull(device?.name, windows?.name, mdns.await()?.removeSuffix(".local"), dns.await()).map(::plain).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        DeviceDetails(
            address = address, responseMillis = time.await(),
            kind = guess(open.mapTo(HashSet()) { it.port }, windows != null, isRouter, (names + listOfNotNull(device?.manufacturer, device?.model, device?.type)).joinToString(" ")),
            names = names, manufacturer = device?.manufacturer?.let(::plain), model = device?.model?.let(::plain), serial = device?.serial?.let(::plain), macAddress = windows?.mac,
            system = (device?.server ?: page?.header("server"))?.let(::plain),
            pageTitle = page?.let { TITLE.find(it.body)?.groupValues?.get(1) }?.let(::plain)?.ifEmpty { null },
            pageUrl = webPort?.let { if (it == 80) "http://$address" else "http://$address:$it" } ?: if (open.any { it.port == 443 }) "https://$address" else null,
            ports = open
        )
    }

    private fun isOpen(target: InetAddress, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(target, port), TIMEOUT) }
        true
    } catch (_: IOException) {
        false
    }

    private fun responseTime(target: InetAddress): Long? {
        val start = System.nanoTime()
        return if (quietly { target.isReachable(1000) } == true) (System.nanoTime() - start) / 1_000_000 else null
    }

    private fun ask(target: InetAddress, port: Int, question: ByteArray): ByteArray? = DatagramSocket().use { socket ->
        socket.soTimeout = 1500
        socket.send(DatagramPacket(question, question.size, target, port))
        receiveFrom(socket, target)
    }

    /** Ignora respostas de outros aparelhos: o endereço é a única coisa que liga a resposta à pergunta. */
    private fun receiveFrom(socket: DatagramSocket, target: InetAddress): ByteArray? {
        val end = System.nanoTime() + 2_000_000_000
        val packet = DatagramPacket(ByteArray(4096), 4096)
        while (System.nanoTime() < end) {
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                return null
            }
            if (packet.address == target) return packet.data.copyOf(packet.length)
            packet.length = 4096
        }
        return null
    }

    private fun upnp(target: InetAddress): UpnpDevice? {
        val answer = DatagramSocket().use { socket ->
            socket.soTimeout = 1500
            val question = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: upnp:rootdevice\r\n\r\n".toByteArray()
            socket.send(DatagramPacket(question, question.size, InetAddress.getByName("239.255.255.250"), 1900))
            socket.send(DatagramPacket(question, question.size, target, 1900))
            receiveFrom(socket, target)
        } ?: return null
        val response = HttpAnswer.parse(answer)
        val location = try {
            URI(response.header("location") ?: return UpnpDevice(server = response.header("server")))
        } catch (_: URISyntaxException) {
            return null
        }
        // Um aparelho não pode mandar o app buscar um endereço em outro lugar.
        if (location.scheme != "http" || location.host != target.hostAddress) return UpnpDevice(server = response.header("server"))
        val path = location.rawPath.orEmpty().ifEmpty { "/" } + (location.rawQuery?.let { "?$it" } ?: "")
        val description = http(target, if (location.port == -1) 80 else location.port, path).body
        return UpnpDevice.parse(description, response.header("server"))
    }

    /** Pedido simples por socket. Lê no máximo 64 KB e não segue redirecionamento. */
    private fun http(target: InetAddress, port: Int, path: String): HttpAnswer = Socket().use { socket ->
        socket.connect(InetSocketAddress(target, port), 1000)
        socket.soTimeout = 1500
        socket.getOutputStream().write("GET $path HTTP/1.0\r\nHost: ${target.hostAddress}\r\nConnection: close\r\n\r\n".toByteArray())
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        val end = System.nanoTime() + 4_000_000_000
        try {
            while (output.size() < 64 * 1024 && System.nanoTime() < end) {
                val size = socket.getInputStream().read(buffer)
                if (size < 0) break
                output.write(buffer, 0, size)
            }
        } catch (_: SocketTimeoutException) {
            // O que já chegou costuma bastar.
        }
        HttpAnswer.parse(output.toByteArray())
    }

    private fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    companion object {
        private const val TIMEOUT = 700
        private val WEB_PORTS = setOf(80, 8080, 5000)
        private val TITLE = Regex("<title[^>]*>([^<]{1,200})", RegexOption.IGNORE_CASE)

        private val KNOWN_PORTS = listOf(
            OpenPort(21, "Transferência de arquivos (FTP)", "O FTP não cifra nada, nem a senha."),
            OpenPort(22, "Acesso remoto (SSH)"),
            OpenPort(23, "Acesso remoto antigo (Telnet)", "O Telnet não cifra nada e é a porta preferida de ataques a câmeras e roteadores. Desligue no aparelho."),
            OpenPort(53, "Servidor de nomes (DNS)"),
            OpenPort(80, "Página do aparelho"),
            OpenPort(443, "Página segura do aparelho"),
            OpenPort(445, "Compartilhamento de arquivos (SMB)"),
            OpenPort(554, "Câmera ou vídeo ao vivo (RTSP)"),
            OpenPort(631, "Impressora (IPP)"),
            OpenPort(1883, "Casa inteligente (MQTT)"),
            OpenPort(3389, "Área de trabalho remota do Windows", "Só deixe ligada se você usa."),
            OpenPort(5000, "Página ou serviço do aparelho"),
            OpenPort(5555, "Depuração do Android pela rede (ADB)", "Quem estiver na rede pode tentar controlar este aparelho. Desligue a depuração sem fio."),
            OpenPort(5900, "Controle remoto (VNC)", "Só deixe ligado se você usa, e com senha."),
            OpenPort(7000, "AirPlay"),
            OpenPort(8008, "Google Cast"),
            OpenPort(8009, "Google Cast"),
            OpenPort(8080, "Página do aparelho"),
            OpenPort(9100, "Impressora"),
            OpenPort(32400, "Servidor Plex"),
            OpenPort(62078, "Sincronização do iPhone ou iPad")
        )

        fun guess(ports: Set<Int>, windows: Boolean, isRouter: Boolean, text: String): String? {
            fun has(vararg words: String) = words.any { text.contains(it, ignoreCase = true) }
            return when {
                isRouter || has("InternetGatewayDevice", "router", "roteador") -> "Roteador"
                9100 in ports || 631 in ports && 445 !in ports || has("printer") -> "Impressora"
                554 in ports || has("camera", "ipcam") -> "Câmera"
                8009 in ports || has("MediaRenderer", " tv", "chromecast", "roku") -> "TV ou aparelho de mídia"
                62078 in ports || has("iphone", "ipad") -> "iPhone ou iPad"
                has("android", "galaxy", "redmi", "xiaomi") || 5555 in ports -> "Celular ou aparelho Android"
                windows || 3389 in ports || 445 in ports -> "Computador ou servidor de arquivos"
                else -> null
            }
        }

        /** Texto vindo de outro aparelho: uma linha, curto e sem caracteres de controle. */
        fun plain(text: String): String = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(120)
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
    }
}

class HttpAnswer(private val headers: Map<String, String>, val body: String) {
    fun header(name: String): String? = headers[name]

    companion object {
        fun parse(bytes: ByteArray): HttpAnswer {
            val text = bytes.toString(Charsets.UTF_8)
            val split = text.indexOf("\r\n\r\n").let { if (it < 0) text.length else it }
            val headers = text.substring(0, split).lines().drop(1).filter { ':' in it }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            return HttpAnswer(headers, text.substring(minOf(split + 4, text.length)))
        }
    }
}

data class UpnpDevice(val name: String? = null, val manufacturer: String? = null, val model: String? = null, val type: String? = null, val server: String? = null, val serial: String? = null) {
    companion object {
        /** Busca só as etiquetas necessárias, sem um leitor de XML completo e sem entidades externas. */
        fun parse(xml: String, server: String?): UpnpDevice {
            fun tag(name: String) = Regex("<$name>([^<]{1,200})</$name>").find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
            val model = listOfNotNull(tag("modelName"), tag("modelNumber")).distinct().joinToString(" ").ifEmpty { null }
            return UpnpDevice(tag("friendlyName"), tag("manufacturer"), model, tag("deviceType"), server, tag("serialNumber"))
        }
    }
}

/** Nome do computador na rede Windows. A resposta também traz o endereço físico, que o Android não mostra. */
object NetBios {
    class Answer(val name: String?, val mac: String?)

    fun query(): ByteArray = byteArrayOf(0x4d, 0x43, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20) +
        "CKAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA".toByteArray() + byteArrayOf(0, 0, 0x21, 0, 1)

    fun parse(data: ByteArray): Answer? {
        val start = 56
        if (data.size <= start) return null
        val count = data[start].toInt() and 0xff
        val end = start + 1 + count * 18
        if (data.size < end) return null
        val name = (0 until count).firstNotNullOfOrNull { index ->
            val at = start + 1 + index * 18
            val isGroup = data[at + 16].toInt() and 0x80 != 0
            if (data[at + 15].toInt() == 0 && !isGroup) String(data, at, 15, Charsets.ISO_8859_1).trim() else null
        }
        val mac = if (data.size >= end + 6) data.copyOfRange(end, end + 6) else null
        return Answer(name, mac?.takeIf { bytes -> bytes.any { it.toInt() != 0 } }?.joinToString(":") { "%02X".format(it) })
    }
}

/** O mínimo de DNS para perguntar o nome de um endereço por mDNS. */
object MiniDns {
    fun reverseQuery(address: String): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        (address.split('.').reversed() + listOf("in-addr", "arpa")).forEach { label ->
            output.write(label.length)
            output.write(label.toByteArray())
        }
        output.write(byteArrayOf(0, 0, 12, 0, 1))
        return output.toByteArray()
    }

    /** O primeiro nome (PTR) da resposta, ou null se ela estiver errada. */
    fun firstName(data: ByteArray): String? = try {
        parse(data)
    } catch (_: IndexOutOfBoundsException) {
        null
    }

    private fun parse(data: ByteArray): String? {
        var position = 12
        repeat(short(data, 4)) { position = skipName(data, position) + 4 }
        repeat(short(data, 6)) {
            position = skipName(data, position)
            val type = short(data, position)
            val length = short(data, position + 8)
            position += 10
            if (type == 12) return readName(data, position)
            position += length
        }
        return null
    }

    private fun short(data: ByteArray, at: Int) = (data[at].toInt() and 0xff shl 8) or (data[at + 1].toInt() and 0xff)

    private fun skipName(data: ByteArray, start: Int): Int {
        var position = start
        while (true) {
            val length = data[position].toInt() and 0xff
            if (length == 0) return position + 1
            if (length >= 0xc0) return position + 2
            position += length + 1
        }
    }

    private fun readName(data: ByteArray, start: Int): String? {
        val labels = ArrayList<String>()
        var position = start
        // O nome pode apontar para outro trecho da mensagem; o limite evita um laço sem fim.
        repeat(64) {
            val length = data[position].toInt() and 0xff
            when {
                length == 0 -> return labels.joinToString(".").ifEmpty { null }
                length >= 0xc0 -> position = short(data, position) and 0x3fff
                else -> {
                    labels += String(data, position + 1, length, Charsets.UTF_8)
                    position += length + 1
                }
            }
        }
        return null
    }
}
