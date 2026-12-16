package com.hybrid.vpn.engine

import android.content.Context
import com.hybrid.vpn.BuildConfig

/**
 * EngineFactory - Creates NativeEngine instances based on flavor
 * Supports both Go (gomobile) and Rust (flutter_rust_bridge) implementations
 */
object EngineFactory {

    enum class Flavor {
        GO, RUST
    }

    @Volatile private var currentFlavor: Flavor = Flavor.GO

    fun create(): NativeEngine {
        return when (currentFlavor) {
            Flavor.GO -> GoNativeEngine()
            Flavor.RUST -> RustNativeEngine()
        }
    }

    fun setFlavor(flavor: Flavor) {
        currentFlavor = flavor
    }

    fun getCurrentFlavor(): Flavor = currentFlavor

    fun detectBestFlavor(context: Context): Flavor {
        // Try to load Go library first
        return try {
            System.loadLibrary("yggstack")
            Flavor.GO
        } catch (e: UnsatisfiedLinkError) {
            // Fall back to Rust
            try {
                System.loadLibrary("yggstack_rust")
                Flavor.RUST
            } catch (e2: UnsatisfiedLinkError) {
                // Default to Go
                Flavor.GO
            }
        }
    }
}

/**
 * NativeEngine - Interface for native Yggstack engine
 * Implemented by both Go and Rust flavors
 */
interface NativeEngine {

    /**
     * Initialize the engine
     */
    fun init(context: Context)

    /**
     * Load configuration from JSON
     */
    fun loadConfig(json: String)

    /**
     * Start the engine
     * @param socksAddress SOCKS proxy address (host:port) or empty
     * @param httpAddress HTTP proxy address (host:port) or empty
     * @param dnsServer DNS server address or empty
     */
    fun start(socksAddress: String, httpAddress: String, dnsServer: String)

    /**
     * Stop the engine
     */
    fun stop()

    /**
     * Release native resources
     */
    fun release()

    /**
     * Check if engine is running
     */
    fun isRunning(): Boolean

    /**
     * Get Yggdrasil IPv6 address
     */
    fun getAddress(): String?

    /**
     * Get Yggdrasil public key
     */
    fun getPublicKey(): String?

    /**
     * Get peers as JSON
     */
    fun getPeersJson(): String?

    /**
     * Get listeners as JSON
     */
    fun getListenersJson(): String?

    /**
     * Add local TCP port mapping
     */
    fun addLocalTcpMapping(localAddr: String, remoteAddr: String)

    /**
     * Remove local TCP port mapping
     */
    fun removeLocalTcpMapping(localAddr: String, remoteAddr: String)

    /**
     * Add local UDP port mapping
     */
    fun addLocalUdpMapping(localAddr: String, remoteAddr: String)

    /**
     * Remove local UDP port mapping
     */
    fun removeLocalUdpMapping(localAddr: String, remoteAddr: String)

    /**
     * Add remote TCP port mapping (expose)
     */
    fun addRemoteTcpMapping(port: Long, localAddr: String)

    /**
     * Remove remote TCP port mapping
     */
    fun removeRemoteTcpMapping(port: Long, localAddr: String)

    /**
     * Add remote UDP port mapping (expose)
     */
    fun addRemoteUdpMapping(port: Long, localAddr: String)

    /**
     * Remove remote UDP port mapping
     */
    fun removeRemoteUdpMapping(port: Long, localAddr: String)

    /**
     * Clear all local mappings
     */
    fun clearLocalMappings()

    /**
     * Clear all remote mappings
     */
    fun clearRemoteMappings()

    /**
     * Add live peer
     */
    fun addLivePeer(uri: String)

    /**
     * Remove live peer
     */
    fun removeLivePeer(uri: String)

    /**
     * Set log level
     */
    fun setLogLevel(level: String)

    /**
     * Set log callback
     */
    fun setLogCallback(callback: NativeLogCallback)

    /**
     * Set peers callback
     */
    fun setPeersCallback(callback: NativePeersCallback)

    /**
     * Generate config text (for key generation)
     */
    fun generateConfigText(): String

    /**
     * Build native config from data config
     */
    fun buildNativeConfig(config: com.hybrid.vpn.data.YggstackConfig, generatedConfig: String?): String

    /**
     * Extract private key from config JSON
     */
    fun privateKeyOf(configJson: String): String?

    /**
     * Start ping
     */
    fun startPing(target: String, count: Int, timeoutMs: Long, intervalMs: Long, callback: NativePingCallback)

    /**
     * Stop ping
     */
    fun stopPing()

    /**
     * Get traffic stats
     */
    fun getTrafficStats(): LongArray
}

/**
 * Go implementation using gomobile AAR
 */
class GoNativeEngine : NativeEngine {

    private var nativeHandle: Long = 0
    private var logCallback: NativeLogCallback? = null
    private var peersCallback: NativePeersCallback? = null

    init {
        try {
            System.loadLibrary("yggstack")
        } catch (e: UnsatisfiedLinkError) {
            // Library will be loaded via gomobile binding
        }
    }

    override fun init(context: Context) {
        nativeInit(context)
    }

    override fun loadConfig(json: String) {
        nativeLoadConfig(nativeHandle, json)
    }

    override fun start(socksAddress: String, httpAddress: String, dnsServer: String) {
        nativeStart(nativeHandle, socksAddress, httpAddress, dnsServer)
    }

    override fun stop() {
        nativeStop(nativeHandle)
    }

    override fun release() {
        nativeRelease(nativeHandle)
        nativeHandle = 0
    }

    override fun isRunning(): Boolean {
        return nativeIsRunning(nativeHandle)
    }

    override fun getAddress(): String? {
        return nativeGetAddress(nativeHandle)
    }

    override fun getPublicKey(): String? {
        return nativeGetPublicKey(nativeHandle)
    }

    override fun getPeersJson(): String? {
        return nativeGetPeersJson(nativeHandle)
    }

    override fun getListenersJson(): String? {
        return nativeGetListenersJson(nativeHandle)
    }

    override fun addLocalTcpMapping(localAddr: String, remoteAddr: String) {
        nativeAddLocalTcpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun removeLocalTcpMapping(localAddr: String, remoteAddr: String) {
        nativeRemoveLocalTcpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun addLocalUdpMapping(localAddr: String, remoteAddr: String) {
        nativeAddLocalUdpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun removeLocalUdpMapping(localAddr: String, remoteAddr: String) {
        nativeRemoveLocalUdpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun addRemoteTcpMapping(port: Long, localAddr: String) {
        nativeAddRemoteTcpMapping(nativeHandle, port, localAddr)
    }

    override fun removeRemoteTcpMapping(port: Long, localAddr: String) {
        nativeRemoveRemoteTcpMapping(nativeHandle, port, localAddr)
    }

    override fun addRemoteUdpMapping(port: Long, localAddr: String) {
        nativeAddRemoteUdpMapping(nativeHandle, port, localAddr)
    }

    override fun removeRemoteUdpMapping(port: Long, localAddr: String) {
        nativeRemoveRemoteUdpMapping(nativeHandle, port, localAddr)
    }

    override fun clearLocalMappings() {
        nativeClearLocalMappings(nativeHandle)
    }

    override fun clearRemoteMappings() {
        nativeClearRemoteMappings(nativeHandle)
    }

    override fun addLivePeer(uri: String) {
        nativeAddLivePeer(nativeHandle, uri)
    }

    override fun removeLivePeer(uri: String) {
        nativeRemoveLivePeer(nativeHandle, uri)
    }

    override fun setLogLevel(level: String) {
        nativeSetLogLevel(nativeHandle, level)
    }

    override fun setLogCallback(callback: NativeLogCallback) {
        logCallback = callback
        nativeSetLogCallback(nativeHandle, object : NativeLogCallback {
            override fun onLog(message: String) {
                callback.onLog(message)
            }
        })
    }

    override fun setPeersCallback(callback: NativePeersCallback) {
        peersCallback = callback
        nativeSetPeersCallback(nativeHandle, object : NativePeersCallback {
            override fun onPeers(json: String) {
                callback.onPeers(json)
            }
        })
    }

    override fun generateConfigText(): String {
        return nativeGenerateConfigText(nativeHandle)
    }

    override fun buildNativeConfig(config: com.hybrid.vpn.data.YggstackConfig, generatedConfig: String?): String {
        return nativeBuildNativeConfig(nativeHandle, config.toJson(), generatedConfig)
    }

    override fun privateKeyOf(configJson: String): String? {
        return nativePrivateKeyOf(nativeHandle, configJson)
    }

    override fun startPing(target: String, count: Int, timeoutMs: Long, intervalMs: Long, callback: NativePingCallback) {
        nativeStartPing(nativeHandle, target, count, timeoutMs, intervalMs, object : NativePingCallback {
            override fun onResult(result: String) {
                callback.onResult(result)
            }
        })
    }

    override fun stopPing() {
        nativeStopPing(nativeHandle)
    }

    override fun getTrafficStats(): LongArray {
        return nativeGetTrafficStats(nativeHandle)
    }

    // Native method declarations (implemented in gomobile-generated bindings)
    private external fun nativeInit(context: Context)
    private external fun nativeLoadConfig(handle: Long, json: String)
    private external fun nativeStart(handle: Long, socksAddress: String, httpAddress: String, dnsServer: String)
    private external fun nativeStop(handle: Long)
    private external fun nativeRelease(handle: Long)
    private external fun nativeIsRunning(handle: Long): Boolean
    private external fun nativeGetAddress(handle: Long): String?
    private external fun nativeGetPublicKey(handle: Long): String?
    private external fun nativeGetPeersJson(handle: Long): String?
    private external fun nativeGetListenersJson(handle: Long): String?
    private external fun nativeAddLocalTcpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeRemoveLocalTcpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeAddLocalUdpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeRemoveLocalUdpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeAddRemoteTcpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeRemoveRemoteTcpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeAddRemoteUdpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeRemoveRemoteUdpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeClearLocalMappings(handle: Long)
    private external fun nativeClearRemoteMappings(handle: Long)
    private external fun nativeAddLivePeer(handle: Long, uri: String)
    private external fun nativeRemoveLivePeer(handle: Long, uri: String)
    private external fun nativeSetLogLevel(handle: Long, level: String)
    private external fun nativeSetLogCallback(handle: Long, callback: NativeLogCallback)
    private external fun nativeSetPeersCallback(handle: Long, callback: NativePeersCallback)
    private external fun nativeGenerateConfigText(handle: Long): String
    private external fun nativeBuildNativeConfig(handle: Long, configJson: String, generatedConfig: String?): String
    private external fun nativePrivateKeyOf(handle: Long, configJson: String): String?
    private external fun nativeStartPing(handle: Long, target: String, count: Int, timeoutMs: Long, intervalMs: Long, callback: NativePingCallback)
    private external fun nativeStopPing(handle: Long)
    private external fun nativeGetTrafficStats(handle: Long): LongArray
}

/**
 * Rust implementation using flutter_rust_bridge / uniffi
 */
class RustNativeEngine : NativeEngine {

    private var nativeHandle: Long = 0
    private var logCallback: NativeLogCallback? = null
    private var peersCallback: NativePeersCallback? = null

    init {
        try {
            System.loadLibrary("yggstack_rust")
        } catch (e: UnsatisfiedLinkError) {
            // Library not available
        }
    }

    override fun init(context: Context) {
        nativeInit(context)
    }

    override fun loadConfig(json: String) {
        nativeLoadConfig(nativeHandle, json)
    }

    override fun start(socksAddress: String, httpAddress: String, dnsServer: String) {
        nativeStart(nativeHandle, socksAddress, httpAddress, dnsServer)
    }

    override fun stop() {
        nativeStop(nativeHandle)
    }

    override fun release() {
        nativeRelease(nativeHandle)
        nativeHandle = 0
    }

    override fun isRunning(): Boolean {
        return nativeIsRunning(nativeHandle)
    }

    override fun getAddress(): String? {
        return nativeGetAddress(nativeHandle)
    }

    override fun getPublicKey(): String? {
        return nativeGetPublicKey(nativeHandle)
    }

    override fun getPeersJson(): String? {
        return nativeGetPeersJson(nativeHandle)
    }

    override fun getListenersJson(): String? {
        return nativeGetListenersJson(nativeHandle)
    }

    override fun addLocalTcpMapping(localAddr: String, remoteAddr: String) {
        nativeAddLocalTcpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun removeLocalTcpMapping(localAddr: String, remoteAddr: String) {
        nativeRemoveLocalTcpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun addLocalUdpMapping(localAddr: String, remoteAddr: String) {
        nativeAddLocalUdpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun removeLocalUdpMapping(localAddr: String, remoteAddr: String) {
        nativeRemoveLocalUdpMapping(nativeHandle, localAddr, remoteAddr)
    }

    override fun addRemoteTcpMapping(port: Long, localAddr: String) {
        nativeAddRemoteTcpMapping(nativeHandle, port, localAddr)
    }

    override fun removeRemoteTcpMapping(port: Long, localAddr: String) {
        nativeRemoveRemoteTcpMapping(nativeHandle, port, localAddr)
    }

    override fun addRemoteUdpMapping(port: Long, localAddr: String) {
        nativeAddRemoteUdpMapping(nativeHandle, port, localAddr)
    }

    override fun removeRemoteUdpMapping(port: Long, localAddr: String) {
        nativeRemoveRemoteUdpMapping(nativeHandle, port, localAddr)
    }

    override fun clearLocalMappings() {
        nativeClearLocalMappings(nativeHandle)
    }

    override fun clearRemoteMappings() {
        nativeClearRemoteMappings(nativeHandle)
    }

    override fun addLivePeer(uri: String) {
        nativeAddLivePeer(nativeHandle, uri)
    }

    override fun removeLivePeer(uri: String) {
        nativeRemoveLivePeer(nativeHandle, uri)
    }

    override fun setLogLevel(level: String) {
        nativeSetLogLevel(nativeHandle, level)
    }

    override fun setLogCallback(callback: NativeLogCallback) {
        logCallback = callback
        nativeSetLogCallback(nativeHandle, object : NativeLogCallback {
            override fun onLog(message: String) {
                callback.onLog(message)
            }
        })
    }

    override fun setPeersCallback(callback: NativePeersCallback) {
        peersCallback = callback
        nativeSetPeersCallback(nativeHandle, object : NativePeersCallback {
            override fun onPeers(json: String) {
                callback.onPeers(json)
            }
        })
    }

    override fun generateConfigText(): String {
        return nativeGenerateConfigText(nativeHandle)
    }

    override fun buildNativeConfig(config: com.hybrid.vpn.data.YggstackConfig, generatedConfig: String?): String {
        return nativeBuildNativeConfig(nativeHandle, config.toJson(), generatedConfig)
    }

    override fun privateKeyOf(configJson: String): String? {
        return nativePrivateKeyOf(nativeHandle, configJson)
    }

    override fun startPing(target: String, count: Int, timeoutMs: Long, intervalMs: Long, callback: NativePingCallback) {
        nativeStartPing(nativeHandle, target, count, timeoutMs, intervalMs, object : NativePingCallback {
            override fun onResult(result: String) {
                callback.onResult(result)
            }
        })
    }

    override fun stopPing() {
        nativeStopPing(nativeHandle)
    }

    override fun getTrafficStats(): LongArray {
        return nativeGetTrafficStats(nativeHandle)
    }

    // Native method declarations (implemented in Rust FFI)
    private external fun nativeInit(context: Context)
    private external fun nativeLoadConfig(handle: Long, json: String)
    private external fun nativeStart(handle: Long, socksAddress: String, httpAddress: String, dnsServer: String)
    private external fun nativeStop(handle: Long)
    private external fun nativeRelease(handle: Long)
    private external fun nativeIsRunning(handle: Long): Boolean
    private external fun nativeGetAddress(handle: Long): String?
    private external fun nativeGetPublicKey(handle: Long): String?
    private external fun nativeGetPeersJson(handle: Long): String?
    private external fun nativeGetListenersJson(handle: Long): String?
    private external fun nativeAddLocalTcpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeRemoveLocalTcpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeAddLocalUdpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeRemoveLocalUdpMapping(handle: Long, localAddr: String, remoteAddr: String)
    private external fun nativeAddRemoteTcpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeRemoveRemoteTcpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeAddRemoteUdpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeRemoveRemoteUdpMapping(handle: Long, port: Long, localAddr: String)
    private external fun nativeClearLocalMappings(handle: Long)
    private external fun nativeClearRemoteMappings(handle: Long)
    private external fun nativeAddLivePeer(handle: Long, uri: String)
    private external fun nativeRemoveLivePeer(handle: Long, uri: String)
    private external fun nativeSetLogLevel(handle: Long, level: String)
    private external fun nativeSetLogCallback(handle: Long, callback: NativeLogCallback)
    private external fun nativeSetPeersCallback(handle: Long, callback: NativePeersCallback)
    private external fun nativeGenerateConfigText(handle: Long): String
    private external fun nativeBuildNativeConfig(handle: Long, configJson: String, generatedConfig: String?): String
    private external fun nativePrivateKeyOf(handle: Long, configJson: String): String?
    private external fun nativeStartPing(handle: Long, target: String, count: Int, timeoutMs: Long, intervalMs: Long, callback: NativePingCallback)
    private external fun nativeStopPing(handle: Long)
    private external fun nativeGetTrafficStats(handle: Long): LongArray
}

// Callback interfaces
interface NativeLogCallback {
    fun onLog(message: String)
}

interface NativePeersCallback {
    fun onPeers(json: String)
}

interface NativePingCallback {
    fun onResult(result: String)
}