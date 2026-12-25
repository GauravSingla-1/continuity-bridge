package dev.continuitybridge.sync

import android.util.Log
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ephemeral on-demand local HTTP data-plane server for payloads > 4 KB (images/files).
 * - Authenticated by a CSPRNG one-time token (`X-Continuity-Token`, constant-time verified).
 * - Encrypts payload body with AES-256-GCM (`AAD = token`) using the shared pairing secret.
 * - Immediately shuts down after a single transfer, explicit `LAN_HANDOFF_DONE`, or 30s idle timeout.
 */
class LanTransferServer(
    private val pairingSecret: ByteArray?,
    private val preferHotspotSubnet: () -> Boolean = { false },
    private val onProgress: (Float, String) -> Unit = { _, _ -> },
    private val onComplete: (String) -> Unit = {},
    private val onTimeout: (String) -> Unit = {},
    private val onError: (String, String) -> Unit = { _, _ -> }
) {
    data class HandoffOffer(
        val ip: String,
        val port: Int,
        val token: String,
        val tlsFingerprint: ByteArray,
        val contentType: String,
        val byteSize: Long,
        val fileName: String,
        val sha256: ByteArray,
        val sessionKey: ByteArray? = null
    ) {
        fun toTlvPayload(): ByteArray =
            TlvCodec.encoder()
                .putString(ProtocolConstants.TlvTag.LAN_IP, ip)
                .putUInt16(ProtocolConstants.TlvTag.LAN_PORT, port)
                .putBytes(ProtocolConstants.TlvTag.TLS_FINGERPRINT, tlsFingerprint)
                .putString(ProtocolConstants.TlvTag.ONE_TIME_TOKEN, token)
                .putString(ProtocolConstants.TlvTag.CONTENT_TYPE, contentType)
                .putUInt64(ProtocolConstants.TlvTag.BYTE_SIZE, byteSize)
                .putString(ProtocolConstants.TlvTag.FILE_NAME, fileName)
                .putBytes(ProtocolConstants.TlvTag.SHA256, sha256)
                .apply {
                    sessionKey?.let { putBytes(ProtocolConstants.TlvTag.LAN_KEY, it) }
                }
                .build()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeToken: String? = null
    @Volatile private var activeFileName: String? = null
    private var acceptJob: Job? = null
    private var idleTimerJob: Job? = null
    private var verifyGraceJob: Job? = null
    private val consumed = AtomicBoolean(false)
    private val finalized = AtomicBoolean(false)

    fun startOffer(
        data: ByteArray,
        fileName: String,
        contentType: String = "application/octet-stream"
    ): HandoffOffer? {
        stop()

        val localIp = findLocalIpv4Address() ?: run {
            Log.w(TAG, "No local IPv4 interface available for LAN handoff")
            return null
        }

        val token = CryptoBox.generateTokenHex(32)
        val rawSha256 = CryptoBox.sha256(data)
        val effectiveKey = pairingSecret?.takeIf { it.size == 32 } ?: CryptoBox.generateSecret()
        val wireBytes = CryptoBox.encryptAesGcm(
            key = effectiveKey,
            plaintext = data,
            aad = token.toByteArray(StandardCharsets.UTF_8)
        )
        val encrypted = true
        val fingerprint = CryptoBox.sha256("continuity-lan:$token:$localIp".toByteArray(StandardCharsets.UTF_8))

        val socket = runCatching { ServerSocket(0, 2) }.getOrNull() ?: return null
        synchronized(stateLock) {
            serverSocket = socket
            activeToken = token
            activeFileName = fileName
            consumed.set(false)
            finalized.set(false)
        }

        acceptJob = scope.launch {
            onProgress(0.08f, "Beaming $fileName…")
            while (!socket.isClosed && !consumed.get() && activeToken == token) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    handleClient(client, token, wireBytes, contentType, fileName, CryptoBox.toHex(rawSha256), encrypted)
                }.onFailure { err ->
                    Log.w(TAG, "LAN transfer interrupted for $fileName: ${err.message}")
                    if (activeToken == token && finalized.compareAndSet(false, true)) {
                        onError(fileName, "Wi-Fi interrupted during transfer")
                    }
                    stopIfTokenMatches(token)
                }
            }
        }

        idleTimerJob = scope.launch {
            delay(ProtocolConstants.LAN_SERVER_IDLE_TIMEOUT_MS)
            if (activeToken == token && !consumed.get() && finalized.compareAndSet(false, true)) {
                Log.i(TAG, "Ephemeral LAN server idle timeout; tearing down")
                onTimeout(fileName)
                stopIfTokenMatches(token)
            }
        }

        Log.i(TAG, "Ephemeral LAN server started on $localIp:${socket.localPort} (${wireBytes.size}B, enc=$encrypted)")
        return HandoffOffer(
            ip = localIp,
            port = socket.localPort,
            token = token,
            tlsFingerprint = fingerprint,
            contentType = contentType,
            byteSize = wireBytes.size.toLong(),
            fileName = fileName,
            sha256 = rawSha256,
            sessionKey = effectiveKey
        )
    }

    fun handleHandoffDone(token: String?, statusOk: Boolean = true) {
        val currentToken = activeToken
        val currentFile = activeFileName ?: "file"
        if (token != null && currentToken != null && constantTimeEquals(token, currentToken)) {
            Log.i(TAG, "Received LAN_HANDOFF_DONE (ok=$statusOk); shutting down ephemeral server")
            if (finalized.compareAndSet(false, true)) {
                if (statusOk) {
                    onComplete(currentFile)
                } else {
                    onError(currentFile, "Mac couldn't verify $currentFile")
                }
            }
            stopIfTokenMatches(currentToken)
        }
    }

    fun stopIfTokenMatches(token: String) {
        synchronized(stateLock) {
            if (activeToken == token) {
                stopLocked()
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        idleTimerJob?.cancel()
        idleTimerJob = null
        verifyGraceJob?.cancel()
        verifyGraceJob = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeToken = null
        activeFileName = null
    }

    private fun handleClient(
        socket: Socket,
        expectedToken: String,
        body: ByteArray,
        contentType: String,
        fileName: String,
        rawSha256Hex: String,
        encrypted: Boolean
    ) {
        socket.use { client ->
            runCatching { client.soTimeout = CLIENT_SOCKET_TIMEOUT_MS }
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            var tokenHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("X-Continuity-Token:", ignoreCase = true)) {
                    tokenHeader = line.substringAfter(':').trim()
                }
            }

            val out = client.getOutputStream()
            if (!requestLine.startsWith("GET ") || tokenHeader == null || !constantTimeEquals(tokenHeader, expectedToken)) {
                val err = "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(err.toByteArray(StandardCharsets.US_ASCII))
                out.flush()
                Log.w(TAG, "Rejected unauthorized LAN fetch attempt")
                return
            }

            if (!consumed.compareAndSet(false, true)) {
                val gone = "HTTP/1.1 410 Gone\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(gone.toByteArray(StandardCharsets.US_ASCII))
                out.flush()
                return
            }

            val safeContentType = contentType.replace("\r", "").replace("\n", "").ifBlank { "application/octet-stream" }
            val safeFileName = fileName.replace("\r", "").replace("\n", "").ifBlank { "transfer.bin" }
            val encHeader = if (encrypted) "X-Continuity-Enc: aes-256-gcm-v1\r\n" else ""
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: $safeContentType\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("X-Continuity-Sha256: $rawSha256Hex\r\n")
                append("X-Continuity-Filename: $safeFileName\r\n")
                append(encHeader)
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(StandardCharsets.US_ASCII))

            val chunkSize = 16 * 1024
            var sent = 0
            while (sent < body.size) {
                val count = minOf(chunkSize, body.size - sent)
                out.write(body, sent, count)
                sent += count
                onProgress(sent.toFloat() / body.size.toFloat(), "Sending $fileName…")
            }
            out.flush()
            onProgress(0.96f, "Verifying $fileName…")
            Log.i(TAG, "Delivered $fileName (${body.size}B); awaiting Mac LAN_HANDOFF_DONE verification")
            runCatching {
                synchronized(stateLock) {
                    if (activeToken == expectedToken) {
                        serverSocket?.close()
                    }
                }
            }
            verifyGraceJob = scope.launch {
                delay(VERIFY_GRACE_TIMEOUT_MS)
                if (activeToken == expectedToken && finalized.compareAndSet(false, true)) {
                    onComplete(fileName)
                    stopIfTokenMatches(expectedToken)
                }
            }
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

    private fun findLocalIpv4Address(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        val hotspotIps = mutableListOf<String>()
        val wifiIps = mutableListOf<String>()
        val wiredIps = mutableListOf<String>()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue
                    when {
                        name.startsWith("swlan") || name.startsWith("ap") -> hotspotIps.add(ip)
                        name.startsWith("wlan") || name.startsWith("wlp") -> wifiIps.add(ip)
                        isAllowedWiredOrHostLanInterface(name) -> wiredIps.add(ip)
                        // Explicitly exclude cellular (rmnet*, ccmni*, pdp*, wwan*, clat*) and VPN (tun*, utun*, ppp*)
                    }
                }
            }
        }
        val ordered = if (preferHotspotSubnet()) {
            (hotspotIps + wifiIps + wiredIps).distinct()
        } else {
            (wifiIps + hotspotIps + wiredIps).distinct()
        }
        return ordered.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    private fun isAllowedWiredOrHostLanInterface(name: String): Boolean =
        name.startsWith("eth") ||
            name.startsWith("rndis") ||
            name.startsWith("usb") ||
            name.startsWith("en")

    companion object {
        private const val TAG = "LanTransferServer"
        private const val CLIENT_SOCKET_TIMEOUT_MS = 15_000
        private const val VERIFY_GRACE_TIMEOUT_MS = 4_000L
    }
}
