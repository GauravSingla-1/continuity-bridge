package dev.continuitybridge.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import dev.continuitybridge.ble.ReassembledMessage
import dev.continuitybridge.core.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * Zero-config local Wi-Fi control & sync transport alongside BLE.
 * - Advertises via Android NSD/Bonjour (`_continuitybridge._tcp.`) AND responds to UDP probes
 *   so Mac and Galaxy auto-connect in <1s on any shared Wi-Fi without Bluetooth pairing.
 * - Uses simple length-prefixed framing carrying the exact same MsgType + TLV payloads as BLE:
 *   `[1B channel][1B msgType][4B big-endian length][payload]`.
 */
class WifiLinkServer(
    private val context: Context,
    private val deviceNameProvider: () -> String,
    private val deviceIdProvider: () -> String,
    private val listener: Listener
) {
    interface Listener {
        fun onWifiLinkStateChanged(connected: Boolean, peerName: String?, peerAddress: String?)
        fun onWifiControlCommand(message: ReassembledMessage)
        fun onWifiSyncMessage(message: ReassembledMessage)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val clientLock = Any()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var clientSocket: Socket? = null
    @Volatile private var clientOut: DataOutputStream? = null
    @Volatile private var running = false

    private var acceptJob: Job? = null
    private var clientJob: Job? = null
    private var udpJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null

    val isConnected: Boolean
        get() = clientSocket?.let { it.isConnected && !it.isClosed } == true

    val listeningPort: Int
        get() = serverSocket?.localPort ?: 0

    fun start(): Boolean {
        if (running) return true
        val server = runCatching { ServerSocket(0) }.getOrElse { err ->
            Log.e(TAG, "Failed to bind Wi-Fi TCP server", err)
            return false
        }
        serverSocket = server
        running = true
        val port = server.localPort
        Log.i(TAG, "WifiLinkServer listening on TCP port $port")

        registerNsd(port)
        startUdpDiscoveryResponder(port)
        startAcceptLoop(server)
        return true
    }

    fun stop() {
        running = false
        unregisterNsd()
        acceptJob?.cancel()
        acceptJob = null
        clientJob?.cancel()
        clientJob = null
        udpJob?.cancel()
        udpJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        closeClient(notifyListener = true)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    /** Immediately tears down any active/half-open client socket (e.g. when Wi-Fi powers off). */
    fun disconnectClient() {
        closeClient(notifyListener = true)
    }

    /** Re-registers NSD discovery cleanly after Wi-Fi reconnect or post-boot network availability. */
    fun refreshDiscovery() {
        val port = serverSocket?.localPort ?: return
        if (!running) return
        unregisterNsd()
        registerNsd(port)
    }

    suspend fun sendControlEvent(msgType: Byte, payload: ByteArray): Boolean =
        sendFrame(ProtocolConstants.WireChannel.CONTROL, msgType, payload)

    suspend fun sendSyncFrame(msgType: Byte, payload: ByteArray): Boolean =
        sendFrame(ProtocolConstants.WireChannel.SYNC, msgType, payload)

    private suspend fun sendFrame(channel: Byte, msgType: Byte, payload: ByteArray): Boolean =
        writeMutex.withLock {
            val out = clientOut ?: return false
            if (clientSocket?.isClosed != false) return false
            return runCatching {
                out.writeByte(channel.toInt())
                out.writeByte(msgType.toInt())
                out.writeInt(payload.size)
                if (payload.isNotEmpty()) {
                    out.write(payload)
                }
                out.flush()
                true
            }.onFailure { err ->
                Log.w(TAG, "Wi-Fi frame write failed: ${err.message}")
                closeClient(notifyListener = true)
            }.getOrDefault(false)
        }

    private fun startAcceptLoop(server: ServerSocket) {
        acceptJob = scope.launch {
            while (running && isActive && !server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                // Never block accept() on the previous client's read loop!
                // When Mac switches between Home Wi-Fi and Samsung Hotspot, accept the new
                // connection immediately and tear down any stale half-open previous socket.
                val previous = synchronized(clientLock) {
                    val old = clientSocket
                    clientSocket = socket
                    runCatching {
                        socket.tcpNoDelay = true
                        socket.keepAlive = true
                        socket.soTimeout = CLIENT_READ_TIMEOUT_MS
                    }
                    clientOut = runCatching {
                        DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    }.getOrNull()
                    old
                }
                if (previous != null && previous !== socket) {
                    runCatching { previous.close() }
                }
                clientJob?.cancel()
                clientJob = scope.launch {
                    handleClient(socket)
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "Mac"
        Log.i(TAG, "Mac connected over Wi-Fi from $remoteIp")
        listener.onWifiLinkStateChanged(connected = true, peerName = "Mac", peerAddress = remoteIp)

        runCatching {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            while (running && !socket.isClosed) {
                val channel = input.readByte()
                val msgType = input.readByte()
                val length = input.readInt()
                if (length < 0 || length > MAX_FRAME_BYTES) {
                    Log.w(TAG, "Invalid Wi-Fi frame length=$length; closing")
                    break
                }
                val payload = ByteArray(length)
                if (length > 0) {
                    input.readFully(payload)
                }
                val msg = ReassembledMessage(
                    version = ProtocolConstants.PROTOCOL_VERSION,
                    msgType = msgType,
                    msgId = 0,
                    payload = payload
                )
                when (channel) {
                    ProtocolConstants.WireChannel.CONTROL -> listener.onWifiControlCommand(msg)
                    ProtocolConstants.WireChannel.SYNC -> listener.onWifiSyncMessage(msg)
                }
            }
        }.onFailure { err ->
            if (running) {
                Log.i(TAG, "Mac Wi-Fi client ($remoteIp) disconnected: ${err.message}")
            }
        }

        val wasActive = synchronized(clientLock) {
            if (clientSocket === socket) {
                runCatching { clientOut?.close() }
                clientOut = null
                runCatching { socket.close() }
                clientSocket = null
                true
            } else {
                runCatching { socket.close() }
                false
            }
        }
        if (wasActive) {
            listener.onWifiLinkStateChanged(connected = false, peerName = null, peerAddress = null)
        }
    }

    private fun closeClient(notifyListener: Boolean = false) {
        val hadActive = synchronized(clientLock) {
            val active = clientSocket != null
            runCatching { clientOut?.close() }
            clientOut = null
            runCatching { clientSocket?.close() }
            clientSocket = null
            active
        }
        if (notifyListener && hadActive) {
            listener.onWifiLinkStateChanged(connected = false, peerName = null, peerAddress = null)
        }
    }

    private fun registerNsd(port: Int) {
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "ContinuityBridge-${deviceIdProvider().take(6)}"
                serviceType = ProtocolConstants.WIFI_NSD_SERVICE_TYPE
                setPort(port)
                setAttribute("name", deviceNameProvider())
                setAttribute("v", ProtocolConstants.PROTOCOL_VERSION.toString())
            }
            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    Log.i(TAG, "NSD registered: ${serviceInfo.serviceName} on port $port")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "NSD registration failed code=$errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    Log.d(TAG, "NSD unregistered")
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "NSD unregistration failed code=$errorCode")
                }
            }
            nsdRegistrationListener = regListener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        }.onFailure { err ->
            Log.w(TAG, "Unable to register NSD service: ${err.message}")
        }
    }

    private fun unregisterNsd() {
        val mgr = nsdManager ?: return
        val reg = nsdRegistrationListener ?: return
        runCatching { mgr.unregisterService(reg) }
        nsdRegistrationListener = null
    }

    private fun startUdpDiscoveryResponder(tcpPort: Int) {
        udpJob = scope.launch {
            val sock = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(ProtocolConstants.WIFI_DISCOVERY_UDP_PORT))
                }
            }.getOrElse { err ->
                Log.w(TAG, "UDP discovery bind skipped: ${err.message}")
                return@launch
            }
            udpSocket = sock
            val buf = ByteArray(256)
            Log.i(TAG, "UDP discovery responder active on port ${ProtocolConstants.WIFI_DISCOVERY_UDP_PORT}")
            while (running && isActive && !sock.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                val ok = runCatching { sock.receive(packet); true }.getOrDefault(false)
                if (!ok) break
                val text = String(packet.data, 0, packet.length, StandardCharsets.UTF_8).trim()
                if (text.startsWith(ProtocolConstants.WIFI_DISCOVERY_PROBE)) {
                    val localIp = findLocalIpv4Address(peerAddress = packet.address) ?: continue
                    val safeName = deviceNameProvider().replace('|', ' ')
                    val reply = "CONTINUITY_BRIDGE_HERE|$localIp|$tcpPort|$safeName".toByteArray(StandardCharsets.UTF_8)
                    val resp = DatagramPacket(reply, reply.size, packet.address, packet.port)
                    runCatching { sock.send(resp) }
                }
            }
        }
    }

    private fun findLocalIpv4Address(peerAddress: java.net.InetAddress? = null): String? {
        val peerBytes = (peerAddress as? Inet4Address)?.address
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        var preferred: String? = null
        var secondary: String? = null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            if (!isLocalLanInterface(name)) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue
                    val bytes = addr.address
                    if (peerBytes != null &&
                        bytes.size == 4 && peerBytes.size == 4 &&
                        bytes[0] == peerBytes[0] && bytes[1] == peerBytes[1] && bytes[2] == peerBytes[2]
                    ) {
                        return ip
                    }
                    if (preferred == null && (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan"))) {
                        preferred = ip
                    } else if (secondary == null) {
                        secondary = ip
                    }
                }
            }
        }
        return preferred ?: secondary
    }

    private fun isLocalLanInterface(name: String): Boolean =
        name.startsWith("wlan") ||
            name.startsWith("wlp") ||
            name.startsWith("swlan") ||
            name.startsWith("ap") ||
            name.startsWith("eth") ||
            name.startsWith("rndis") ||
            name.startsWith("usb") ||
            name.startsWith("en")

    companion object {
        private const val TAG = "WifiLinkServer"
        private const val MAX_FRAME_BYTES = 64 * 1024
        private const val CLIENT_READ_TIMEOUT_MS = 8_000
    }
}
