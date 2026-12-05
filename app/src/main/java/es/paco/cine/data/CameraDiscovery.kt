package es.paco.cine.data

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID

/**
 * Busca cámaras Tapo en la red de casa de dos formas:
 * 1) preguntando por ONVIF (las Tapo responden cuando tienen creada la "Cuenta de la cámara");
 * 2) probando qué aparatos tienen abiertos los puertos de vídeo (554) u ONVIF (2020).
 */
object CameraDiscovery {
    suspend fun find(context: Context, repo: Repository): List<String> = coroutineScope {
        val onvif = async(Dispatchers.IO) { runCatching { wsDiscovery(context) }.getOrDefault(emptyList()) }
        val rtsp = async { repo.hostsWithPort(554, 1200) }
        val onvifPort = async { repo.hostsWithPort(2020, 1200) }
        (onvif.await() + rtsp.await() + onvifPort.await()).distinct().sortedBy { ip -> ip.substringAfterLast('.').toIntOrNull() ?: 0 }
    }

    private suspend fun wsDiscovery(context: Context): List<String> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("cine-camaras").apply { setReferenceCounted(false); acquire() }
        val found = mutableSetOf<String>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 1500
                val probe = """<?xml version="1.0" encoding="UTF-8"?>
<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<e:Header><w:MessageID>uuid:${UUID.randomUUID()}</w:MessageID><w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To><w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>
<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>""".toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(probe, probe.size, group, 3702)) }
                val buf = ByteArray(16_384)
                val end = System.currentTimeMillis() + 4000
                while (System.currentTimeMillis() < end) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                        packet.address?.hostAddress?.let { found += it }
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
            }
        } finally {
            runCatching { lock.release() }
        }
        found.toList()
    }
}
