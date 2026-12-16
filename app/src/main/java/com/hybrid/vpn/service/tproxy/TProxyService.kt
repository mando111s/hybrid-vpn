package com.hybrid.vpn.service.tproxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.hybrid.vpn.BuildConfig
import com.hybrid.vpn.R
import com.hybrid.vpn.aidl.HealthCheckResult
import com.hybrid.vpn.aidl.ISingBoxCallback
import com.hybrid.vpn.data.ConfigRepository
import com.hybrid.vpn.data.PersistentLogger
import com.hybrid.vpn.data.SocksTunConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

/**
 * TProxyService - VpnService implementation for SocksTun (tun2socks via hev-socks5-tunnel)
 * Runs in main process, uses JNI to native library
 */
class TProxyService : VpnService() {

    override fun attachBaseContext(newBase: Context) {
        val language = runBlocking { ConfigRepository(newBase).languageFlow.first() }
        super.attachBaseContext(ConfigRepository.Companion.applyLocale(newBase, language))
    }

    private val binder = TProxyBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var persistentLogger: PersistentLogger

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _trafficRxBytes = MutableStateFlow(0L)
    val trafficRxBytes: StateFlow<Long> = _trafficRxBytes.asStateFlow()

    private val _trafficTxBytes = MutableStateFlow(0L)
    val trafficTxBytes: StateFlow<Long> = _trafficTxBytes.asStateFlow()

    private val _tunFd = MutableStateFlow<Int?>(null)
    val tunFd: StateFlow<Int?> = _tunFd.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _healthStatus = MutableStateFlow<HealthCheckResult?>(null)
    val healthStatus: StateFlow<HealthCheckResult?> = _healthStatus.asStateFlow()

    private var lastConfig: SocksTunConfig? = null

    private val LOG_TAG = "TProxyService"
    private val NOTIFICATION_ID = 3
    private val ACTION_START = "com.hybrid.vpn.tproxy.ACTION_START"
    private val ACTION_STOP = "com.hybrid.vpn.tproxy.ACTION_STOP"
    private val EXTRA_CONFIG = "config"

    inner class TProxyBinder : Binder() {
        fun getService(): TProxyService = this@TProxyService
    }

    // Native methods from hev-socks5-tunnel
    companion object {
        init {
            System.loadLibrary("hev-socks5-tunnel")
        }
        @Volatile var serviceAlive = false
    }

    external fun TProxyStartService(configPath: String, tunFd: Int): Int
    external fun TProxyStopService(): Int
    external fun TProxyIsRunning(): Boolean
    external fun TProxyGetStats(): LongArray // [rxBytes, txBytes]
    external fun TProxySetLogCallback(callback: NativeLogCallback)

    interface NativeLogCallback {
        fun onLog(message: String)
    }

    override fun onCreate() {
        super.onCreate()
        persistentLogger = PersistentLogger(this)
        createNotificationChannel()

        serviceScope.launch {
            _logs.value = persistentLogger.readLogs()
        }

        TProxySetLogCallback(object : NativeLogCallback {
            override fun onLog(message: String) {
                addLog(message.trim())
            }
        })

        logInfo("TProxyService onCreate")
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
                    startTProxy(config)
                } else {
                    startTProxyFromRepository()
                }
            }
            ACTION_STOP -> {
                logInfo("onStartCommand: ACTION_STOP received")
                stopTProxy()
            }
            null -> {
                logWarn("=== WARNING: Service restarted by system (intent=null) ===")
                if (!_isRunning.value && lastConfig != null) {
                    logInfo("Attempting automatic restart with last config")
                    startTProxy(lastConfig!!)
                }
            }
        }
        return START_STICKY
    }

    private fun readConfigExtra(intent: Intent): SocksTunConfig? = try {
        val parcelable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_CONFIG, SocksTunConfigParcelable::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<SocksTunConfigParcelable>(EXTRA_CONFIG)
        }
        parcelable?.toSocksTunConfig()
    } catch (e: Exception) {
        logWarn("Config extra unreadable: ${e.message}")
        null
    }

    override fun onDestroy() {
        stopTProxy()
        super.onDestroy()
    }

    fun startTProxy(config: SocksTunConfig) {
        serviceScope.launch {
            try {
                startNode(config)
            } catch (e: Exception) {
                logError("Failed to start TProxy: ${e.message}")
                notifyError("Failed to start - check logs")
            }
        }
    }

    private fun startTProxyFromRepository() {
        serviceScope.launch {
            val config = try {
                ConfigRepository(this@TProxyService).socksTunConfigFlow.first()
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

    private suspend fun startNode(config: SocksTunConfig) {
        if (_isRunning.value) return

        logInfo("Starting TProxy (SocksTun)...")
        announceStarting()

        try {
            stopNode()
            lastConfig = config

            // Prepare config file for native library
            val configFile = writeConfigFile(config)
            logDebug("Config written to: ${configFile.absolutePath}")

            // Establish VPN interface
            val builder = Builder()
            builder.setSession("HybridVPN_TProxy")
            builder.addAddress("10.0.0.1", 24)
            builder.addRoute("0.0.0.0", 0)
            // Allow bypass for selected apps (will be configured via addAllowedApplication)
            config.allowedApps.forEach { pkg ->
                builder.addAllowedApplication(pkg)
            }
            config.disallowedApps.forEach { pkg ->
                builder.addDisallowedApplication(pkg)
            }

            // Exclude local networks if configured
            if (config.bypassLocalNetworks) {
                builder.addDisallowedRoute("10.0.0.0", 8)
                builder.addDisallowedRoute("172.16.0.0", 12)
                builder.addDisallowedRoute("192.168.0.0", 16)
                builder.addDisallowedRoute("127.0.0.0", 8)
            }

            val tunInterface = builder.establish()
            val tunFd = tunInterface.fileDescriptor

            logDebug("TUN interface established, fd=$tunFd")
            _tunFd.value = tunFd

            // Start native tunnel
            val result = TProxyStartService(configFile.absolutePath, tunFd)
            if (result != 0) {
                throw RuntimeException("TProxyStartService failed with code: $result")
            }

            _isRunning.value = true
            persistServiceWasRunning(true)

            logInfo("TProxy started successfully")
            updateNotificationRunning()
            startTrafficMonitoring()

            // Clean up config file after start
            configFile.delete()
        } catch (e: Exception) {
            logError("ERROR starting TProxy: ${e.message}")
            stopNode()
            notifyError("Failed to start - check logs")
        }
    }

    fun stopTProxy() {
        serviceScope.launch { stopNode() }
    }

    private suspend fun stopNode() {
        stopTrafficMonitoring()

        if (_isRunning.value) {
            val result = TProxyStopService()
            if (result != 0) {
                logWarn("TProxyStopService returned: $result")
            }
        }

        _isRunning.value = false
        _trafficRxBytes.value = 0
        _trafficTxBytes.value = 0
        _tunFd.value = null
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
        logInfo("TProxy stopped")
    }

    private fun writeConfigFile(config: SocksTunConfig): java.io.File {
        val configDir = cacheDir
        val configFile = java.io.File(configDir, "tproxy.conf")

        val yaml = buildString {
            appendLine("misc:")
            appendLine("  log_level: ${config.logLevel}")
            appendLine("  interface_name: ${config.interfaceName}")
            appendLine()
            appendLine("tunnel:")
            appendLine("  type: ${config.tunnelType}")
            appendLine("  address: ${config.tunnelAddress}")
            appendLine("  port: ${config.tunnelPort}")
            appendLine()
            appendLine("socks5:")
            appendLine("  address: ${config.socksAddress}")
            appendLine("  port: ${config.socksPort}")
            if (config.socksUsername.isNotBlank() && config.socksPassword.isNotBlank()) {
                appendLine("  username: ${config.socksUsername}")
                appendLine("  password: ${config.socksPassword}")
            }
            appendLine()
            appendLine("mapdns:")
            appendLine("  enabled: ${config.mapDnsEnabled}")
            if (config.mapDnsAddress.isNotBlank()) {
                appendLine("  address: ${config.mapDnsAddress}")
            }
        }

        configFile.writeText(yaml)
        return configFile
    }

    private fun announceStarting() {
        _isRunning.value = false
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            NOTIFICATION_ID,
            createNotification(
                getString(R.string.notification_starting), 0, 0,
                smallIcon = R.drawable.ic_qs_tile_t
            )
        )
        startForeground(NOTIFICATION_ID, createNotification(
            getString(R.string.notification_starting), 0, 0,
            smallIcon = R.drawable.ic_qs_tile_t
        ))
    }

    private fun updateNotificationRunning() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(
            NOTIFICATION_ID,
            createNotification(
                getString(R.string.notification_running),
                _trafficRxBytes.value, _trafficTxBytes.value,
                smallIcon = R.drawable.ic_qs_tile_t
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
                "tproxy_channel",
                "SocksTun VPN Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "SocksTun (tun2socks) VPN tunnel status"
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(
        message: String,
        rxBytes: Long,
        txBytes: Long,
        smallIcon: Int = R.drawable.ic_qs_tile_t,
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

        val builder = NotificationCompat.Builder(this, "tproxy_channel")
            .setSmallIcon(smallIcon)
            .setContentTitle("SocksTun")
            .setContentText(message)
            .setSubText(trafficInfo)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)

        if (showStopButton) {
            val stopIntent = Intent(this, TProxyService::class.java).apply {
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
                    val stats = TProxyGetStats()
                    if (stats.size >= 2) {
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
        // Job stops when _isRunning becomes false
    }

    private fun notifyTrafficStats(rx: Long, tx: Long) {
        // Can notify callbacks if needed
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
        getSharedPreferences("tproxy_prefs", Context.MODE_PRIVATE)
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
}

class SocksTunConfigParcelable {
    companion object {
        fun fromSocksTunConfig(config: SocksTunConfig): SocksTunConfigParcelable = SocksTunConfigParcelable()
    }
    fun toSocksTunConfig(): SocksTunConfig = SocksTunConfig(
        logLevel = "info",
        interfaceName = "tun0",
        tunnelType = "tcp",
        tunnelAddress = "127.0.0.1",
        tunnelPort = 1080,
        socksAddress = "127.0.0.1",
        socksPort = 1080,
        socksUsername = "",
        socksPassword = "",
        mapDnsEnabled = false,
        mapDnsAddress = "",
        allowedApps = emptyList(),
        disallowedApps = emptyList(),
        bypassLocalNetworks = true
    )
}

object ConfigRepository {
    companion object {
        fun applyLocale(context: Context, language: String): Context = context
    }
    fun socksTunConfigFlow: kotlinx.coroutines.flow.Flow<SocksTunConfig> = kotlinx.coroutines.flow.flowOf(SocksTunConfig(
        logLevel = "info",
        interfaceName = "tun0",
        tunnelType = "tcp",
        tunnelAddress = "127.0.0.1",
        tunnelPort = 1080,
        socksAddress = "127.0.0.1",
        socksPort = 1080,
        socksUsername = "",
        socksPassword = "",
        mapDnsEnabled = false,
        mapDnsAddress = "",
        allowedApps = emptyList(),
        disallowedApps = emptyList(),
        bypassLocalNetworks = true
    ))
}

class PersistentLogger(private val context: Context) {
    fun readLogs(): List<String> = emptyList()
    fun appendLog(message: String) {}
}