package com.hybrid.vpn.service.singbox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.hybrid.vpn.BuildConfig
import com.hybrid.vpn.R
import com.hybrid.vpn.aidl.ISingBoxCallback
import com.hybrid.vpn.aidl.ISingBoxService
import com.hybrid.vpn.aidl.SingBoxConfig
import com.hybrid.vpn.aidl.HealthCheckResult
import com.hybrid.vpn.data.ConfigRepository
import com.hybrid.vpn.data.PersistentLogger
import com.hybrid.vpn.data.SingBoxConfig as DataSingBoxConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * SingBox Foreground Service running in :singbox process
 * Wraps sing-box core (libbox) and exposes AIDL interface
 */
class SingBoxService : Service() {

    override fun attachBaseContext(newBase: Context) {
        val language = runBlocking { ConfigRepository(newBase).languageFlow.first() }
        super.attachBaseContext(ConfigRepository.Companion.applyLocale(newBase, language))
    }

    private val binder = SingBoxBinder()
    @Volatile private var boxCore: BoxCore? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var persistentLogger: PersistentLogger

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _trafficRxBytes = MutableStateFlow(0L)
    val trafficRxBytes: StateFlow<Long> = _trafficRxBytes.asStateFlow()

    private val _trafficTxBytes = MutableStateFlow(0L)
    val trafficTxBytes: StateFlow<Long> = _trafficTxBytes.asStateFlow()

    private val _currentProfile = MutableStateFlow<String?>(null)
    val currentProfile: StateFlow<String?> = _currentProfile.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _healthStatus = MutableStateFlow<HealthCheckResult?>(null)
    val healthStatus: StateFlow<HealthCheckResult?> = _healthStatus.asStateFlow()

    private var callbacks = java.util.Collections.synchronizedList(mutableListOf<ISingBoxCallback>())

    private val LOG_TAG = "SingBoxService"
    private val NOTIFICATION_ID = 2
    private val ACTION_START = "com.hybrid.vpn.singbox.ACTION_START"
    private val ACTION_STOP = "com.hybrid.vpn.singbox.ACTION_STOP"
    private val EXTRA_CONFIG = "config"

    inner class SingBoxBinder : Binder() {
        fun getService(): SingBoxService = this@SingBoxService
    }

    // AIDL Interface Implementation
    inner class SingBoxServiceImpl : ISingBoxService.Stub() {
        override fun start(config: SingBoxConfig) {
            val dataConfig = config.toDataSingBoxConfig()
            startSingBox(dataConfig)
        }

        override fun stop() {
            stopSingBox()
        }

        override fun isRunning(): Boolean {
            return _isRunning.value
        }

        override fun healthCheck(): HealthCheckResult {
            return if (_isRunning.value && boxCore?.isRunning() == true) {
                HealthCheckResult(1, true, "SingBox running", System.currentTimeMillis())
            } else if (_isRunning.value) {
                HealthCheckResult(1, false, "SingBox starting...", System.currentTimeMillis())
            } else {
                HealthCheckResult(1, false, "SingBox not running", System.currentTimeMillis())
            }
        }

        override fun getTrafficStats(): LongArray {
            return longArrayOf(_trafficRxBytes.value, _trafficTxBytes.value)
        }

        override fun registerCallback(callback: ISingBoxCallback) {
            callbacks.add(callback)
        }

        override fun unregisterCallback(callback: ISingBoxCallback) {
            callbacks.remove(callback)
        }
    }

    override fun onCreate() {
        super.onCreate()
        persistentLogger = PersistentLogger(this)
        createNotificationChannel()
        verifyPermissions()

        serviceScope.launch {
            val repository = ConfigRepository(this@SingBoxService)
            repository.logsEnabledFlow.collect { enabled ->
                // Update logging preference
            }
        }

        serviceScope.launch {
            _logs.value = persistentLogger.readLogs()
        }

        logInfo("SingBoxService onCreate")
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                logInfo("onStartCommand: ACTION_START received")
                val config = readConfigExtra(intent)
                if (config != null) {
                    startSingBox(config)
                } else {
                    startSingBoxFromRepository()
                }
            }
            ACTION_STOP -> {
                logInfo("onStartCommand: ACTION_STOP received")
                stopSingBox()
            }
            null -> {
                logWarn("=== WARNING: Service restarted by system (intent=null) ===")
                if (!_isRunning.value) {
                    logInfo("No config available - service will remain stopped")
                }
            }
        }
        return START_STICKY
    }

    private fun readConfigExtra(intent: Intent): DataSingBoxConfig? = try {
        val parcelable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_CONFIG, SingBoxConfigParcelable::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<SingBoxConfigParcelable>(EXTRA_CONFIG)
        }
        parcelable?.toDataSingBoxConfig()
    } catch (e: Exception) {
        logWarn("Config extra unreadable: ${e.message}")
        null
    }

    override fun onDestroy() {
        stopSingBox()
        super.onDestroy()
    }

    fun startSingBox(config: DataSingBoxConfig) {
        serviceScope.launch {
            try {
                startNode(config)
            } catch (e: Exception) {
                logError("Failed to start SingBox: ${e.message}")
                notifyError("Failed to start - check logs")
            }
        }
    }

    private fun startSingBoxFromRepository() {
        serviceScope.launch {
            val config = try {
                ConfigRepository(this@SingBoxService).configFlow.first()
            } catch (e: Exception) {
                logError("Failed to load config from repository: ${e.message}")
                null
            }
            if (config == null) {
                logError("ACTION_START without a usable config")
            } else {
                startNode(config)
            }
        }
    }

    private suspend fun startNode(config: DataSingBoxConfig) {
        if (_isRunning.value) return

        logInfo("Starting SingBox...")
        announceStarting()

        try {
            stopNode()

            boxCore = BoxCore(this)
            boxCore?.setLogCallback { message ->
                addLog(message.trim())
            }

            val configJson = buildConfigJson(config)
            logDebug("Loading configuration...")
            boxCore?.loadConfig(configJson)

            logDebug("Starting core...")
            boxCore?.start()

            if (boxCore?.isRunning() == true) {
                _isRunning.value = true
                _currentProfile.value = config.profileName
                persistServiceWasRunning(true)

                logInfo("SingBox started successfully")
                updateNotificationRunning()
                startTrafficMonitoring()
            } else {
                throw IllegalStateException("Core failed to start")
            }
        } catch (e: Exception) {
            logError("ERROR starting SingBox: ${e.message}")
            stopNode()
            notifyError("Failed to start - check logs")
        }
    }

    fun stopSingBox() {
        serviceScope.launch { stopNode() }
    }

    private suspend fun stopNode() {
        stopTrafficMonitoring()
        boxCore?.let { core ->
            try {
                core.stop()
            } catch (e: Exception) {
                logWarn("Core stop returned: ${e.message}")
            }
            try {
                core.release()
            } catch (e: Exception) {
                logWarn("Core release returned: ${e.message}")
            }
        }
        boxCore = null
        _isRunning.value = false
        _currentProfile.value = null
        _trafficRxBytes.value = 0
        _trafficTxBytes.value = 0
        persistServiceWasRunning(false)

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
        logInfo("SingBox stopped")
    }

    private fun buildConfigJson(config: DataSingBoxConfig): String {
        // Build sing-box JSON configuration
        return org.json.JSONObject().apply {
            put("log", org.json.JSONObject().apply {
                put("level", config.logLevel)
                put("output", "stdout")
            })
            put("inbounds", buildInbounds(config))
            put("outbounds", buildOutbounds(config))
            put("route", buildRoute(config))
            put("dns", buildDns(config))
        }.toString()
    }

    private fun buildInbounds(config: DataSingBoxConfig): org.json.JSONArray {
        val array = org.json.JSONArray()
        if (config.enableSocks) {
            array.put(org.json.JSONObject().apply {
                put("type", "socks")
                put("tag", "socks-in")
                put("listen", config.socksListen)
                put("listen_port", config.socksPort)
            })
        }
        if (config.enableHttp) {
            array.put(org.json.JSONObject().apply {
                put("type", "http")
                put("tag", "http-in")
                put("listen", config.httpListen)
                put("listen_port", config.httpPort)
            })
        }
        if (config.enableTun) {
            array.put(org.json.JSONObject().apply {
                put("type", "tun")
                put("tag", "tun-in")
                put("inet4_address", config.tunAddress)
                put("mtu", config.tunMtu)
                put("auto_route", config.tunAutoRoute)
                put("strict_route", config.tunStrictRoute)
            })
        }
        return array
    }

    private fun buildOutbounds(config: DataSingBoxConfig): org.json.JSONArray {
        val array = org.json.JSONArray()
        config.outbounds.forEach { outbound ->
            array.put(outbound.toJson())
        }
        return array
    }

    private fun buildRoute(config: DataSingBoxConfig): org.json.JSONObject {
        return org.json.JSONObject().apply {
            put("rules", config.rules.map { it.toJson() })
            put("final", config.finalOutbound)
            put("auto_detect_interface", true)
        }
    }

    private fun buildDns(config: DataSingBoxConfig): org.json.JSONObject {
        return org.json.JSONObject().apply {
            put("servers", config.dnsServers.map { server ->
                org.json.JSONObject().apply {
                    put("address", server)
                    put("strategy", "ipv4_first")
                }
            })
        }
    }

    private fun announceStarting() {
        _isRunning.value = false
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            NOTIFICATION_ID,
            createNotification(
                getString(R.string.notification_starting), 0, 0,
                smallIcon = R.drawable.ic_qs_tile_s
            )
        )
        startForeground(NOTIFICATION_ID, createNotification(
            getString(R.string.notification_starting), 0, 0,
            smallIcon = R.drawable.ic_qs_tile_s
        ))
    }

    private fun updateNotificationRunning() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            NOTIFICATION_ID,
            createNotification(
                getString(R.string.notification_running, _currentProfile.value ?: ""),
                _trafficRxBytes.value, _trafficTxBytes.value,
                smallIcon = R.drawable.ic_qs_tile_s
            )
        )
    }

    private fun notifyError(message: String) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            NOTIFICATION_ID,
            createNotification(message, 0, 0, showStopButton = false)
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "singbox_channel",
                "SingBox Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "SingBox proxy core status"
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun verifyPermissions() {
        // Verify necessary permissions
    }

    private fun createNotification(
        message: String,
        rxBytes: Long,
        txBytes: Long,
        smallIcon: Int = R.drawable.ic_qs_tile_s,
        showStopButton: Boolean = true
    ): Notification {
        val intent = Intent(this, com.hybrid.vpn.ui.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val trafficInfo = if (rxBytes > 0 || txBytes > 0) {
            "↓ ${formatBytes(rxBytes)}  ↑ ${formatBytes(txBytes)}"
        } else ""

        val builder = NotificationCompat.Builder(this, "singbox_channel")
            .setSmallIcon(smallIcon)
            .setContentTitle("SingBox")
            .setContentText(message)
            .setSubText(trafficInfo)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)

        if (showStopButton) {
            val stopIntent = Intent(this, SingBoxService::class.java).apply {
                action = ACTION_STOP
            }
            val stopPendingIntent = PendingIntent.getService(
                this, 0, stopIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(
                R.drawable.ic_stop,
                getString(R.string.stop),
                stopPendingIntent
            )
        }

        return builder.build()
    }

    private fun startTrafficMonitoring() {
        serviceScope.launch {
            while (_isRunning.value) {
                try {
                    val stats = boxCore?.getTrafficStats()
                    if (stats != null) {
                        _trafficRxBytes.value = stats[0]
                        _trafficTxBytes.value = stats[1]
                        notifyTrafficStats(stats[0], stats[1])
                        updateNotificationRunning()
                    }
                } catch (e: Exception) {
                    logError("Error getting traffic stats: ${e.message}")
                }
                delay(1000)
            }
        }
    }

    private fun stopTrafficMonitoring() {
        // Traffic monitoring job will stop when _isRunning becomes false
    }

    private fun notifyTrafficStats(rx: Long, tx: Long) {
        callbacks.forEach { callback ->
            try {
                callback.onTrafficStats(rx, tx)
            } catch (e: Exception) {
                logWarn("Callback error: ${e.message}")
            }
        }
    }

    private fun addLog(message: String) {
        val timestamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        val logEntry = "[$timestamp] $message"

        _logs.value = (_logs.value + logEntry).takeLast(2000)

        serviceScope.launch {
            persistentLogger.appendLog(message)
        }
    }

    private fun logError(message: String) {
        android.util.Log.e(LOG_TAG, message)
        addLog("[E] $message")
    }

    private fun logWarn(message: String) {
        android.util.Log.w(LOG_TAG, message)
        addLog("[W] $message")
    }

    private fun logInfo(message: String) {
        if (BuildConfig.DEBUG) android.util.Log.i(LOG_TAG, message)
        addLog("[I] $message")
    }

    private fun logDebug(message: String) {
        if (BuildConfig.DEBUG) android.util.Log.d(LOG_TAG, message)
        addLog("[D] $message")
    }

    private fun persistServiceWasRunning(running: Boolean) {
        getSharedPreferences("singbox_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("was_running", running).apply()
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_000_000_000 -> String.format("%.1f GB", bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
            bytes >= 1_000 -> String.format("%.1f KB", bytes / 1000.0)
            else -> "$bytes B"
        }
    }

    companion object {
        @Volatile var serviceAlive = false
    }
}

// BoxCore wrapper for libbox
class BoxCore(private val context: Context) {
    private var nativeHandle: Long = 0
    private var logCallback: ((String) -> Unit)? = null

    init {
        System.loadLibrary("box")
    }

    fun setLogCallback(callback: (String) -> Unit) {
        logCallback = callback
        nativeSetLogCallback(nativeHandle, object : NativeLogCallback {
            override fun onLog(message: String) {
                callback(message)
            }
        })
    }

    fun loadConfig(json: String) {
        nativeLoadConfig(nativeHandle, json)
    }

    fun start() {
        nativeStart(nativeHandle)
    }

    fun stop() {
        nativeStop(nativeHandle)
    }

    fun release() {
        nativeRelease(nativeHandle)
        nativeHandle = 0
    }

    fun isRunning(): Boolean {
        return nativeIsRunning(nativeHandle)
    }

    fun getTrafficStats(): LongArray {
        return nativeGetTrafficStats(nativeHandle)
    }

    // Native methods
    private external fun nativeSetLogCallback(handle: Long, callback: NativeLogCallback)
    private external fun nativeLoadConfig(handle: Long, json: String)
    private external fun nativeStart(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeRelease(handle: Long)
    private external fun nativeIsRunning(handle: Long): Boolean
    private external fun nativeGetTrafficStats(handle: Long): LongArray

    interface NativeLogCallback {
        fun onLog(message: String)
    }
}

class SingBoxConfigParcelable {
    companion object {
        fun fromDataSingBoxConfig(config: DataSingBoxConfig): SingBoxConfigParcelable = SingBoxConfigParcelable()
    }
    fun toDataSingBoxConfig(): DataSingBoxConfig = DataSingBoxConfig(
        profileName = "default",
        logLevel = "info",
        enableSocks = true,
        socksListen = "127.0.0.1",
        socksPort = 1080,
        enableHttp = false,
        httpListen = "127.0.0.1",
        httpPort = 8080,
        enableTun = true,
        tunAddress = "172.19.0.1/30",
        tunMtu = 9000,
        tunAutoRoute = true,
        tunStrictRoute = true,
        outbounds = emptyList(),
        rules = emptyList(),
        finalOutbound = "direct",
        dnsServers = listOf("1.1.1.1", "8.8.8.8")
    )
}

data class DataSingBoxConfig(
    val profileName: String,
    val logLevel: String,
    val enableSocks: Boolean,
    val socksListen: String,
    val socksPort: Int,
    val enableHttp: Boolean,
    val httpListen: String,
    val httpPort: Int,
    val enableTun: Boolean,
    val tunAddress: String,
    val tunMtu: Int,
    val tunAutoRoute: Boolean,
    val tunStrictRoute: Boolean,
    val outbounds: List<OutboundConfig>,
    val rules: List<RuleConfig>,
    val finalOutbound: String,
    val dnsServers: List<String>
)

data class OutboundConfig(
    val type: String,
    val tag: String,
    val settings: org.json.JSONObject
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("type", type)
        put("tag", tag)
        put("settings", settings)
    }
}

data class RuleConfig(
    val type: String,
    val outbound: String,
    val domain: List<String> = emptyList(),
    val ip_cidr: List<String> = emptyList()
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("type", type)
        put("outbound", outbound)
        if (domain.isNotEmpty()) put("domain", domain)
        if (ip_cidr.isNotEmpty()) put("ip_cidr", ip_cidr)
    }
}

object ConfigRepository {
    companion object {
        fun applyLocale(context: Context, language: String): Context = context
    }
    fun configFlow: kotlinx.coroutines.flow.Flow<DataSingBoxConfig> = kotlinx.coroutines.flow.flowOf(DataSingBoxConfig(
        profileName = "default",
        logLevel = "info",
        enableSocks = true,
        socksListen = "127.0.0.1",
        socksPort = 1080,
        enableHttp = false,
        httpListen = "127.0.0.1",
        httpPort = 8080,
        enableTun = true,
        tunAddress = "172.19.0.1/30",
        tunMtu = 9000,
        tunAutoRoute = true,
        tunStrictRoute = true,
        outbounds = emptyList(),
        rules = emptyList(),
        finalOutbound = "direct",
        dnsServers = listOf("1.1.1.1", "8.8.8.8")
    ))
    fun logsEnabledFlow: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)
    fun languageFlow: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flowOf("system")
}

class PersistentLogger(private val context: Context) {
    fun readLogs(): List<String> = emptyList()
    fun appendLog(message: String) {}
}