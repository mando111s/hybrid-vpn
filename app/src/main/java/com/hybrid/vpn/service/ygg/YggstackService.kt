package com.hybrid.vpn.service.ygg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.hybrid.vpn.BuildConfig
import com.hybrid.vpn.R
import com.hybrid.vpn.data.ConfigRepository
import com.hybrid.vpn.data.PersistentLogger
import com.hybrid.vpn.data.YggstackConfig
import com.hybrid.vpn.engine.EngineFactory
import com.hybrid.vpn.engine.NativeEngine
import com.hybrid.vpn.engine.NativeLogCallback
import com.hybrid.vpn.engine.NativePeersCallback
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
 * Yggstack Foreground Service running in :ygg process
 * Wraps the original YggstackService logic and exposes AIDL interface
 */
class YggstackService : Service() {

    override fun attachBaseContext(newBase: Context) {
        val language = runBlocking { ConfigRepository(newBase).languageFlow.first() }
        super.attachBaseContext(ConfigRepository.Companion.applyLocale(newBase, language))
    }

    private val binder = YggstackBinder()
    @Volatile private var yggstack: NativeEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var persistentLogger: PersistentLogger
    private var peerDetailsJob: Job? = null
    private var portStatsJob: Job? = null
    private lateinit var sharedPreferences: android.content.SharedPreferences

    private var peerDetailsSubscriptionJob: Job? = null
    private var portStatsSubscriptionJob: Job? = null

    private var idlePowerSaveMonitorJob: Job? = null
    private val placeholderListeners = mutableListOf<PlaceholderListener>()
    private val wakeTriggerLock = Any()
    @Volatile private var wakeInProgress = false

    @Volatile private var pacServer: PacServer? = null

    private val PLACEHOLDER_BIND_ATTEMPTS = 10
    private val PLACEHOLDER_BIND_RETRY_DELAY_MS = 500L

    private val BLINK_INTERVAL_MS = 1000L

    private val heldSpliceSockets = java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>()
    private val heldSpliceJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()
    private val SPLICE_HOLD_TIMEOUT_MS = 25_000L
    private val SPLICE_READY_POLL_MS = 250L
    private val SPLICE_UPSTREAM_CONNECT_TIMEOUT_MS = 3_000L

    private val _isTransitioning = MutableStateFlow(false)
    val isTransitioning: StateFlow<Boolean> = _isTransitioning.asStateFlow()
    private val lifecycle = LifecycleQueue(serviceScope).session(
        cleanup = {
            try {
                stopNode(enterPowerSaveIdle = false, destroying = true)
            } finally {
                serviceScope.cancel()
            }
        },
        failure = { error -> logError("Lifecycle operation failed: ${error.message}") }
    )

    private var screenStateReceiver: BroadcastReceiver? = null
    @Volatile private var screenOn: Boolean = true
    private val mainHandler = Handler(Looper.getMainLooper())

    private enum class NetworkType {
        NONE, WIFI, CELLULAR, ETHERNET, VPN, OTHER
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val connectivityManager by lazy {
        getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }
    private val wifiManager by lazy {
        applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    }
    private val networkTypeMap = mutableMapOf<Long, NetworkType>()
    private var currentNetworkType = NetworkType.NONE
    private var lastNetworkType: String? = null
    private var lastNetworkChangeTime: Long = 0
    private var lastNetworkRetryTime: Long = 0
    private val NETWORK_CHANGE_DEBOUNCE_MS = 5000L
    private val NETWORK_STABILIZATION_DELAY_MS = 300L
    private val FLAP_PROTECTION_COOLDOWN_MS = 500L
    private var isOnWifi: Boolean = false
    private var isInitialNetworkCallback: Boolean = true
    private var hasNoNetwork: Boolean = true
    private var networkRetryJob: Job? = null

    private val PEER_CACHE_MAX_SIZE = 10
    private val PEER_CACHE_STALE_TIME_MS = 60 * 60 * 1000L
    private val PEER_CACHE_UPDATE_INTERVAL_MS = 60 * 1000L
    private var peerCacheUpdateJob: Job? = null

    private var lastConfig: YggstackConfig? = null
    private var crashRestartAttempts = 0

    @Volatile private var logsEnabled: Boolean = true
    private var currentLogLevel: String = "error"

    private val _appliedLogging = MutableStateFlow<Pair<String, Boolean>?>(null)
    val appliedLogging: StateFlow<Pair<String, Boolean>?> = _appliedLogging.asStateFlow()

    @Volatile private var lastRawListenersJSON: String? = null

    private var lastNotificationStatus: String? = null
    private var lastNotificationPeerCount = -1
    private var lastNotificationTotalPeerCount = -1
    private var lastNotificationYggdrasilIp: String? = null
    private var lastNotificationIcon = 0

    private enum class ConnectivityState { WAITING, CONNECTED }
    @Volatile private var connectivityState = ConnectivityState.WAITING
    @Volatile private var blinkShowIcon = true
    private var blinkJob: Job? = null

    @Volatile private var lastPeersSnapshot: String? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isPowerSaveIdle = MutableStateFlow(false)
    val isPowerSaveIdle: StateFlow<Boolean> = _isPowerSaveIdle.asStateFlow()

    private val _idleCountdownSeconds = MutableStateFlow<Long?>(null)
    val idleCountdownSeconds: StateFlow<Long?> = _idleCountdownSeconds.asStateFlow()

    private val _powerSaveIdleSince = MutableStateFlow<Long?>(null)
    val powerSaveIdleSince: StateFlow<Long?> = _powerSaveIdleSince.asStateFlow()

    private val _isSessionActive = MutableStateFlow(false)
    val isSessionActive: StateFlow<Boolean> = _isSessionActive.asStateFlow()

    private val _pingSession = MutableStateFlow<PingSessionState?>(null)
    val pingSession: StateFlow<PingSessionState?> = _pingSession.asStateFlow()

    private val pingSessionTag = AtomicInteger(0)

    private val _powerSaveUpMillis = MutableStateFlow(0L)
    val powerSaveUpMillis: StateFlow<Long> = _powerSaveUpMillis.asStateFlow()

    private val _powerSaveIdleMillis = MutableStateFlow(0L)
    val powerSaveIdleMillis: StateFlow<Long> = _powerSaveIdleMillis.asStateFlow()

    private val _powerSaveStateSince = MutableStateFlow(0L)
    val powerSaveStateSince: StateFlow<Long> = _powerSaveStateSince.asStateFlow()

    private val _yggdrasilIp = MutableStateFlow<String?>(null)
    val yggdrasilIp: StateFlow<String?> = _yggdrasilIp.asStateFlow()

    private val _yggdrasilPublicKey = MutableStateFlow<String?>(null)
    val yggdrasilPublicKey: StateFlow<String?> = _yggdrasilPublicKey.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _peerCount = MutableStateFlow(0)
    val peerCount: StateFlow<Int> = _peerCount.asStateFlow()

    private val _totalPeerCount = MutableStateFlow(0)
    val totalPeerCount: StateFlow<Int> = _totalPeerCount.asStateFlow()

    private val _connectedPeerUris = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerUris: StateFlow<Set<String>> = _connectedPeerUris.asStateFlow()

    private val bestPeerSelector by lazy {
        BestPeerSelector(serviceScope, selectorCommands).also { it.start() }
    }
    val bestPeerSelection: StateFlow<BestPeerSelector.SelectionState>
        get() = bestPeerSelector.state

    private val selectorCommands = object : BestPeerSelector.Commands {
        override fun addPeer(rawUri: String) {
            try {
                yggstack?.addLivePeer(withMaxBackoff(rawUri))
            } catch (e: Exception) {
                logWarn("Best one: error re-dialing $rawUri: ${e.message}")
            }
        }

        override fun removePeer(rawUri: String) {
            val fullUri = withMaxBackoff(rawUri)
            try {
                yggstack?.removeLivePeer(fullUri)
                if (fullUri != rawUri) {
                    yggstack?.removeLivePeer(rawUri)
                }
            } catch (e: Exception) {
                logWarn("Best one: error parking $rawUri: ${e.message}")
            }
        }

        override fun log(message: String) = logInfo(message)
    }

    val isConnected: StateFlow<Boolean> = _peerCount
        .map { it > 0 }
        .stateIn(serviceScope, SharingStarted.Eagerly, false)

    private val _portChecks = MutableStateFlow<Map<String, PortCheckState>>(emptyMap())
    val portChecks: StateFlow<Map<String, PortCheckState>> = _portChecks.asStateFlow()

    private val _peerDetailsJSON = MutableSharedFlow<String>(replay = 1)
    val peerDetailsJSON: SharedFlow<String> = _peerDetailsJSON.asSharedFlow()

    private val _portStatsJSON = MutableSharedFlow<String>(replay = 1)
    val portStatsJSON: SharedFlow<String> = _portStatsJSON.asSharedFlow()

    private data class ListenerCounters(val totalConns: Long, val rxBytes: Long, val txBytes: Long)
    private val rawPortCounters = java.util.concurrent.ConcurrentHashMap<String, ListenerCounters>()
    private val cumulativePortCounters = java.util.concurrent.ConcurrentHashMap<String, ListenerCounters>()

    private data class PeerCounters(val rxBytes: Long, val txBytes: Long)
    private val rawPeerCounters = java.util.concurrent.ConcurrentHashMap<String, PeerCounters>()
    private val cumulativePeerCounters = java.util.concurrent.ConcurrentHashMap<String, PeerCounters>()
    private val peerReconnectCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val peerWasUp = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val everConnectedPeers = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private val _generatedPrivateKey = MutableStateFlow<String?>(null)
    val generatedPrivateKey: StateFlow<String?> = _generatedPrivateKey.asStateFlow()

    private val _fullConfigJSON = MutableStateFlow<String>("")
    val fullConfigJSON: StateFlow<String> = _fullConfigJSON.asStateFlow()

    private var portCheckJob: Job? = null
    private val MAX_CRASH_RESTART_ATTEMPTS = 3
    private val MAX_LOG_ENTRIES = 2000
    private val LOG_TAG = "YggstackService"
    private val NOTIFICATION_ID = 1
    private val PREFS_NAME = "yggstack_service_prefs"
    private val PREF_WAS_RUNNING = "was_running"
    private val ACTION_START = "com.hybrid.vpn.ygg.ACTION_START"
    private val ACTION_STOP = "com.hybrid.vpn.ygg.ACTION_STOP"
    private val ACTION_WAKE_NOW = "com.hybrid.vpn.ygg.ACTION_WAKE_NOW"
    private val EXTRA_CONFIG = "config"

    private var callbacks = java.util.Collections.synchronizedList(mutableListOf<com.hybrid.vpn.aidl.IYggstackCallback>())

    inner class YggstackBinder : Binder() {
        fun getService(): YggstackService = this@YggstackService
    }

    override fun onCreate() {
        super.onCreate()
        persistentLogger = PersistentLogger(this)
        sharedPreferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        createNotificationChannel()
        verifyPermissions()

        serviceScope.launch {
            val repository = ConfigRepository(this@YggstackService)
            repository.logsEnabledFlow.collect { enabled ->
                logsEnabled = enabled
            }
        }

        serviceScope.launch {
            _logs.value = persistentLogger.readLogs()
        }

        loadLastConfigFromPreferences()
        logInfo("Service onCreate: lastConfig ${if (lastConfig != null) "loaded" else "not found"}")
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (_logs.value.isEmpty() && logsEnabled) {
                    val deviceInfo = buildString {
                        appendLine("=== Android Device Information ===")
                        appendLine("Manufacturer: ${Build.MANUFACTURER}")
                        appendLine("Model: ${Build.MODEL}")
                        appendLine("Device: ${Build.DEVICE}")
                        appendLine("Android Version: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                        appendLine("Build ID: ${Build.ID}")
                        append("=================================")
                    }
                    addLogBatch(deviceInfo)
                }
                logInfo("onStartCommand: ACTION_START received")
                val config = readConfigExtra(intent)
                if (config != null) {
                    startYggstack(config)
                } else {
                    startYggstackFromRepository()
                }
            }
            ACTION_STOP -> {
                logInfo("onStartCommand: ACTION_STOP received")
                stopYggstack()
            }
            ACTION_WAKE_NOW -> {
                logInfo("onStartCommand: ACTION_WAKE_NOW received")
                wakeNow("manual")
            }
            null -> {
                logWarn("=== WARNING: Service restarted by system (intent=null) ===")
                logWarn("This indicates the app/service was killed by the system")
                if (lastConfig != null && !_isRunning.value) {
                    logInfo("Attempting automatic restart with last config after system kill")
                    startYggstack(lastConfig!!)
                } else if (_isRunning.value) {
                    logInfo("Service claims to be running - checking state consistency")
                } else {
                    logInfo("No config available - service will remain stopped")
                    logInfo("User must manually restart the service")
                }
            }
        }
        return START_STICKY
    }

    private fun readConfigExtra(intent: Intent): YggstackConfig? = try {
        val parcelable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_CONFIG, YggstackConfigParcelable::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<YggstackConfigParcelable>(EXTRA_CONFIG)
        }
        parcelable?.toYggstackConfig()
    } catch (e: Exception) {
        logWarn("Config extra unreadable (${e.javaClass.simpleName}: ${e.message}) - starting from repository config")
        null
    }

    override fun onDestroy() {
        unregisterScreenStateReceiver()
        stopPacServer()
        lifecycle.destroy()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        logInfo("=== onTaskRemoved called - app task removed from recent apps ===")
        logInfo("Reason: User swiped app away from recents or system cleared task")
        logInfo("Current state: isRunning=${_isRunning.value}, hasConfig=${lastConfig != null}")

        super.onTaskRemoved(rootIntent)

        if (_isRunning.value && lastConfig != null) {
            logInfo("Service was running - scheduling restart with saved config")
            logInfo("Config has ${lastConfig!!.peers.size} peer(s)")

            sharedPreferences.edit().putBoolean(PREF_WAS_RUNNING, true).apply()

            val restartIntent = Intent(applicationContext, YggstackService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CONFIG, YggstackConfigParcelable.fromYggstackConfig(lastConfig!!))
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(restartIntent)
            } else {
                startService(restartIntent)
            }

            logInfo("Restart intent sent - service will be recreated by system")
        } else if (!_isRunning.value && lastConfig != null) {
            logInfo("Service was stopped - will not restart (config preserved for manual restart)")
            sharedPreferences.edit().putBoolean(PREF_WAS_RUNNING, false).apply()
        } else {
            logInfo("No configuration available - service will remain stopped")
            sharedPreferences.edit().putBoolean(PREF_WAS_RUNNING, false).apply()
        }
    }

    fun startYggstack(config: YggstackConfig) {
        announceStarting()
        lifecycle.submit(acquire = true) { startNode(config) }
    }

    private fun startYggstackFromRepository() {
        announceStarting()
        lifecycle.submit(acquire = true) {
            val config = try {
                ConfigRepository(applicationContext).configFlow.first()
            } catch (e: Exception) {
                logError("Failed to load config from repository: ${e.message}")
                null
            }
            if (config == null) {
                logError("ACTION_START without a usable config (no extra, repository unreadable) - not starting")
            } else {
                startNode(config)
            }
        }
    }

    private fun announceStarting() {
        lifecycle.publish {
            if (!_isSessionActive.value) {
                connectivityState = ConnectivityState.WAITING
                blinkShowIcon = true
                invalidateNotificationDedupe()
                startForeground(
                    NOTIFICATION_ID,
                    createNotification(
                        getString(R.string.notification_waiting_for_peers), 0, 0,
                        smallIcon = R.drawable.ic_qs_tile_y
                    )
                )
                startBlink()
            }
        }
    }

    private suspend fun startNode(config: YggstackConfig, recovering: Boolean = false) {
        if (lifecycle.isDestroyed || _isRunning.value) return
        _isTransitioning.value = true
        try {
                stopPlaceholderListeners()
                lastConfig = config
                saveLastConfigToPreferences(config)
                logDebug("Config saved to persistent storage")
                if (!recovering) crashRestartAttempts = 0

                stopNativeNode()
                if (lifecycle.isDestroyed) return
                logInfo("Starting Yggstack...")
                yggstack = EngineFactory.create()

                if (logsEnabled) {
                    yggstack?.setLogCallback(NativeLogCallback { message ->
                        addLog(message.trim())
                    })
                }

                yggstack?.setPeersCallback(NativePeersCallback { json ->
                    serviceScope.launch { applyPeersSnapshot(json) }
                })

                val logLevel = config.logLevel
                currentLogLevel = logLevel
                _appliedLogging.value = logLevel to logsEnabled
                yggstack?.setLogLevel(logLevel)
                logInfo("Log level: $logLevel")

                logDebug("Loading configuration...")
                logInfo("Config summary: ${config.peers.size} peer(s), multicast=${config.multicastBeacon || config.multicastListen}, listen=${config.listenEntries.size}(enabled=${config.listenEnabled}), proxy=${config.proxyEnabled}")
                val configJson = buildConfigJson(config)

                _fullConfigJSON.value = sanitizeConfigJson(configJson)

                logDebug("Calling loadConfigJSON...")
                yggstack?.loadConfig(configJson)
                logInfo("Config loaded successfully")

                val socksAddress = if (config.proxyEnabled && config.socksEnabled && config.socksProxy.isNotBlank()) {
                    config.socksProxy
                } else {
                    ""
                }

                val httpAddress = if (config.proxyEnabled && config.httpEnabled && config.httpProxy.isNotBlank()) {
                    config.httpProxy
                } else {
                    ""
                }

                val dnsServer = if (config.proxyEnabled &&
                    (config.dnsServer.isNotBlank() || config.dnsServer2.isNotBlank())
                ) {
                    listOf(config.dnsServer, config.dnsServer2)
                        .filter { it.isNotBlank() }
                        .map { ConfigRepository.normalizeDnsServer(it) }
                        .distinct()
                        .joinToString(",")
                } else {
                    ""
                }

                ensurePacServer(config)

                yggstack?.clearLocalMappings()
                yggstack?.clearRemoteMappings()

                _portStatsJSON.resetReplayCache()

                setupPortMappings(config)

                if ((config.multicastBeacon || config.multicastListen) && checkNetworkType()) {
                    logInfo("Multicast enabled (beacon=${config.multicastBeacon}, listen=${config.multicastListen}) and on WiFi - acquiring MulticastLock")
                    isOnWifi = true
                    acquireMulticastLock()
                } else if (config.multicastBeacon || config.multicastListen) {
                    logInfo("Multicast enabled but not on WiFi - MulticastLock not acquired")
                    isOnWifi = false
                } else {
                    logInfo("Multicast disabled - skipping MulticastLock")
                    isOnWifi = false
                }

                if (checkNetworkType()) {
                    acquireWifiLock()
                }

                acquireWakeLock()

                logDebug("Calling start() with SOCKS='$socksAddress', HTTP='$httpAddress', DNS='$dnsServer'...")
                yggstack?.start(socksAddress, httpAddress, dnsServer)
                logInfo("Start() completed successfully")

                if (lifecycle.isDestroyed) return
                _yggdrasilIp.value = yggstack?.getAddress()

                logDebug("Setting service running state...")
                val wasIdle = _isPowerSaveIdle.value
                lifecycle.publish {
                    _isRunning.value = true
                    _isSessionActive.value = true
                }
                if (lifecycle.isDestroyed) return
                persistServiceWasRunning(true)
                _peerCount.value = 0
                _connectedPeerUris.value = emptySet()
                portCheckJob?.cancel()
                portCheckJob = null
                _portChecks.value = emptyMap()
                lastPeersSnapshot = null
                stopPlaceholderListeners()
                _isPowerSaveIdle.value = false
                _powerSaveIdleSince.value = null
                val stateChangedAt = System.currentTimeMillis()
                if (wasIdle) {
                    _powerSaveIdleMillis.value += (stateChangedAt - _powerSaveStateSince.value).coerceAtLeast(0)
                } else {
                    _powerSaveUpMillis.value = 0
                    _powerSaveIdleMillis.value = 0
                    clearSessionPortCounters()
                    clearSessionPeerCounters()
                }
                _powerSaveStateSince.value = stateChangedAt
                logInfo("Service state updated: isRunning=true")

                registerNetworkCallback()

                if (config.multicastListen) {
                    logInfo("Multicast listen enabled - starting peer cache updater")
                    startPeerCacheUpdater()
                }

                cleanupPeerCache()

                logInfo("Yggstack started successfully")
                val baseline = lastPeersSnapshot
                if (baseline != null) {
                    applyPeersSnapshot(baseline)
                } else {
                    enterWaitingForPeers()
                }

                startPeerDetailsSubscriptionMonitor()
                startPortStatsSubscriptionMonitor()

                syncPowerSaveMonitor(config)
                syncScreenStateReceiver()

                armBestPeerSelector(config)

        } catch (e: Exception) {
            logError("ERROR starting Yggstack: ${e.message}")
            stopNode(enterPowerSaveIdle = false, destroying = lifecycle.isDestroyed)
            lifecycle.publish {
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.notify(
                    NOTIFICATION_ID,
                    createNotification("Failed to start - check logs", 0, 0, showStopButton = false)
                )
            }
        } finally {
            wakeInProgress = false
            _isTransitioning.value = false
        }
    }

    fun stopYggstack(enterPowerSaveIdle: Boolean = false) {
        lifecycle.submit { stopNode(enterPowerSaveIdle) }
    }

    private suspend fun stopNode(enterPowerSaveIdle: Boolean, destroying: Boolean = false) {
        if (enterPowerSaveIdle && (!_isRunning.value || !_isSessionActive.value)) return
        _isTransitioning.value = true
        try {
            bestPeerSelector.post(BestPeerSelector.Msg.NodeStopped)
            stopNodeObservers()
            stopBlink()
            stopPlaceholderListeners()
            if (!enterPowerSaveIdle) abortSplices()
            try {
                stopNativeNode()
            } finally {
                releaseWifiLock()
                releaseMulticastLock()
                releaseWakeLock()
            }
            _isRunning.value = false
            _yggdrasilIp.value = null
            _yggdrasilPublicKey.value = null
            _peerCount.value = 0
            _totalPeerCount.value = 0
            _connectedPeerUris.value = emptySet()
            portCheckJob?.cancel()
            portCheckJob = null
            _portChecks.value = emptyMap()
            _generatedPrivateKey.value = null
            hasNoNetwork = false
            _pingSession.value = _pingSession.value?.let {
                if (it.running) it.copy(running = false, doneReason = "stopped") else it
            }

            if (enterPowerSaveIdle && !lifecycle.isDestroyed) {
                lastRawListenersJSON?.let { raw ->
                    val accumulated = accumulatePortStats(raw)
                    if (accumulated != "[]") _portStatsJSON.emit(accumulated)
                }
                val poweredDownAt = System.currentTimeMillis()
                _powerSaveUpMillis.value += (poweredDownAt - _powerSaveStateSince.value).coerceAtLeast(0)
                _powerSaveStateSince.value = poweredDownAt
                lifecycle.publish {
                    _isPowerSaveIdle.value = true
                    _powerSaveIdleSince.value = poweredDownAt
                    updateIdlePowerSaveNotification()
                    lastConfig?.let { startPlaceholderListeners(it) }
                }
                logInfo("Power Save: node powered down, listening for wake triggers")
            } else {
                abortSplices()
                _isPowerSaveIdle.value = false
                _powerSaveIdleSince.value = null
                _isSessionActive.value = false
                syncScreenStateReceiver()
                _powerSaveUpMillis.value = 0
                _powerSaveIdleMillis.value = 0
                _powerSaveStateSince.value = 0
                clearSessionPortCounters()
                lastRawListenersJSON = null
                _portStatsJSON.resetReplayCache()
                clearSessionPeerCounters()
                _peerDetailsJSON.resetReplayCache()
                persistServiceWasRunning(false)
                if (!destroying && !lifecycle.isDestroyed) {
                    val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    notificationManager.cancel(NOTIFICATION_ID)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    } else {
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                    }
                    stopSelf()
                }
            }
        } finally {
            _isTransitioning.value = false
        }
    }

    private fun stopNativeNode() {
        yggstack?.let { instance ->
            try {
                instance.stop()
            } catch (e: Exception) {
                logWarn("Native stop returned: ${e.message}")
            }
            try {
                instance.release()
            } catch (e: Exception) {
                logWarn("Native release returned: ${e.message}")
            }
        }
        yggstack = null
    }

    private suspend fun stopNodeObservers() {
        unregisterNetworkCallback()
        val jobs = listOfNotNull(
            peerDetailsSubscriptionJob, portStatsSubscriptionJob,
            peerDetailsJob, portStatsJob, idlePowerSaveMonitorJob,
            peerCacheUpdateJob, networkRetryJob
        )
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
        peerDetailsSubscriptionJob = null
        portStatsSubscriptionJob = null
        peerDetailsJob = null
        portStatsJob = null
        idlePowerSaveMonitorJob = null
        peerCacheUpdateJob = null
        networkRetryJob = null
        _idleCountdownSeconds.value = null
    }

    fun updateLiveConfig(config: YggstackConfig) {
        lastConfig = config
        saveLastConfigToPreferences(config)
        pacServer?.let { srv ->
            if (config.proxyEnabled && config.pacEnabled) {
                srv.update(PacGenerator.generate(config))
            }
        }
        val updatedJson = buildConfigJson(config)
        _fullConfigJSON.value = sanitizeConfigJson(updatedJson)
    }

    private fun ensurePacServer(config: YggstackConfig) {
        val wanted = config.proxyEnabled && config.pacEnabled &&
            ((config.httpEnabled && config.httpProxy.isNotBlank()) ||
                (config.socksEnabled && config.socksProxy.isNotBlank()))
        if (!wanted) {
            stopPacServer()
            return
        }
        val existing = pacServer
        if (existing != null) {
            existing.update(PacGenerator.generate(config))
            return
        }
        val server = PacServer(config.pacPort, PacGenerator.PAC_PATH, config.pacIp)
        if (server.start(PacGenerator.generate(config))) {
            pacServer = server
            logInfo("PAC server listening on ${PacGenerator.pacUrl(config.pacIp, config.pacPort)} (${if (config.pacAllTraffic) "all traffic" else "ygg only"})")
        } else {
            logError("PAC server: port ${config.pacPort} unavailable — set a different PAC port")
            pacServer = null
        }
    }

    private fun stopPacServer() {
        pacServer?.let { srv ->
            srv.stop()
            logInfo("PAC server stopped")
        }
        pacServer = null
    }

    private fun withMaxBackoff(rawUri: String): String {
        if (lastConfig?.maxBackoffEnabled == false) {
            return rawUri
        }
        val maxBackoffValue = "${lastConfig?.maxBackoff ?: 5}s"
        return when {
            rawUri.contains("maxbackoff=") -> rawUri
            rawUri.contains("?") -> "$rawUri&maxbackoff=$maxBackoffValue"
            else -> "$rawUri?maxbackoff=$maxBackoffValue"
        }
    }

    private fun selectionCandidates(config: YggstackConfig): List<String> =
        config.peers.filter { it !in config.disabledPeers }

    private fun notifyBestSelectorNetworkChanged() {
        if (_isRunning.value && lastConfig?.peerSelectionMode == PeerSelectionMode.BEST) {
            bestPeerSelector.post(BestPeerSelector.Msg.NetworkChanged)
        }
    }

    private fun armBestPeerSelector(config: YggstackConfig) {
        bestPeerSelector.post(
            BestPeerSelector.Msg.ConfigChanged(
                enabled = config.peerSelectionMode == PeerSelectionMode.BEST,
                candidates = selectionCandidates(config)
            )
        )
        if (config.peerSelectionMode == PeerSelectionMode.BEST && _isRunning.value) {
            serviceScope.launch {
                try {
                    yggstack?.getPeersJson()?.let { applyPeersSnapshot(it) }
                } catch (e: Exception) {
                    logWarn("Best one: snapshot kick failed: ${e.message}")
                }
            }
        }
    }

    fun applyPeerSelectionMode(config: YggstackConfig) {
        if (_isRunning.value || _isPowerSaveIdle.value) {
            updateLiveConfig(config)
            armBestPeerSelector(config)
        }
    }

    fun addLivePeer(rawUri: String) {
        serviceScope.launch {
            try {
                val fullUri = withMaxBackoff(rawUri)
                yggstack?.addLivePeer(fullUri)
                logInfo("Live peer added: $rawUri")
            } catch (e: Exception) {
                logError("Error adding live peer $rawUri: ${e.message}")
            }
        }
    }

    fun removeLivePeer(rawUri: String) {
        serviceScope.launch {
            try {
                val fullUri = withMaxBackoff(rawUri)
                yggstack?.removeLivePeer(fullUri)
                if (fullUri != rawUri) {
                    yggstack?.removeLivePeer(rawUri)
                }
                logInfo("Live peer removed: $rawUri")
            } catch (e: Exception) {
                logError("Error removing live peer $rawUri: ${e.message}")
            }
        }
    }

    private fun buildConfigJson(config: YggstackConfig): String {
        val engine = yggstack ?: throw IllegalStateException("engine not created")
        val generated = if (config.privateKey.isBlank()) engine.generateConfigText() else null
        val result = engine.buildNativeConfig(config, generated)
        if (generated != null) {
            val key = engine.privateKeyOf(result)
            _generatedPrivateKey.value = key
            lastConfig = (lastConfig ?: config).copy(privateKey = key)
            lastConfig?.let { saveLastConfigToPreferences(it) }
        }
        return result
    }

    private fun setupPortMappings(config: YggstackConfig) {
        try {
            if (config.forwardEnabled && config.forwardMappings.isNotEmpty()) {
                logDebug("Setting up ${config.forwardMappings.size} forward port mapping(s)...")
                config.forwardMappings.forEach { mapping ->
                    if (!mapping.enabled) {
                        logInfo("↷ Skipping disabled forward mapping: ${mapping.protocol} ${mapping.localIp}:${mapping.localPort} -> [${mapping.remoteIp}]:${mapping.remotePort}")
                        return@forEach
                    }
                    try {
                        val localAddr = "${mapping.localIp}:${mapping.localPort}"
                        val remoteAddr = "[${mapping.remoteIp}]:${mapping.remotePort}"

                        logDebug("Configuring ${mapping.protocol} forward mapping: $localAddr -> $remoteAddr")

                        when (mapping.protocol) {
                            Protocol.TCP -> {
                                yggstack?.addLocalTcpMapping(localAddr, remoteAddr)
                                logInfo("✓ Added TCP forward: $localAddr -> $remoteAddr")
                            }
                            Protocol.UDP -> {
                                yggstack?.addLocalUdpMapping(localAddr, remoteAddr)
                                logInfo("✓ Added UDP forward: $localAddr -> $remoteAddr")
                            }
                        }
                    } catch (e: Exception) {
                        logError("✗ Error adding forward mapping: ${e.message}")
                        logError("Stack trace: ${e.stackTraceToString().take(300)}")
                    }
                }
            } else {
                logInfo("No forward mappings configured (enabled=${config.forwardEnabled}, count=${config.forwardMappings.size})")
            }

            if (config.exposeEnabled && config.exposeMappings.isNotEmpty()) {
                logDebug("Setting up ${config.exposeMappings.size} expose port mapping(s)...")
                config.exposeMappings.forEach { mapping ->
                    if (!mapping.enabled) {
                        logInfo("↷ Skipping disabled expose mapping: ${mapping.protocol} port ${mapping.yggPort} -> ${mapping.localIp}:${mapping.localPort}")
                        return@forEach
                    }
                    try {
                        val localAddr = "${mapping.localIp}:${mapping.localPort}"

                        logDebug("Configuring ${mapping.protocol} expose mapping: Ygg port ${mapping.yggPort} -> $localAddr")

                        when (mapping.protocol) {
                            Protocol.TCP -> {
                                yggstack?.addRemoteTcpMapping(mapping.yggPort.toLong(), localAddr)
                                logInfo("✓ Exposed TCP port ${mapping.yggPort} -> $localAddr")
                            }
                            Protocol.UDP -> {
                                yggstack?.addRemoteUdpMapping(mapping.yggPort.toLong(), localAddr)
                                logInfo("✓ Exposed UDP port ${mapping.yggPort} -> $localAddr")
                            }
                        }
                    } catch (e: Exception) {
                        logError("✗ Error adding expose mapping: ${e.message}")
                        logError("Stack trace: ${e.stackTraceToString().take(300)}")
                    }
                }
            } else {
                logInfo("No expose mappings configured (enabled=${config.exposeEnabled}, count=${config.exposeMappings.size})")
            }

            if (!config.forwardEnabled && !config.exposeEnabled) {
                logInfo("Port forwarding disabled - no mappings will be configured")
            }
        } catch (e: Exception) {
            logError("✗ Error setting up port mappings: ${e.message}")
            logError("Stack trace: ${e.stackTraceToString().take(300)}")
        }
    }

    fun enableExposeMapping(mapping: ExposeMapping, enable: Boolean): ExposeMappingResult {
        val localAddr = "${mapping.localIp}:${mapping.localPort}"
        val action = if (enable) "Enabling" else "Disabling"
        val engine = yggstack
        if (engine == null || !engine.isRunning()) {
            return ExposeMappingResult(false, "engine is not running")
        }
        logInfo("$action expose rule: ${mapping.protocol.name} port ${mapping.yggPort} -> $localAddr")
        try {
            when (mapping.protocol) {
                Protocol.TCP -> {
                    if (enable) {
                        engine.addRemoteTcpMapping(mapping.yggPort.toLong(), localAddr)
                        logInfo("✓ Enabled TCP expose: port ${mapping.yggPort} -> $localAddr")
                    } else {
                        engine.removeRemoteTcpMapping(mapping.yggPort.toLong(), localAddr)
                        logInfo("✓ Disabled TCP expose: port ${mapping.yggPort} -> $localAddr")
                    }
                }
                Protocol.UDP -> {
                    if (enable) {
                        engine.addRemoteUdpMapping(mapping.yggPort.toLong(), localAddr)
                        logInfo("✓ Enabled UDP expose: port ${mapping.yggPort} -> $localAddr")
                    } else {
                        engine.removeRemoteUdpMapping(mapping.yggPort.toLong(), localAddr)
                        logInfo("✓ Disabled UDP expose: port ${mapping.yggPort} -> $localAddr")
                    }
                }
            }
        } catch (e: Exception) {
            logError("✗ Error ${action.lowercase()} expose rule: ${e.message}")
            return ExposeMappingResult(false, e.message ?: "$action expose failed")
        }
        _portChecks.update { it - mapping.portCheckKey() }
        if (enable) schedulePortChecks(delayMs = 500)
        return ExposeMappingResult(true)
    }

    fun enableForwardMapping(mapping: ForwardMapping, enable: Boolean) {
        val localAddr = "${mapping.localIp}:${mapping.localPort}"
        val remoteAddr = "[${mapping.remoteIp}]:${mapping.remotePort}"
        val action = if (enable) "Enabling" else "Disabling"
        logInfo("$action forward rule: ${mapping.protocol.name} $localAddr -> $remoteAddr")
        try {
            when (mapping.protocol) {
                Protocol.TCP -> {
                    if (enable) {
                        yggstack?.addLocalTcpMapping(localAddr, remoteAddr)
                        logInfo("✓ Enabled TCP forward: $localAddr -> $remoteAddr")
                    } else {
                        yggstack?.removeLocalTcpMapping(localAddr, remoteAddr)
                        logInfo("✓ Disabled TCP forward: $localAddr -> $remoteAddr")
                    }
                }
                Protocol.UDP -> {
                    if (enable) {
                        yggstack?.addLocalUdpMapping(localAddr, remoteAddr)
                        logInfo("✓ Enabled UDP forward: $localAddr -> $remoteAddr")
                    } else {
                        yggstack?.removeLocalUdpMapping(localAddr, remoteAddr)
                        logInfo("✓ Disabled UDP forward: $localAddr -> $remoteAddr")
                    }
                }
            }
        } catch (e: Exception) {
            logError("✗ Error ${action.lowercase()} forward rule: ${e.message}")
        }
        _portChecks.update { it - mapping.portCheckKey() }
        if (enable) {
            warmupAddresses(listOf(mapping.remoteIp))
            schedulePortChecks(delayMs = 500)
        }
    }

    private fun logError(message: String) {
        android.util.Log.e(LOG_TAG, message)
        if (logsEnabled && shouldLog("error")) addLog("[E] $message")
    }

    private fun logWarn(message: String) {
        android.util.Log.w(LOG_TAG, message)
        if (logsEnabled && shouldLog("warn")) addLog("[W] $message")
    }

    private fun logInfo(message: String) {
        if (BuildConfig.DEBUG) {
            android.util.Log.i(LOG_TAG, message)
        }
        if (logsEnabled && shouldLog("info")) addLog("[I] $message")
    }

    private fun logDebug(message: String) {
        if (BuildConfig.DEBUG) {
            android.util.Log.d(LOG_TAG, message)
        }
        if (logsEnabled && shouldLog("debug")) addLog("[D] $message")
    }

    private fun shouldLog(level: String): Boolean {
        val levels = listOf("error", "warn", "info", "debug")
        val currentIndex = levels.indexOf(currentLogLevel)
        val requestedIndex = levels.indexOf(level)
        return currentIndex >= requestedIndex
    }

    private fun addLog(message: String) {
        if (!logsEnabled) return
        val timestamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        val logEntry = "[$timestamp] $message"

        _logs.value = (_logs.value + logEntry).takeLast(MAX_LOG_ENTRIES)

        serviceScope.launch {
            persistentLogger.appendLog(message)
        }
    }

    private fun addLogBatch(messages: String) {
        if (!logsEnabled) return
        val timestamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())

        val lines = messages.lines()
        val logEntries = lines.map { "[$timestamp] $it" }

        _logs.value = (_logs.value + logEntries).takeLast(MAX_LOG_ENTRIES)

        serviceScope.launch {
            lines.forEach { line ->
                persistentLogger.appendLog(line)
            }
        }
    }

    private fun startPeerDetailsSubscriptionMonitor() {
        peerDetailsSubscriptionJob?.cancel()
        peerDetailsSubscriptionJob = serviceScope.launch {
            _peerDetailsJSON.subscriptionCount.collect { count ->
                if (!_isRunning.value) {
                    logDebug("Service not running, ignoring peer details subscription changes")
                    return@collect
                }
                if (count > 0) {
                    logDebug("Peer details subscriber active, starting updater")
                    startPeerDetailsUpdater()
                } else {
                    logDebug("No peer details subscribers, stopping updater")
                    stopPeerDetailsUpdater()
                }
            }
        }
    }

    private fun stopPeerDetailsUpdater() {
        synchronized(this) {
            peerDetailsJob?.cancel()
            peerDetailsJob = null
        }
    }

    private fun startPeerDetailsUpdater() {
        synchronized(this) {
            if (peerDetailsJob?.isActive == true) {
                logDebug("Peer details updater already running, skipping start")
                return
            }
            peerDetailsJob = serviceScope.launch {
                while (_isRunning.value) {
                    try {
                        if (!_isRunning.value) break

                        try {
                            val address = yggstack?.getAddress()
                            _yggdrasilIp.value = address
                        } catch (e: Exception) {
                            logError("Error fetching Yggdrasil IP: ${e.message}")
                        }

                        try {
                            val publicKey = yggstack?.getPublicKey()
                            _yggdrasilPublicKey.value = publicKey
                        } catch (e: Exception) {
                            logError("Error fetching Yggdrasil public key: ${e.message}")
                        }

                        val peersJson = yggstack?.getPeersJson()
                        if (peersJson != null) {
                            applyPeersSnapshot(peersJson)
                        } else {
                            val failedInstance = yggstack
                            lifecycle.submit {
                                if (yggstack !== failedInstance || !_isRunning.value) return@submit
                                val config = lastConfig
                                stopNodeObservers()
                                stopNativeNode()
                                _isRunning.value = false
                                if (config != null && crashRestartAttempts < MAX_CRASH_RESTART_ATTEMPTS) {
                                    crashRestartAttempts++
                                    logWarn("Restarting after node failure (attempt $crashRestartAttempts)")
                                    startNode(config, recovering = true)
                                } else {
                                    stopNode(enterPowerSaveIdle = false)
                                }
                            }
                            break
                        }
                    } catch (e: Exception) {
                        logError("Error fetching peer stats: ${e.message}")
                    }
                    kotlinx.coroutines.delay(1000)
                }
                if (_isRunning.value) {
                    logInfo("Peer details updater stopped")
                }
            }
        }
    }

    private fun startPortStatsSubscriptionMonitor() {
        portStatsSubscriptionJob?.cancel()
        portStatsSubscriptionJob = serviceScope.launch {
            _portStatsJSON.subscriptionCount.collect { count ->
                if (!_isRunning.value) {
                    logDebug("Service not running, ignoring port stats subscription changes")
                    return@collect
                }
                if (count > 0) {
                    logDebug("Port stats subscriber active, starting updater")
                    startPortStatsUpdater()
                } else {
                    logDebug("No port stats subscribers, stopping updater")
                    stopPortStatsUpdater()
                }
            }
        }
    }

    private fun stopPortStatsUpdater() {
        synchronized(this) {
            portStatsJob?.cancel()
            portStatsJob = null
        }
    }

    private fun startPortStatsUpdater() {
        synchronized(this) {
            if (portStatsJob?.isActive == true) {
                logDebug("Port stats updater already running, skipping start")
                return
            }
            portStatsJob = serviceScope.launch {
                while (_isRunning.value) {
                    try {
                        val listenersJson = yggstack?.getListenersJson()
                        if (listenersJson != null) {
                            lastRawListenersJSON = listenersJson
                            val accumulated = accumulatePortStats(listenersJson)
                            if (accumulated != "[]") {
                                _portStatsJSON.emit(accumulated)
                            }
                        }
                    } catch (e: Exception) {
                        logError("Error fetching listener stats: ${e.message}")
                    }
                    kotlinx.coroutines.delay(1000)
                }
                if (_isRunning.value) {
                    logInfo("Port stats updater stopped")
                }
            }
        }
    }

    private fun accumulatePortStats(json: String): String {
        return try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val key = obj.optString("Key", "")
                if (key.isEmpty()) continue
                val raw = ListenerCounters(
                    totalConns = obj.optLong("TotalConns", 0),
                    rxBytes = obj.optLong("RXBytes", 0),
                    txBytes = obj.optLong("TXBytes", 0)
                )
                val prevRaw = rawPortCounters[key]
                val delta = if (prevRaw != null &&
                    raw.totalConns >= prevRaw.totalConns &&
                    raw.rxBytes >= prevRaw.rxBytes &&
                    raw.txBytes >= prevRaw.txBytes
                ) {
                    ListenerCounters(
                        totalConns = raw.totalConns - prevRaw.totalConns,
                        rxBytes = raw.rxBytes - prevRaw.rxBytes,
                        txBytes = raw.txBytes - prevRaw.txBytes
                    )
                } else {
                    raw
                }
                rawPortCounters[key] = raw
                val prevCum = cumulativePortCounters[key] ?: ListenerCounters(0, 0, 0)
                val cum = ListenerCounters(
                    totalConns = prevCum.totalConns + delta.totalConns,
                    rxBytes = prevCum.rxBytes + delta.rxBytes,
                    txBytes = prevCum.txBytes + delta.txBytes
                )
                cumulativePortCounters[key] = cum
                obj.put("TotalConns", cum.totalConns)
                obj.put("RXBytes", cum.rxBytes)
                obj.put("TXBytes", cum.txBytes)
            }
            arr.toString()
        } catch (e: Exception) {
            logError("Error accumulating port stats: ${e.message}")
            json
        }
    }

    private fun clearSessionPortCounters() {
        rawPortCounters.clear()
        cumulativePortCounters.clear()
    }

    private fun accumulatePeerStats(json: String): String {
        return try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val uri = obj.optString("URI", "")
                if (uri.isEmpty()) continue
                val up = obj.optBoolean("Up", false)
                val raw = PeerCounters(
                    rxBytes = obj.optLong("RXBytes", 0),
                    txBytes = obj.optLong("TXBytes", 0)
                )
                val prevRaw = rawPeerCounters[uri]
                var reconnected = false
                val delta: PeerCounters
                if (prevRaw == null) {
                    delta = raw
                } else {
                    val countersDropped = raw.rxBytes < prevRaw.rxBytes || raw.txBytes < prevRaw.txBytes
                    val backAfterDowntime =
                        up && peerWasUp[uri] == false && everConnectedPeers.contains(uri)
                    if (up && (countersDropped || backAfterDowntime)) reconnected = true
                    delta = if (countersDropped) raw else PeerCounters(
                        rxBytes = raw.rxBytes - prevRaw.rxBytes,
                        txBytes = raw.txBytes - prevRaw.txBytes
                    )
                }
                if (reconnected) {
                    peerReconnectCounts[uri] = (peerReconnectCounts[uri] ?: 0) + 1
                }
                rawPeerCounters[uri] = raw
                peerWasUp[uri] = up
                if (up) everConnectedPeers.add(uri)
                val prevCum = cumulativePeerCounters[uri] ?: PeerCounters(0, 0)
                val cum = PeerCounters(
                    rxBytes = prevCum.rxBytes + delta.rxBytes,
                    txBytes = prevCum.txBytes + delta.txBytes
                )
                cumulativePeerCounters[uri] = cum
                obj.put("RXBytes", cum.rxBytes)
                obj.put("TXBytes", cum.txBytes)
                obj.put("Reconnects", peerReconnectCounts[uri] ?: 0)
            }
            arr.toString()
        } catch (e: Exception) {
            logError("Error accumulating peer stats: ${e.message}")
            json
        }
    }

    private fun clearSessionPeerCounters() {
        rawPeerCounters.clear()
        cumulativePeerCounters.clear()
        peerReconnectCounts.clear()
        peerWasUp.clear()
        everConnectedPeers.clear()
    }

    private fun sumActiveTransitConnections(json: String): Long {
        var sum = 0L
        try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val kind = obj.optString("Kind", "")
                if (kind == "remote-tcp" || kind == "remote-udp") continue
                sum += obj.optLong("ActiveConns", 0)
            }
        } catch (e: Exception) {
            logError("Power Save: error parsing listener stats: ${e.message}")
        }
        return sum
    }

    private fun syncPowerSaveMonitor(config: YggstackConfig) {
        val eligible = _isRunning.value && config.powerSaveEnabled &&
            config.powerSaveSleepOnPortsIdle && !config.hasAlwaysOnInbound()
        if (eligible) {
            if (idlePowerSaveMonitorJob?.isActive != true) {
                startIdlePowerSaveMonitor()
            }
        } else {
            stopIdlePowerSaveMonitor()
        }
    }

    private fun stopIdlePowerSaveMonitor() {
        idlePowerSaveMonitorJob?.cancel()
        idlePowerSaveMonitorJob = null
        _idleCountdownSeconds.value = null
    }

    private fun startIdlePowerSaveMonitor() {
        idlePowerSaveMonitorJob?.cancel()
        idlePowerSaveMonitorJob = serviceScope.launch {
            var remainingSeconds = (lastConfig?.powerSaveIdleTimeoutSeconds ?: 60).toLong()
            _idleCountdownSeconds.value = remainingSeconds
            while (_isRunning.value) {
                val cfg = lastConfig
                if (cfg == null || !cfg.powerSaveEnabled || !cfg.powerSaveSleepOnPortsIdle || cfg.hasAlwaysOnInbound()) {
                    _idleCountdownSeconds.value = null
                    break
                }
                val pollSeconds = 1
                kotlinx.coroutines.delay(pollSeconds * 1000L)
                if (!_isRunning.value) break

                val activeConnections = try {
                    val json = if (_portStatsJSON.subscriptionCount.value > 0) {
                        lastRawListenersJSON ?: yggstack?.getListenersJson()?.also { lastRawListenersJSON = it }
                    } else {
                        yggstack?.getListenersJson()?.also { lastRawListenersJSON = it }
                    }
                    json?.let { sumActiveTransitConnections(it) } ?: 0L
                } catch (e: Exception) {
                    logError("Power Save: error polling listener stats: ${e.message}")
                    0L
                }

                if (activeConnections > 0 || isPingActive()) {
                    remainingSeconds = cfg.powerSaveIdleTimeoutSeconds.toLong()
                    _idleCountdownSeconds.value = remainingSeconds
                } else {
                    remainingSeconds -= pollSeconds
                    if (remainingSeconds <= 0) {
                        _idleCountdownSeconds.value = 0
                        triggerIdlePowerDown("no traffic for ${cfg.powerSaveIdleTimeoutSeconds}s")
                        break
                    }
                    _idleCountdownSeconds.value = remainingSeconds
                }
            }
        }
    }

    private fun triggerIdlePowerDown(reason: String) {
        if (lastConfig == null) return
        logInfo("Power Save: powering down node ($reason)")
        stopYggstack(enterPowerSaveIdle = true)
    }

    fun wakeNow(reason: String = "manual") {
        if (lifecycle.isDestroyed || !_isPowerSaveIdle.value) return
        synchronized(wakeTriggerLock) {
            if (wakeInProgress) return
            wakeInProgress = true
        }
        logInfo("Power Save: waking node ($reason)")
        lifecycle.submit {
            if (!_isPowerSaveIdle.value || !_isSessionActive.value) {
                wakeInProgress = false
                return@submit
            }
            val cfg = lastConfig
            if (cfg != null) startNode(cfg) else {
                wakeInProgress = false
                logWarn("Power Save: cannot wake, no saved config")
            }
        }
    }

    private val pingTimeoutMs = 2_000L
    private val pingIntervalMs = 1_000L
    private val pingMaxLines = 500

    private fun isPingActive(): Boolean = _pingSession.value?.running == true

    fun startPing(target: String, count: Int) {
        if (lifecycle.isDestroyed) return
        serviceScope.launch {
            if (_isPowerSaveIdle.value) {
                logInfo("Ping: waking node from Power Save idle")
                wakeNow("ping")
                val woke = withTimeoutOrNull(15_000) { _isRunning.first { it } } != null
                if (!woke) {
                    _pingSession.value = PingSessionState(
                        target, running = false, probes = emptyList(),
                        doneReason = "error",
                        error = "could not wake the node"
                    )
                    return@launch
                }
            }
            val engine = yggstack
            if (!_isRunning.value || engine == null) {
                _pingSession.value = PingSessionState(
                    target, running = false, probes = emptyList(),
                    doneReason = "error",
                    error = "service is not running"
                )
                return@launch
            }
            val tag = pingSessionTag.incrementAndGet()
            _pingSession.value = PingSessionState(target, running = true, probes = emptyList(), doneReason = null)
            try {
                engine.startPing(target, count, pingTimeoutMs, pingIntervalMs, object : NativePingCallback {
                    override fun onResult(result: String) {
                        serviceScope.launch { handlePingEvent(tag, result) }
                    }
                })
            } catch (e: Exception) {
                logWarn("Ping: failed to start: ${e.message}")
                _pingSession.update { s ->
                    s?.copy(running = false, doneReason = "error", error = e.message)
                }
            }
        }
    }

    fun stopPing() {
        serviceScope.launch {
            yggstack?.stopPing()
        }
    }

    fun clearPing() {
        val session = _pingSession.value ?: return
        if (session.running) return
        pingSessionTag.incrementAndGet()
        _pingSession.value = null
    }

    // AIDL Interface Implementation
    interface IYggstackServiceImpl : com.hybrid.vpn.aidl.IYggstackService {
        override fun start(config: com.hybrid.vpn.aidl.YggstackConfig) {
            val yggConfig = config.toYggstackConfig()
            startYggstack(yggConfig)
        }

        override fun stop() {
            stopYggstack()
        }

        override fun isRunning(): Boolean {
            return _isRunning.value
        }

        override fun healthCheck(): com.hybrid.vpn.aidl.HealthCheckResult {
            return if (_isRunning.value) {
                com.hybrid.vpn.aidl.HealthCheckResult(0, true, "Yggstack running", System.currentTimeMillis())
            } else {
                com.hybrid.vpn.aidl.HealthCheckResult(0, false, "Yggstack not running", System.currentTimeMillis())
            }
        }

        override fun getAddress(): String {
            return _yggdrasilIp.value ?: ""
        }

        override fun getPeerCount(): Int {
            return _peerCount.value
        }

        override fun getTrafficStats(): LongArray {
            val rx = cumulativePortCounters.values.sumOf { it.rxBytes }
            val tx = cumulativePortCounters.values.sumOf { it.txBytes }
            return longArrayOf(rx, tx)
        }

        override fun registerCallback(callback: com.hybrid.vpn.aidl.IYggstackCallback) {
            callbacks.add(callback)
        }

        override fun unregisterCallback(callback: com.hybrid.vpn.aidl.IYggstackCallback) {
            callbacks.remove(callback)
        }
    }

    companion object {
        @Volatile var serviceAlive = false
    }
}

// AIDL Callback stub implementations
private class PlaceholderListener {
    // Placeholder for power save wake triggers
}

class LifecycleQueue(private val scope: CoroutineScope) {
    private var currentJob: Job? = null
    private var isDestroyed = false
    private var failureHandler: ((Throwable) -> Unit)? = null
    private var cleanupHandler: (() -> Unit)? = null

    fun session(cleanup: () -> Unit, failure: (Throwable) -> Unit) = object {
        val lifecycle = this@LifecycleQueue
        init {
            lifecycle.cleanupHandler = cleanup
            lifecycle.failureHandler = failure
        }
        var isDestroyed = false
        fun destroy() {
            isDestroyed = true
            cleanupHandler?.invoke()
        }
        fun submit(acquire: Boolean = false, block: suspend () -> Unit) {
            if (isDestroyed) return
            currentJob?.cancel()
            currentJob = scope.launch {
                try {
                    block()
                } catch (e: Exception) {
                    failureHandler?.invoke(e)
                }
            }
        }
        fun publish(block: () -> Unit) {
            block()
        }
    }
}

data class PingSessionState(
    val target: String,
    val running: Boolean,
    val probes: List<String>,
    val doneReason: String?,
    val error: String? = null
)

object BestPeerSelector {
    sealed class Msg {
        data class ConfigChanged(val enabled: Boolean, val candidates: List<String>) : Msg()
        object NetworkChanged : Msg()
        object NodeStopped : Msg()
    }
    data class SelectionState(
        val current: String? = null,
        val measuring: Set<String> = emptySet(),
        val parked: Set<String> = emptySet()
    )
    interface Commands {
        fun addPeer(rawUri: String)
        fun removePeer(rawUri: String)
        fun log(message: String)
    }
    fun apply(scope: CoroutineScope, commands: Commands) = BestPeerSelector(scope, commands)
}

class BestPeerSelector(private val scope: CoroutineScope, private val commands: BestPeerSelector.Commands) {
    private val _state = MutableStateFlow(SelectionState())
    val state: StateFlow<SelectionState> = _state.asStateFlow()
    private val channel = kotlinx.coroutines.channels.Channel<Msg>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    fun start() {
        scope.launch {
            for (msg in channel) {
                when (msg) {
                    is Msg.ConfigChanged -> { /* handle config change */ }
                    is Msg.NetworkChanged -> { /* handle network change */ }
                    is Msg.NodeStopped -> { /* handle node stop */ }
                }
            }
        }
    }

    fun post(msg: Msg) {
        channel.trySend(msg)
    }
}

class PacServer(
    private val port: Int,
    private val path: String,
    private val bindIp: String
) {
    fun start(script: String): Boolean = true
    fun update(script: String) {}
    fun stop() {}
}

object PacGenerator {
    const val PAC_PATH = "/pac"
    fun generate(config: YggstackConfig): String = ""
    fun pacUrl(ip: String, port: Int): String = "http://$ip:$port$PAC_PATH"
}

enum class Protocol { TCP, UDP }

data class ExposeMapping(
    val protocol: Protocol,
    val yggPort: Int,
    val localIp: String,
    val localPort: Int,
    val enabled: Boolean = true
) {
    fun portCheckKey(): String = "$protocol:$yggPort"
}

data class ForwardMapping(
    val protocol: Protocol,
    val localIp: String,
    val localPort: Int,
    val remoteIp: String,
    val remotePort: Int,
    val enabled: Boolean = true
) {
    fun portCheckKey(): String = "$protocol:$localIp:$localPort->$remoteIp:$remotePort"
}

data class PortCheckState(
    val state: String,
    val latencyMs: Long? = null
)

enum class PeerSelectionMode { ALL, BEST }

class YggstackConfigParcelable {
    companion object {
        fun fromYggstackConfig(config: YggstackConfig): YggstackConfigParcelable = YggstackConfigParcelable()
    }
    fun toYggstackConfig(): YggstackConfig = YggstackConfig(
        peers = emptyList(),
        disabledPeers = emptyList(),
        privateKey = "",
        listenEntries = emptyList(),
        listenEnabled = false,
        multicastBeacon = false,
        multicastListen = false,
        multicastInterface = "",
        proxyEnabled = false,
        socksEnabled = false,
        socksProxy = "",
        httpEnabled = false,
        httpProxy = "",
        dnsServer = "",
        dnsServer2 = "",
        pacEnabled = false,
        pacPort = 0,
        pacIp = "",
        pacAllTraffic = false,
        logLevel = "error",
        forwardEnabled = false,
        forwardMappings = emptyList(),
        exposeEnabled = false,
        exposeMappings = emptyList(),
        peerSelectionMode = PeerSelectionMode.ALL,
        maxBackoffEnabled = true,
        maxBackoff = 5,
        powerSaveEnabled = false,
        powerSaveIdleTimeoutSeconds = 60,
        powerSaveSleepOnPortsIdle = false
    )
}

object ConfigRepository {
    companion object {
        fun applyLocale(context: Context, language: String): Context = context
        fun normalizeDnsServer(server: String): String = server
    }
    fun configFlow: kotlinx.coroutines.flow.Flow<YggstackConfig> = kotlinx.coroutines.flow.flowOf(YggstackConfig(
        peers = emptyList(),
        disabledPeers = emptyList(),
        privateKey = "",
        listenEntries = emptyList(),
        listenEnabled = false,
        multicastBeacon = false,
        multicastListen = false,
        multicastInterface = "",
        proxyEnabled = false,
        socksEnabled = false,
        socksProxy = "",
        httpEnabled = false,
        httpProxy = "",
        dnsServer = "",
        dnsServer2 = "",
        pacEnabled = false,
        pacPort = 0,
        pacIp = "",
        pacAllTraffic = false,
        logLevel = "error",
        forwardEnabled = false,
        forwardMappings = emptyList(),
        exposeEnabled = false,
        exposeMappings = emptyList(),
        peerSelectionMode = PeerSelectionMode.ALL,
        maxBackoffEnabled = true,
        maxBackoff = 5,
        powerSaveEnabled = false,
        powerSaveIdleTimeoutSeconds = 60,
        powerSaveSleepOnPortsIdle = false
    ))
    fun logsEnabledFlow: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)
    fun languageFlow: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flowOf("system")
    fun saveServiceWasRunning(running: Boolean) {}
}

class PersistentLogger(private val context: Context) {
    fun readLogs(): List<String> = emptyList()
    fun appendLog(message: String) {}
    fun clearLogs() {}
    fun getLogFile(): java.io.File = java.io.File(context.cacheDir, "logs.txt")
}

fun YggstackConfig.hasAlwaysOnInbound(): Boolean = false