package dev.continuitybridge.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import dev.continuitybridge.BuildConfig
import dev.continuitybridge.core.ShizukuHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

/**
 * Manages binding, permissions, and binder-death detection for the Shizuku `PrivilegedBridgeService`.
 */
class ShizukuBridgeClient(
    private val context: Context,
    private val onBinderDiedCallback: () -> Unit = {}
) {
    private val _health = MutableStateFlow(ShizukuHealth.UNAVAILABLE)
    val health: StateFlow<ShizukuHealth> = _health.asStateFlow()

    @Volatile
    private var bridge: IPrivilegedBridge? = null
    private var isBound = false
    private val pendingBindCallbacks = mutableListOf<(IPrivilegedBridge?) -> Unit>()

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, PrivilegedBridgeService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("privileged_bridge")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                bridge = IPrivilegedBridge.Stub.asInterface(binder)
                isBound = true
                _health.value = ShizukuHealth.READY
                Log.i(TAG, "Bound to Shizuku PrivilegedBridgeService")
                notifyWaiters(bridge)
            } else {
                notifyWaiters(null)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            bridge = null
            isBound = false
            refreshHealth()
            Log.w(TAG, "Shizuku PrivilegedBridgeService disconnected")
            onBinderDiedCallback()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshHealth()
        if (_health.value == ShizukuHealth.READY) {
            bind()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bridge = null
        isBound = false
        _health.value = ShizukuHealth.UNAVAILABLE
        Log.w(TAG, "Shizuku binder died (device reboot or daemon stopped)")
        onBinderDiedCallback()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE_SHIZUKU) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                _health.value = ShizukuHealth.READY
                bind()
            } else {
                _health.value = ShizukuHealth.PERMISSION_NEEDED
            }
        }
    }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshHealth()
    }

    fun stop() {
        unbind()
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    fun refreshHealth(): ShizukuHealth {
        val state = when {
            !Shizuku.pingBinder() -> ShizukuHealth.UNAVAILABLE
            Shizuku.isPreV11() -> ShizukuHealth.UNAVAILABLE
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuHealth.READY
            else -> ShizukuHealth.PERMISSION_NEEDED
        }
        _health.value = state
        return state
    }

    fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            _health.value = ShizukuHealth.UNAVAILABLE
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        } else {
            _health.value = ShizukuHealth.READY
            bind()
        }
    }

    fun bind(onReady: ((IPrivilegedBridge?) -> Unit)? = null) {
        bridge?.takeIf { it.asBinder().pingBinder() }?.let {
            onReady?.invoke(it)
            return
        }
        if (refreshHealth() != ShizukuHealth.READY) {
            onReady?.invoke(null)
            return
        }
        if (onReady != null) {
            synchronized(pendingBindCallbacks) { pendingBindCallbacks.add(onReady) }
        }
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure { err ->
            Log.e(TAG, "Failed to bind Shizuku UserService", err)
            notifyWaiters(null)
        }
    }

    fun unbind() {
        if (!isBound && bridge == null) return
        runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        bridge = null
        isBound = false
    }

    fun getBridgeOrNull(): IPrivilegedBridge? =
        bridge?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }

    private fun notifyWaiters(service: IPrivilegedBridge?) {
        val callbacks = synchronized(pendingBindCallbacks) {
            pendingBindCallbacks.toList().also { pendingBindCallbacks.clear() }
        }
        callbacks.forEach { it(service) }
    }

    companion object {
        private const val TAG = "ShizukuBridgeClient"
        const val REQUEST_CODE_SHIZUKU = 4201
    }
}
