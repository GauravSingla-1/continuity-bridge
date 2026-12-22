package dev.continuitybridge.daemon

import android.os.Looper
import android.os.Process
import android.util.Base64
import android.util.Log
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.shizuku.IClipboardCallback
import dev.continuitybridge.shizuku.PrivilegedBridgeService
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Self-contained built-in UID 2000 (`shell`) daemon shipped inside ContinuityBridge's own APK.
 * Zero extra third-party apps (no Shizuku needed!).
 *
 * Binds an ephemeral `127.0.0.1` loopback TCP socket protected by a 256-bit CSPRNG auth token
 * delivered exclusively to ContinuityBridge via its `INTERACT_ACROSS_USERS_FULL`-gated ContentProvider.
 */
object ShellBridgeMain {
    private const val TAG = "ShellBridgeDaemon"
    private val TARGET_PACKAGES = listOf("dev.continuitybridge.debug", "dev.continuitybridge")

    private val clientWriters = CopyOnWriteArrayList<BufferedWriter>()
    private val ioPool = Executors.newCachedThreadPool()

    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION")
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }

        val service = PrivilegedBridgeService()
        service.resolveContext()

        if (args.contains("--probe-status")) {
            val active = service.isHotspotActive()
            val creds = service.hotspotCredentials
            println(
                JSONObject()
                    .put("uid", Process.myUid())
                    .put("active", active)
                    .put("ssid", creds?.ssid ?: "")
                    .put("has_passphrase", !creds?.passphrase.isNullOrEmpty())
                    .put("apple_ie", creds?.appleVendorIeEnabled == true)
                    .toString()
            )
            return
        }

        if (args.contains("--stop-hotspot")) {
            val stopped = service.stopHotspot()
            runCatching { service.setAppleHotspotVendorElement(false, 180_000L) }
            println(JSONObject().put("stopped", stopped).put("active", service.isHotspotActive()).toString())
            return
        }

        val setClipIdx = args.indexOf("--set-clip")
        if (setClipIdx >= 0 && setClipIdx + 1 < args.size) {
            service.setPrimaryClip(args[setClipIdx + 1])
            println(JSONObject().put("ok", true).put("len", args[setClipIdx + 1].length).toString())
            return
        }

        if (args.contains("--get-clip")) {
            val clipText = service.readPrimaryClipText().orEmpty()
            println(clipText)
            return
        }

        val authToken = CryptoBox.generateTokenHex(32)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        Log.i(TAG, "Built-in UID ${Process.myUid()} daemon listening on 127.0.0.1:$port")

        // Register background IClipboard observer so copies in ANY app stream to Mac automatically
        service.registerClipboardListener(object : IClipboardCallback.Stub() {
            override fun onPrimaryClipChanged(text: String?) {
                if (text.isNullOrEmpty()) return
                Log.d(TAG, "Background IClipboard changed (${text.length} chars) -> streaming to ${clientWriters.size} client(s)")
                val b64 = Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                val eventLine = JSONObject()
                    .put("event", "clip_changed")
                    .put("text_b64", b64)
                    .toString()
                broadcastEvent(eventLine)
            }
        })

        // Deliver ephemeral port + 256-bit token securely to ContinuityBridge via kernel-gated ContentProvider
        // Retry briefly if app hasn't connected yet so cold-start races never miss attachment.
        Thread({
            repeat(3) { attempt ->
                if (attempt > 0 && clientWriters.isNotEmpty()) return@Thread
                deliverCredentialsToApp(port, authToken)
                if (attempt < 2) runCatching { Thread.sleep(2_000L) }
            }
        }, "ShellBridgeAttach").start()

        // Accept authenticated loopback clients
        Thread({
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                ioPool.execute { handleClient(client, authToken, service) }
            }
        }, "ShellBridgeAccept").apply {
            isDaemon = false
            start()
        }

        Looper.loop()
    }

    private fun deliverCredentialsToApp(port: Int, token: String) {
        for (pkg in TARGET_PACKAGES) {
            runCatching {
                val proc = ProcessBuilder(
                    "/system/bin/content", "call",
                    "--uri", "content://$pkg.shellbridge",
                    "--method", "attach",
                    "--extra", "port:i:$port",
                    "--extra", "token:s:$token"
                ).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText().trim()
                val rc = proc.waitFor()
                if (rc == 0 && out.contains("ok=true")) {
                    Log.i(TAG, "content call -> $pkg attached")
                    return
                }
            }.onFailure { err ->
                Log.w(TAG, "deliverCredentialsToApp($pkg) failed: ${err.message}")
            }
        }
    }

    private fun handleClient(
        socket: Socket,
        expectedToken: String,
        service: PrivilegedBridgeService
    ) {
        runCatching { socket.tcpNoDelay = true }
        val writer = BufferedWriter(OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8))
        val reader = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.UTF_8))

        try {
            // Mandatory constant-time 256-bit token handshake as first line
            socket.soTimeout = 4_000
            val authLine = reader.readLine()?.trim() ?: return
            val authJson = runCatching { JSONObject(authLine) }.getOrNull() ?: return
            val cmd = authJson.optString("cmd", "")
            val supplied = authJson.optString("token", "")
            val valid = cmd == "AUTH" && constantTimeEquals(supplied, expectedToken)
            if (!valid) {
                Log.w(TAG, "Rejected unauthenticated loopback client")
                return
            }
            socket.soTimeout = 0
            synchronized(writer) {
                writer.write(JSONObject().put("id", authJson.optString("id", "auth")).put("ok", true).put("uid", Process.myUid()).toString())
                writer.newLine()
                writer.flush()
            }

            clientWriters.add(writer)
            Log.i(TAG, "Authenticated ContinuityBridge app connected on loopback")

            while (true) {
                val line = reader.readLine() ?: break
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val response = processCommand(trimmed, service)
                synchronized(writer) {
                    writer.write(response)
                    writer.newLine()
                    writer.flush()
                }
            }
        } catch (err: Exception) {
            Log.d(TAG, "Loopback client disconnected: ${err.message}")
        } finally {
            clientWriters.remove(writer)
            runCatching { socket.close() }
        }
    }

    private fun processCommand(line: String, service: PrivilegedBridgeService): String {
        val req = runCatching { JSONObject(line) }.getOrNull()
        val id = req?.optString("id", "") ?: ""
        val cmd = req?.optString("cmd", line.substringBefore(' ')) ?: line.substringBefore(' ')

        val resp = JSONObject().put("id", id)
        return try {
            when (cmd.uppercase()) {
                "PING" -> resp.put("ok", true).put("uid", Process.myUid())

                "HOTSPOT_ON" -> {
                    val timeoutMs = req?.optLong("timeout_ms", 180_000L) ?: 180_000L
                    val ieOk = service.setAppleHotspotVendorElement(true, timeoutMs)
                    val started = service.startHotspot()
                    if (started) {
                        var tries = 0
                        while (!service.isHotspotActive() && tries < 12) {
                            Thread.sleep(250)
                            tries++
                        }
                    }
                    val active = service.isHotspotActive() || started
                    val creds = service.hotspotCredentials
                    resp.put("ok", active)
                        .put("active", active)
                        .put("ssid", creds?.ssid ?: "")
                        .put("passphrase", creds?.passphrase ?: "")
                        .put("apple_ie", ieOk || creds?.appleVendorIeEnabled == true)
                        .put("tier", service.lastHotspotTier)
                }

                "HOTSPOT_OFF" -> {
                    val stopped = service.stopHotspot()
                    runCatching { service.setAppleHotspotVendorElement(false, 180_000L) }
                    resp.put("ok", stopped)
                        .put("active", service.isHotspotActive())
                        .put("tier", service.lastHotspotTier)
                }

                "HOTSPOT_STATUS" -> {
                    val active = service.isHotspotActive()
                    val creds = service.hotspotCredentials
                    resp.put("ok", true)
                        .put("active", active)
                        .put("ssid", creds?.ssid ?: "")
                        .put("passphrase", creds?.passphrase ?: "")
                        .put("apple_ie", creds?.appleVendorIeEnabled == true)
                }

                "CLIP_SET" -> {
                    val b64 = req?.optString("text_b64", "") ?: ""
                    val text = String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
                    service.setPrimaryClip(text)
                    resp.put("ok", true)
                }

                else -> resp.put("ok", false).put("error", "unknown_cmd:$cmd")
            }
            resp.toString()
        } catch (err: Exception) {
            Log.e(TAG, "Command '$cmd' failed", err)
            resp.put("ok", false).put("error", err.message ?: err.javaClass.simpleName).toString()
        }
    }

    private fun broadcastEvent(eventLine: String) {
        for (writer in clientWriters) {
            runCatching {
                synchronized(writer) {
                    writer.write(eventLine)
                    writer.newLine()
                    writer.flush()
                }
            }.onFailure {
                clientWriters.remove(writer)
            }
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))
}
