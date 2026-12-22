package dev.continuitybridge.daemon

import android.content.Context
import android.util.Base64
import android.util.Log
import dev.continuitybridge.shizuku.HotspotCredentials
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Client inside ContinuityBridge connecting to our built-in UID 2000 `ShellBridgeMain` daemon
 * over authenticated `127.0.0.1` loopback TCP.
 * Survives app restarts cleanly because `(port, token)` is persisted in app-private storage.
 */
class LocalShellBridgeClient(
    private val context: Context,
    private val onBackgroundClipChanged: (String) -> Unit = {}
) {
    data class HotspotResponse(
        val ok: Boolean,
        val active: Boolean,
        val credentials: HotspotCredentials?,
        val appleIe: Boolean,
        val tier: String,
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reqSeq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile private var targetPort: Int = -1
    @Volatile private var targetToken: String = ""
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: BufferedWriter? = null
    private var loopJob: Job? = null

    init {
        loadSavedEndpoint()
    }

    fun updateEndpoint(port: Int, token: String) {
        targetPort = port
        targetToken = token
        closeSocket()
        start()
    }

    fun start() {
        loadSavedEndpoint()
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                if (!_connected.value) {
                    loadSavedEndpoint()
                    val p = targetPort
                    val t = targetToken
                    if (p in 1..65535 && t.length >= 32) {
                        connectAndReadLoop(p, t)
                    }
                }
                delay(2_500L)
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        closeSocket()
    }

    suspend fun enableHotspot(timeoutMs: Long): HotspotResponse? {
        val resp = sendCommand(
            JSONObject()
                .put("cmd", "HOTSPOT_ON")
                .put("timeout_ms", timeoutMs),
            timeoutMs = 14_000L
        ) ?: return null
        return parseHotspotResponse(resp)
    }

    suspend fun disableHotspot(): HotspotResponse? {
        val resp = sendCommand(JSONObject().put("cmd", "HOTSPOT_OFF"), timeoutMs = 8_000L) ?: return null
        return parseHotspotResponse(resp)
    }

    suspend fun getHotspotStatus(): HotspotResponse? {
        val resp = sendCommand(JSONObject().put("cmd", "HOTSPOT_STATUS"), timeoutMs = 4_000L) ?: return null
        return parseHotspotResponse(resp)
    }

    suspend fun setPrimaryClip(text: String): Boolean {
        val b64 = Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val resp = sendCommand(
            JSONObject().put("cmd", "CLIP_SET").put("text_b64", b64),
            timeoutMs = 3_000L
        ) ?: return false
        return resp.optBoolean("ok", false)
    }

    private fun loadSavedEndpoint() {
        val prefs = context.getSharedPreferences(ShellBridgeProvider.PREFS_NAME, Context.MODE_PRIVATE)
        val savedPort = prefs.getInt(ShellBridgeProvider.KEY_PORT, -1)
        val savedToken = prefs.getString(ShellBridgeProvider.KEY_TOKEN, "").orEmpty()
        if (savedPort in 1..65535 && savedToken.length >= 32) {
            targetPort = savedPort
            targetToken = savedToken
        }
    }

    private fun parseHotspotResponse(json: JSONObject): HotspotResponse {
        val ssid = json.optString("ssid", "")
        val pass = json.optString("passphrase", "")
        val appleIe = json.optBoolean("apple_ie", false)
        val creds = if (ssid.isNotBlank()) {
            HotspotCredentials(
                ssid = ssid,
                passphrase = pass,
                securityType = 1,
                appleVendorIeEnabled = appleIe
            )
        } else {
            null
        }
        return HotspotResponse(
            ok = json.optBoolean("ok", false),
            active = json.optBoolean("active", false),
            credentials = creds,
            appleIe = appleIe,
            tier = json.optString("tier", "unknown"),
            error = json.optString("error", "").ifBlank { null }
        )
    }

    private suspend fun sendCommand(payload: JSONObject, timeoutMs: Long): JSONObject? {
        val w = writer ?: return null
        val id = reqSeq.getAndIncrement().toString()
        payload.put("id", id)
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred

        val written = runCatching {
            synchronized(w) {
                w.write(payload.toString())
                w.newLine()
                w.flush()
            }
            true
        }.getOrDefault(false)

        if (!written) {
            pending.remove(id)
            closeSocket()
            return null
        }

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        pending.remove(id)
        return result
    }

    private fun connectAndReadLoop(port: Int, token: String) {
        val sock = Socket()
        val connectedOk = runCatching {
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress("127.0.0.1", port), 1_500)
            true
        }.getOrDefault(false)

        if (!connectedOk) {
            runCatching { sock.close() }
            return
        }

        val w = BufferedWriter(OutputStreamWriter(sock.outputStream, StandardCharsets.UTF_8))
        val r = BufferedReader(InputStreamReader(sock.inputStream, StandardCharsets.UTF_8))

        val authed = runCatching {
            val authReq = JSONObject().put("id", "auth").put("cmd", "AUTH").put("token", token).toString()
            w.write(authReq)
            w.newLine()
            w.flush()
            val ackLine = r.readLine() ?: return@runCatching false
            JSONObject(ackLine).optBoolean("ok", false)
        }.getOrDefault(false)

        if (!authed) {
            runCatching { sock.close() }
            return
        }

        socket = sock
        writer = w
        _connected.value = true
        Log.i(TAG, "Connected & authenticated to built-in UID 2000 daemon on 127.0.0.1:$port")

        try {
            while (true) {
                val line = r.readLine() ?: break
                val json = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val event = json.optString("event", "")
                if (event == "clip_changed") {
                    val b64 = json.optString("text_b64", "")
                    if (b64.isNotEmpty()) {
                        val text = String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
                        onBackgroundClipChanged(text)
                    }
                    continue
                }
                val id = json.optString("id", "")
                if (id.isNotEmpty()) {
                    pending.remove(id)?.complete(json)
                }
            }
        } catch (err: Exception) {
            Log.d(TAG, "Built-in daemon stream closed: ${err.message}")
        } finally {
            closeSocket()
        }
    }

    private fun closeSocket() {
        _connected.value = false
        writer = null
        runCatching { socket?.close() }
        socket = null
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    companion object {
        private const val TAG = "LocalShellBridge"
    }
}
