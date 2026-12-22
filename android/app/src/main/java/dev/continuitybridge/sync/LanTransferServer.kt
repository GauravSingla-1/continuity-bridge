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
    private val onTimeout: (String) -> Unit = {}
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
    private var serverSocket: ServerSocket? = null
    private var activeToken: String? = null
    private var acceptJob: Job? = null
    private var idleTimerJob: Job? = null
    private val consumed = AtomicBoolean(false)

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
        serverSocket = socket
        activeToken = token
        consumed.set(false)

        acceptJob = scope.launch {
            onProgress(0.08f, "Beaming $fileName…")
            while (!socket.isClosed && !consumed.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                handleClient(client, token, wireBytes, contentType, fileName, CryptoBox.toHex(rawSha256), encrypted)
            }
        }

        idleTimerJob = scope.launch {
            delay(ProtocolConstants.LAN_SERVER_IDLE_TIMEOUT_MS)
            if (!consumed.get()) {
                Log.i(TAG, "Ephemeral LAN server idle timeout; tearing down")
                onTimeout(fileName)
                stop()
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

    fun handleHandoffDone(token: String?) {
        if (token != null && activeToken != null && constantTimeEquals(token, activeToken!!)) {
            Log.i(TAG, "Received LAN_HANDOFF_DONE; shutting down ephemeral server")
            stop()
        }
    }

    fun stop() {
        idleTimerJob?.cancel()
        idleTimerJob = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeToken = null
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

            val encHeader = if (encrypted) "X-Continuity-Enc: aes-256-gcm-v1\r\n" else ""
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("X-Continuity-Sha256: $rawSha256Hex\r\n")
                append("X-Continuity-Filename: ${fileName.replace("\r", "").replace("\n", "")}\r\n")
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
            onComplete(fileName)
            Log.i(TAG, "Delivered $fileName (${body.size}B); closing ephemeral LAN server")
            stop()
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

    private fun findLocalIpv4Address(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        val hotspotIps = mutableListOf<String>()
        val wifiIps = mutableListOf<String>()
        val otherIps = mutableListOf<String>()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    val name = iface.name.lowercase()
                    when {
                        name.startsWith("swlan") || name.startsWith("ap") -> hotspotIps.add(ip)
                        name.startsWith("wlan") -> wifiIps.add(ip)
                        else -> otherIps.add(ip)
                    }
                }
            }
        }
        val ordered = if (preferHotspotSubnet()) {
            (hotspotIps + wifiIps + otherIps).distinct()
        } else {
            (wifiIps + hotspotIps + otherIps).distinct()
        }
        return ordered.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    companion object {
        private const val TAG = "LanTransferServer"
    }
}
