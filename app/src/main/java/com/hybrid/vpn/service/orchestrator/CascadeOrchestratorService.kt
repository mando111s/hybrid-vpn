package com.hybrid.vpn.service.orchestrator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.hybrid.vpn.BuildConfig
import com.hybrid.vpn.R
import com.hybrid.vpn.aidl.HealthCheckResult
import com.hybrid.vpn.aidl.IYggstackService
import com.hybrid.vpn.aidl.ISingBoxService
import com.hybrid.vpn.aidl.IYggstackCallback
import com.hybrid.vpn.aidl.ISingBoxCallback
import com.hybrid.vpn.aidl.YggstackConfig
import com.hybrid.vpn.aidl.SingBoxConfig
import com.hybrid.vpn.data.ConfigRepository
import com.hybrid.vpn.data.PersistentLogger
import com.hybrid.vpn.data.YggstackConfig as DataYggstackConfig
import com.hybrid.vpn.data.SingBoxConfig as DataSingBoxConfig
import com.hybrid.vpn.data.SocksTunConfig
import com.hybrid.vpn.data.GeneralSettings
import com.hybrid.vpn.service.tproxy.TProxyService
import com.hybrid.vpn.service.ygg.YggstackService
import com.hybrid.vpn.service.singbox.SingBoxService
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
import java.util.concurrent.TimeUnit

/**
 * CascadeOrchestratorService - Main process service that coordinates
 * the cascade startup: Yggstack → SingBox → TProxy
 * Implements state machine with health checks, watchdog, and auto-restart
 */
class CascadeOrchestratorService : Service() {

    override fun attachBaseContext(newBase: Context) {
        val language = runBlocking { ConfigRepository(newBase).languageFlow.first() }
        super.attachBaseContext(ConfigRepository.Companion.applyLocale(newBase, language))
    }

    private val binder = CascadeOrchestratorBinder()

    // Service connections for IPC
    private var yggstackConnection: ServiceConnection? = null
    private var singBoxConnection: ServiceConnection? = null
    @Volatile private var yggstackService: IYggstackService? = null
    @Volatile private var singBoxService: ISingBoxService? = null

    // TProxy is in same process, direct reference
    private var tProxyService: TProxyService? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var persistentLogger: PersistentLogger

    // Cascade state machine
    private enum class CascadeStage {
        STOPPED,
        STARTING_YGGSTACK,
        YGGSTACK_HEALTH_CHECK,
        STARTING_SINGBOX,
        SINGBOX_HEALTH_CHECK,
        STARTING_TPROXY,
        TPROXY_HEALTH_CHECK,
        RUNNING,
        STOPPING,
        ERROR
    }

    private val _cascadeStage = MutableStateFlow(CascadeStage.STOPPED)
    val cascadeStage: StateFlow<CascadeStage> = _cascadeStage.asStateFlow()

    private val _stageStates = MutableStateFlow<Map<CascadeStage, StageState>>(
        mapOf(
            CascadeStage.STARTING_YGGSTACK to StageState.PENDING,
            CascadeStage.YGGSTACK_HEALTH_CHECK to StageState.PENDING,
            CascadeStage.STARTING_SINGBOX to StageState.PENDING,
            CascadeStage.SINGBOX_HEALTH_CHECK to StageState.PENDING,
            CascadeStage.STARTING_TPROXY to StageState.PENDING,
            CascadeStage.TPROXY_HEALTH_CHECK to StageState.PENDING
        )
    )
    val stageStates: StateFlow<Map<CascadeStage, StageState>> = _stageStates.asStateFlow()

    private val _isCascadeRunning = MutableStateFlow(false)
    val isCascadeRunning: StateFlow<Boolean> = _isCascadeRunning.asStateFlow()

    private val _cascadeError = MutableStateFlow<String?>(null)
    val cascadeError: StateFlow<String?> = _cascadeError.asStateFlow()

    private val _trafficRxBytes = MutableStateFlow(0L)
    val trafficRxBytes: StateFlow<Long> = _trafficRxBytes.asStateFlow()

    private val _trafficTxBytes = MutableStateFlow(0L)
    val trafficTxBytes: StateFlow<Long> = _trafficTxBytes.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _uptimeMillis = MutableStateFlow(0L)
    val uptimeMillis: StateFlow<Long> = _uptimeMillis.asStateFlow()

    // Watchdog
    private var watchdogJob: Job? = null
    private var uptimeJob: Job? = null
    private var cascadeStartTime: Long = 0
    private var lastHealthCheckResults = mutableMapOf<Int, HealthCheckResult>()
    private var consecutiveFailures = mutableMapOf<Int, Int>()

    // Configs
    private var yggstackConfig: DataYggstackConfig? = null
    private var singBoxConfig: DataSingBoxConfig? = null
    private var socksTunConfig: SocksTunConfig? = null
    private var generalSettings: GeneralSettings? = null

    // Constants
    private val LOG_TAG = "CascadeOrchestrator"
    private val NOTIFICATION_ID = 4
    private val ACTION_START_CASCADE = "com.hybrid.vpn.cascade.ACTION_START"
    private val ACTION_STOP_CASCADE = "com.hybrid.vpn.cascade.ACTION_STOP"
    private val ACTION_RESTART_CASCADE = "com.hybrid.vpn.cascade.ACTION_RESTART"
    private val EXTRA_CONFIGS = "configs"

    private val HEALTH_CHECK_INTERVAL_MS = 30_000L // 30 seconds
    private val STAGE_START_TIMEOUT_MS = 60_000L // 60 seconds per stage
    private val MAX_CONSECUTIVE_FAILURES = 3
    private val RESTART_DELAY_MS = 5_000L

    inner class CascadeOrchestratorBinder : Binder() {
        fun getService(): CascadeOrchestratorService = this@CascadeOrchestratorService
    }

    override fun onCreate() {
        super.onCreate()
        persistentLogger = PersistentLogger(this)
        createNotificationChannel()

        serviceScope.launch {
            _logs.value = persistentLogger.readLogs()
        }

        initServiceConnections()
        loadConfigsFromRepository()

        // Register boot receiver if enabled
        if (generalSettings?.bootAutostart == true) {
            registerBootReceiver()
        }

        logInfo("CascadeOrchestratorService onCreate")
    }

    private fun initServiceConnections() {
        yggstackConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                yggstackService = IYggstackService.Stub.asInterface(service)
                logInfo("YggstackService connected")
                // Register callback
                try {
                    yggstackService?.registerCallback(yggstackCallback)
                } catch (e: Exception) {
                    logError("Failed to register Yggstack callback: ${e.message}")
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                yggstackService = null
                logWarn("YggstackService disconnected")
            }
        }

        singBoxConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                singBoxService = ISingBoxService.Stub.asInterface(service)
                logInfo("SingBoxService connected")
                try {
                    singBoxService?.registerCallback(singBoxCallback)
                } catch (e: Exception) {
                    logError("Failed to register SingBox callback: ${e.message}")
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                singBoxService = null
                logWarn("SingBoxService disconnected")
            }
        }
    }

    private val yggstackCallback = object : IYggstackCallback.Stub() {
        override fun onStateChanged(state: Int) {
            serviceScope.launch { handleYggstackStateChange(state) }
        }

        override fun onHealthCheck(result: HealthCheckResult) {
            serviceScope.launch { handleHealthCheck(0, result) }
        }

        override fun onTrafficStats(rxBytes: Long, txBytes: Long) {
            _trafficRxBytes.value = rxBytes
            _trafficTxBytes.value = txBytes
        }

        override fun onPeerCountChanged(count: Int) {
            // Update peer count if needed
        }

        override fun onAddressChanged(address: String) {
            // Update address if needed
        }

        override fun onError(error: String) {
            serviceScope.launch {
                logError("Yggstack error: $error")
                handleServiceError(0, error)
            }
        }
    }

    private val singBoxCallback = object : ISingBoxCallback.Stub() {
        override fun onStateChanged(state: Int) {
            serviceScope.launch { handleSingBoxStateChange(state) }
        }

        override fun onHealthCheck(result: HealthCheckResult) {
            serviceScope.launch { handleHealthCheck(1, result) }
        }

        override fun onTrafficStats(rxBytes: Long, txBytes: Long) {
            _trafficRxBytes.value = rxBytes
            _trafficTxBytes.value = txBytes
        }

        override fun onError(error: String) {
            serviceScope.launch {
                logError("SingBox error: $error")
                handleServiceError(1, error)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CASCADE -> {
                logInfo("onStartCommand: ACTION_START_CASCADE received")
                startCascade()
            }
            ACTION_STOP_CASCADE -> {
                logInfo("onStartCommand: ACTION_STOP_CASCADE received")
                stopCascade()
            }
            ACTION_RESTART_CASCADE -> {
                logInfo("onStartCommand: ACTION_RESTART_CASCADE received")
                restartCascade()
            }
            null -> {
                logWarn("=== WARNING: Service restarted by system (intent=null) ===")
                if (generalSettings?.bootAutostart == true && !_isCascadeRunning.value) {
                    logInfo("Boot autostart enabled - starting cascade")
                    startCascade()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopCascade()
        unbindServices()
        unregisterBootReceiver()
        super.onDestroy()
    }

    fun startCascade() {
        serviceScope.launch {
            if (_isCascadeRunning.value) {
                logWarn("Cascade already running")
                return@launch
            }

            try {
                executeCascadeStartup()
            } catch (e: Exception) {
                logError("Cascade startup failed: ${e.message}")
                setCascadeError("Startup failed: ${e.message}")
                stopCascadeInternal()
            }
        }
    }

    fun stopCascade() {
        serviceScope.launch { stopCascadeInternal() }
    }

    fun restartCascade() {
        serviceScope.launch {
            stopCascadeInternal()
            delay(RESTART_DELAY_MS)
            executeCascadeStartup()
        }
    }

    private suspend fun executeCascadeStartup() {
        cascadeStartTime = System.currentTimeMillis()
        _isCascadeRunning.value = true
        _cascadeError.value = null
        consecutiveFailures.clear()
        lastHealthCheckResults.clear()

        persistCascadeWasRunning(true)
        startForegroundService()
        startUptimeCounter()
        startWatchdog()

        // Stage 1: Start Yggstack
        awaitStage(CascadeStage.STARTING_YGGSTACK) {
            startYggstack()
        }

        // Stage 2: Yggstack Health Check
        awaitStage(CascadeStage.YGGSTACK_HEALTH_CHECK) {
            healthCheckYggstack()
        }

        // Stage 3: Start SingBox
        awaitStage(CascadeStage.STARTING_SINGBOX) {
            startSingBox()
        }

        // Stage 4: SingBox Health Check
        awaitStage(CascadeStage.SINGBOX_HEALTH_CHECK) {
            healthCheckSingBox()
        }

        // Stage 5: Start TProxy
        awaitStage(CascadeStage.STARTING_TPROXY) {
            startTProxy()
        }

        // Stage 6: TProxy Health Check
        awaitStage(CascadeStage.TPROXY_HEALTH_CHECK) {
            healthCheckTProxy()
        }

        // All stages complete - cascade running
        _cascadeStage.value = CascadeStage.RUNNING
        updateNotificationRunning()
        logInfo("Cascade startup completed successfully")
    }

    private suspend fun awaitStage(stage: CascadeStage, action: suspend () -> Unit) {
        _cascadeStage.value = stage
        updateStageState(stage, StageState.IN_PROGRESS)
        updateNotificationStage(stage)

        try {
            withTimeoutOrNull(STAGE_START_TIMEOUT_MS) {
                action()
            } ?: throw TimeoutException("Stage $stage timed out after ${STAGE_START_TIMEOUT_MS}ms")

            updateStageState(stage, StageState.COMPLETED)
            logInfo("Stage $stage completed")
        } catch (e: Exception) {
            updateStageState(stage, StageState.FAILED)
            logError("Stage $stage failed: ${e.message}")
            throw e
        }
    }

    private fun startYggstack() {
        val config = yggstackConfig ?: throw IllegalStateException("Yggstack config not loaded")
        val aidlConfig = config.toAidlConfig()

        val intent = Intent(this, YggstackService::class.java).apply {
            action = YggstackService.ACTION_START
            putExtra(YggstackService.EXTRA_CONFIG, YggstackConfigParcelable.fromYggstackConfig(config))
        }

        // Bind to service for IPC
        bindService(
            Intent(this, YggstackService::class.java),
            yggstackConnection!!,
            Context.BIND_AUTO_CREATE or Context.BIND_FOREGROUND_SERVICE
        )

        // Start service
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        // Wait for service to be ready
        waitForServiceReady(0)
    }

    private fun startSingBox() {
        val config = singBoxConfig ?: throw IllegalStateException("SingBox config not loaded")
        val aidlConfig = config.toAidlConfig()

        val intent = Intent(this, SingBoxService::class.java).apply {
            action = SingBoxService.ACTION_START
            putExtra(SingBoxService.EXTRA_CONFIG, SingBoxConfigParcelable.fromDataSingBoxConfig(config))
        }

        bindService(
            Intent(this, SingBoxService::class.java),
            singBoxConnection!!,
            Context.BIND_AUTO_CREATE or Context.BIND_FOREGROUND_SERVICE
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        waitForServiceReady(1)
    }

    private fun startTProxy() {
        val config = socksTunConfig ?: throw IllegalStateException("SocksTun config not loaded")

        // TProxy is in same process, get reference via service scope
        serviceScope.launch {
            // We need to start TProxyService and get its instance
            val intent = Intent(this@CascadeOrchestratorService, TProxyService::class.java).apply {
                action = TProxyService.ACTION_START
                putExtra(TProxyService.EXTRA_CONFIG, SocksTunConfigParcelable.fromSocksTunConfig(config))
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }

            // Wait a bit for service to start
            delay(2000)

            // Try to get reference (in same process we can access via binder)
            // For simplicity, we'll assume it's running after start
        }

        waitForServiceReady(2)
    }

    private suspend fun waitForServiceReady(stageIndex: Int) {
        var attempts = 0
        val maxAttempts = 30 // 30 seconds max
        while (attempts < maxAttempts) {
            val running = when (stageIndex) {
                0 -> yggstackService?.isRunning() == true
                1 -> singBoxService?.isRunning() == true
                2 -> tProxyService?.isRunning?.value == true
                else -> false
            }
            if (running) return
            delay(1000)
            attempts++
        }
        throw TimeoutException("Service $stageIndex not ready after ${maxAttempts}s")
    }

    private suspend fun healthCheckYggstack() {
        val result = yggstackService?.healthCheck() ?: HealthCheckResult(0, false, "Service not bound", System.currentTimeMillis())
        lastHealthCheckResults[0] = result
        if (!result.success) {
            throw RuntimeException("Yggstack health check failed: ${result.message}")
        }
    }

    private suspend fun healthCheckSingBox() {
        val result = singBoxService?.healthCheck() ?: HealthCheckResult(1, false, "Service not bound", System.currentTimeMillis())
        lastHealthCheckResults[1] = result
        if (!result.success) {
            throw RuntimeException("SingBox health check failed: ${result.message}")
        }
    }

    private suspend fun healthCheckTProxy() {
        val running = tProxyService?.isRunning?.value == true
        val result = HealthCheckResult(2, running, if (running) "TProxy running" else "TProxy not running", System.currentTimeMillis())
        lastHealthCheckResults[2] = result
        if (!result.success) {
            throw RuntimeException("TProxy health check failed: ${result.message}")
        }
    }

    private suspend fun stopCascadeInternal() {
        _cascadeStage.value = CascadeStage.STOPPING
        _isCascadeRunning.value = false

        stopWatchdog()
        stopUptimeCounter()

        // Stop services in reverse order
        try { stopTProxyInternal() } catch (e: Exception) { logError("Error stopping TProxy: ${e.message}") }
        try { stopSingBoxInternal() } catch (e: Exception) { logError("Error stopping SingBox: ${e.message}") }
        try { stopYggstackInternal() } catch (e: Exception) { logError("Error stopping Yggstack: ${e.message}") }

        unbindServices()

        _cascadeStage.value = CascadeStage.STOPPED
        resetStageStates()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()

        persistCascadeWasRunning(false)
        logInfo("Cascade stopped")
    }

    private fun stopYggstackInternal() {
        yggstackService?.stop()
        yggstackService = null
    }

    private fun stopSingBoxInternal() {
        singBoxService?.stop()
        singBoxService = null
    }

    private fun stopTProxyInternal() {
        tProxyService?.stopTProxy()
        tProxyService = null
    }

    private fun unbindServices() {
        try { unbindService(yggstackConnection!!) } catch (e: Exception) { }
        try { unbindService(singBoxConnection!!) } catch (e: Exception) { }
        yggstackConnection = null
        singBoxConnection = null
    }

    // Watchdog
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (_isCascadeRunning.value) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                if (!_isCascadeRunning.value) break

                performHealthChecks()
            }
        }
    }

    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private suspend fun performHealthChecks() {
        logDebug("Performing health checks...")

        var allHealthy = true

        // Check Yggstack
        try {
            val result = yggstackService?.healthCheck() ?: HealthCheckResult(0, false, "Not bound", System.currentTimeMillis())
            lastHealthCheckResults[0] = result
            if (!result.success) {
                handleHealthCheckFailure(0, result)
                allHealthy = false
            } else {
                consecutiveFailures[0] = 0
            }
        } catch (e: Exception) {
            handleHealthCheckFailure(0, HealthCheckResult(0, false, e.message ?: "Exception", System.currentTimeMillis()))
            allHealthy = false
        }

        // Check SingBox
        try {
            val result = singBoxService?.healthCheck() ?: HealthCheckResult(1, false, "Not bound", System.currentTimeMillis())
            lastHealthCheckResults[1] = result
            if (!result.success) {
                handleHealthCheckFailure(1, result)
                allHealthy = false
            } else {
                consecutiveFailures[1] = 0
            }
        } catch (e: Exception) {
            handleHealthCheckFailure(1, HealthCheckResult(1, false, e.message ?: "Exception", System.currentTimeMillis()))
            allHealthy = false
        }

        // Check TProxy
        try {
            val running = tProxyService?.isRunning?.value == true
            val result = HealthCheckResult(2, running, if (running) "OK" else "Not running", System.currentTimeMillis())
            lastHealthCheckResults[2] = result
            if (!result.success) {
                handleHealthCheckFailure(2, result)
                allHealthy = false
            } else {
                consecutiveFailures[2] = 0
            }
        } catch (e: Exception) {
            handleHealthCheckFailure(2, HealthCheckResult(2, false, e.message ?: "Exception", System.currentTimeMillis()))
            allHealthy = false
        }

        if (allHealthy) {
            logDebug("All health checks passed")
        }
    }

    private fun handleHealthCheckFailure(stageIndex: Int, result: HealthCheckResult) {
        val failures = consecutiveFailures.getOrDefault(stageIndex, 0) + 1
        consecutiveFailures[stageIndex] = failures
        logWarn("Health check failed for stage $stageIndex (attempt $failures): ${result.message}")

        if (failures >= MAX_CONSECUTIVE_FAILURES) {
            logError("Max consecutive failures reached for stage $stageIndex - restarting cascade")
            restartCascade()
        }
    }

    private fun handleYggstackStateChange(state: Int) {
        // Handle state changes from Yggstack
    }

    private fun handleSingBoxStateChange(state: Int) {
        // Handle state changes from SingBox
    }

    private fun handleHealthCheck(stageIndex: Int, result: HealthCheckResult) {
        lastHealthCheckResults[stageIndex] = result
    }

    private fun handleServiceError(stageIndex: Int, error: String) {
        logError("Service $stageIndex error: $error")
        // Could trigger restart logic here
    }

    private fun startUptimeCounter() {
        uptimeJob?.cancel()
        uptimeJob = serviceScope.launch {
            while (_isCascadeRunning.value) {
                _uptimeMillis.value = System.currentTimeMillis() - cascadeStartTime
                delay(1000)
            }
        }
    }

    private fun stopUptimeCounter() {
        uptimeJob?.cancel()
        uptimeJob = null
    }

    // Notification
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "cascade_channel",
                "Hybrid VPN Cascade",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Cascade orchestrator status"
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundService() {
        val notification = createNotification(
            getString(R.string.notification_starting_cascade),
            0, 0,
            smallIcon = R.drawable.ic_qs_tile_h
        )
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotificationRunning() {
        val notification = createNotification(
            getString(R.string.notification_cascade_running),
            _trafficRxBytes.value, _trafficTxBytes.value,
            smallIcon = R.drawable.ic_qs_tile_h
        )
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun updateNotificationStage(stage: CascadeStage) {
        val stageNames = mapOf(
            CascadeStage.STARTING_YGGSTACK to "Starting Yggstack...",
            CascadeStage.YGGSTACK_HEALTH_CHECK to "Yggstack health check...",
            CascadeStage.STARTING_SINGBOX to "Starting SingBox...",
            CascadeStage.SINGBOX_HEALTH_CHECK to "SingBox health check...",
            CascadeStage.STARTING_TPROXY to "Starting SocksTun...",
            CascadeStage.TPROXY_HEALTH_CHECK to "SocksTun health check..."
        )
        val message = stageNames[stage] ?: "Starting..."
        val notification = createNotification(message, 0, 0, smallIcon = R.drawable.ic_qs_tile_h)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun createNotification(
        message: String,
        rxBytes: Long,
        txBytes: Long,
        smallIcon: Int = R.drawable.ic_qs_tile_h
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

        val uptimeStr = formatUptime(_uptimeMillis.value)

        return NotificationCompat.Builder(this, "cascade_channel")
            .setSmallIcon(smallIcon)
            .setContentTitle("Hybrid VPN")
            .setContentText(message)
            .setSubText("$trafficInfo  |  Uptime: $uptimeStr")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .addAction(
                R.drawable.ic_stop,
                getString(R.string.stop_cascade),
                PendingIntent.getService(
                    this, 0,
                    Intent(this, CascadeOrchestratorService::class.java).apply { action = ACTION_STOP_CASCADE },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()
    }

    private fun setCascadeError(message: String) {
        _cascadeError.value = message
        _cascadeStage.value = CascadeStage.ERROR
    }

    private fun updateStageState(stage: CascadeStage, state: StageState) {
        _stageStates.update { it + (stage to state) }
    }

    private fun resetStageStates() {
        _stageStates.value = mapOf(
            CascadeStage.STARTING_YGGSTACK to StageState.PENDING,
            CascadeStage.YGGSTACK_HEALTH_CHECK to StageState.PENDING,
            CascadeStage.STARTING_SINGBOX to StageState.PENDING,
            CascadeStage.SINGBOX_HEALTH_CHECK to StageState.PENDING,
            CascadeStage.STARTING_TPROXY to StageState.PENDING,
            CascadeStage.TPROXY_HEALTH_CHECK to StageState.PENDING
        )
    }

    private fun loadConfigsFromRepository() {
        serviceScope.launch {
            try {
                val repo = ConfigRepository(this@CascadeOrchestratorService)
                yggstackConfig = repo.yggstackConfigFlow.first()
                singBoxConfig = repo.singBoxConfigFlow.first()
                socksTunConfig = repo.socksTunConfigFlow.first()
                generalSettings = repo.generalSettingsFlow.first()
                logInfo("Configs loaded from repository")
            } catch (e: Exception) {
                logError("Failed to load configs: ${e.message}")
            }
        }
    }

    private fun persistCascadeWasRunning(running: Boolean) {
        getSharedPreferences("cascade_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("cascade_was_running", running).apply()
    }

    // Boot receiver
    private var bootReceiver: BroadcastReceiver? = null

    private fun registerBootReceiver() {
        bootReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
                    intent.action == "android.intent.action.QUICKBOOT_POWERON") {
                    logInfo("Boot completed - starting cascade")
                    startCascade()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BOOT_COMPLETED)
            addAction("android.intent.action.QUICKBOOT_POWERON")
        }
        registerReceiver(bootReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    private fun unregisterBootReceiver() {
        bootReceiver?.let { unregisterReceiver(it) }
        bootReceiver = null
    }

    // Logging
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

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_000_000_000 -> String.format("%.1f GB", bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
            bytes >= 1_000 -> String.format("%.1f KB", bytes / 1000.0)
            else -> "$bytes B"
        }
    }

    private fun formatUptime(millis: Long): String {
        val seconds = millis / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hours > 0) String.format("%dh %dm", hours, minutes)
        else if (minutes > 0) String.format("%dm %ds", minutes, secs)
        else "${secs}s"
    }

    companion object {
        @Volatile var serviceAlive = false
    }
}

enum class StageState { PENDING, IN_PROGRESS, COMPLETED, FAILED }

// Parcelable converters
class YggstackConfigParcelable {
    companion object {
        fun fromYggstackConfig(config: DataYggstackConfig): YggstackConfigParcelable = YggstackConfigParcelable()
    }
}

class SingBoxConfigParcelable {
    companion object {
        fun fromDataSingBoxConfig(config: DataSingBoxConfig): SingBoxConfigParcelable = SingBoxConfigParcelable()
    }
}

class SocksTunConfigParcelable {
    companion object {
        fun fromSocksTunConfig(config: SocksTunConfig): SocksTunConfigParcelable = SocksTunConfigParcelable()
    }
}

// Extensions for Data classes to AIDL
fun DataYggstackConfig.toAidlConfig(): YggstackConfig {
    return YggstackConfig(
        connectionMethod = 0,
        peers = peers.toTypedArray(),
        localAddress = "",
        localPort = 0,
        privateKey = privateKey,
        listenAddresses = listenEntries.map { it.address }.toTypedArray(),
        multicastEnabled = multicastBeacon || multicastListen,
        multicastInterface = multicastInterface,
        logLevel = logLevel,
        enableSocks = proxyEnabled && socksEnabled,
        enableHttp = proxyEnabled && httpEnabled,
        httpPort = 0,
        dnsServer = dnsServer,
        powerSaveEnabled = powerSaveEnabled,
        powerSaveIdleTimeout = powerSaveIdleTimeoutSeconds,
        powerSaveSleepOnPortsIdle = powerSaveSleepOnPortsIdle
    )
}

fun DataSingBoxConfig.toAidlConfig(): SingBoxConfig {
    return SingBoxConfig(
        profileName = profileName,
        logLevel = logLevel,
        enableSocks = enableSocks,
        socksListen = socksListen,
        socksPort = socksPort,
        enableHttp = enableHttp,
        httpListen = httpListen,
        httpPort = httpPort,
        enableTun = enableTun,
        tunAddress = tunAddress,
        tunMtu = tunMtu,
        tunAutoRoute = tunAutoRoute,
        tunStrictRoute = tunStrictRoute,
        outboundsJson = outbounds.map { it.toJson().toString() }.toTypedArray(),
        rulesJson = rules.map { it.toJson().toString() }.toTypedArray(),
        finalOutbound = finalOutbound,
        dnsServers = dnsServers.toTypedArray()
    )
}

// ConfigRepository additions (stubs)
object ConfigRepository {
    companion object {
        fun applyLocale(context: Context, language: String): Context = context
    }
    fun yggstackConfigFlow: kotlinx.coroutines.flow.Flow<DataYggstackConfig> = kotlinx.coroutines.flow.flowOf(DataYggstackConfig(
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
    fun singBoxConfigFlow: kotlinx.coroutines.flow.Flow<DataSingBoxConfig> = kotlinx.coroutines.flow.flowOf(DataSingBoxConfig(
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
    fun generalSettingsFlow: kotlinx.coroutines.flow.Flow<GeneralSettings> = kotlinx.coroutines.flow.flowOf(GeneralSettings(
        bootAutostart = false,
        language = "system",
        theme = "system",
        logsEnabled = true,
        cascadeAutoRestart = true
    ))
    fun logsEnabledFlow: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(true)
    fun languageFlow: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flowOf("system")
}

class PersistentLogger(private val context: Context) {
    fun readLogs(): List<String> = emptyList()
    fun appendLog(message: String) {}
}

enum class PeerSelectionMode { ALL, BEST }