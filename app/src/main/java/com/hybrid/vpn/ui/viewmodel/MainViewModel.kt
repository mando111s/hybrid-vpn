package com.hybrid.vpn.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hybrid.vpn.aidl.HealthCheckResult
import com.hybrid.vpn.data.CascadeStage
import com.hybrid.vpn.data.StageState
import com.hybrid.vpn.data.TrafficStats
import com.hybrid.vpn.service.orchestrator.CascadeOrchestratorService
import com.hybrid.vpn.service.ygg.YggstackService
import com.hybrid.vpn.service.singbox.SingBoxService
import com.hybrid.vpn.service.tproxy.TProxyService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * MainViewModel - Central state management for the UI
 * Observes all services and provides unified state to Compose screens
 */
class MainViewModel : ViewModel() {

    // Service references (will be set when services are bound)
    @Volatile var cascadeService: CascadeOrchestratorService? = null
    @Volatile var yggstackService: YggstackService? = null
    @Volatile var singBoxService: SingBoxService? = null
    @Volatile var tProxyService: TProxyService? = null

    // Cascade state
    private val _cascadeStage = MutableStateFlow(CascadeStage.STOPPED)
    val cascadeStage: StateFlow<CascadeStage> = _cascadeStage.asStateFlow()

    private val _stageStates = MutableStateFlow<Map<CascadeStage, StageState>>(emptyMap())
    val stageStates: StateFlow<Map<CascadeStage, StageState>> = _stageStates.asStateFlow()

    private val _isCascadeRunning = MutableStateFlow(false)
    val isCascadeRunning: StateFlow<Boolean> = _isCascadeRunning.asStateFlow()

    private val _cascadeError = MutableStateFlow<String?>(null)
    val cascadeError: StateFlow<String?> = _cascadeError.asStateFlow()

    private val _uptimeMillis = MutableStateFlow(0L)
    val uptimeMillis: StateFlow<Long> = _uptimeMillis.asStateFlow()

    // Traffic stats (aggregated from all services)
    private val _trafficRxBytes = MutableStateFlow(0L)
    val trafficRxBytes: StateFlow<Long> = _trafficRxBytes.asStateFlow()

    private val _trafficTxBytes = MutableStateFlow(0L)
    val trafficTxBytes: StateFlow<Long> = _trafficTxBytes.asStateFlow()

    // Yggstack specific state
    private val _yggdrasilIp = MutableStateFlow<String?>(null)
    val yggdrasilIp: StateFlow<String?> = _yggdrasilIp.asStateFlow()

    private val _yggdrasilPublicKey = MutableStateFlow<String?>(null)
    val yggdrasilPublicKey: StateFlow<String?> = _yggdrasilPublicKey.asStateFlow()

    private val _peerCount = MutableStateFlow(0)
    val peerCount: StateFlow<Int> = _peerCount.asStateFlow()

    private val _totalPeerCount = MutableStateFlow(0)
    val totalPeerCount: StateFlow<Int> = _totalPeerCount.asStateFlow()

    private val _connectedPeerUris = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeerUris: StateFlow<Set<String>> = _connectedPeerUris.asStateFlow()

    private val _bestPeerSelection = MutableStateFlow<com.hybrid.vpn.service.ygg.BestPeerSelector.SelectionState?>(null)
    val bestPeerSelection: StateFlow<com.hybrid.vpn.service.ygg.BestPeerSelector.SelectionState?> = _bestPeerSelection.asStateFlow()

    private val _isPowerSaveIdle = MutableStateFlow(false)
    val isPowerSaveIdle: StateFlow<Boolean> = _isPowerSaveIdle.asStateFlow()

    private val _idleCountdownSeconds = MutableStateFlow<Long?>(null)
    val idleCountdownSeconds: StateFlow<Long?> = _idleCountdownSeconds.asStateFlow()

    private val _powerSaveUpMillis = MutableStateFlow(0L)
    val powerSaveUpMillis: StateFlow<Long> = _powerSaveUpMillis.asStateFlow()

    private val _powerSaveIdleMillis = MutableStateFlow(0L)
    val powerSaveIdleMillis: StateFlow<Long> = _powerSaveIdleMillis.asStateFlow()

    // SingBox specific state
    private val _currentProfile = MutableStateFlow<String?>(null)
    val currentProfile: StateFlow<String?> = _currentProfile.asStateFlow()

    // TProxy specific state
    private val _tunFd = MutableStateFlow<Int?>(null)
    val tunFd: StateFlow<Int?> = _tunFd.asStateFlow()

    // Logs
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    // Health check results
    private val _healthChecks = MutableStateFlow<Map<Int, HealthCheckResult>>(emptyMap())
    val healthChecks: StateFlow<Map<Int, HealthCheckResult>> = _healthChecks.asStateFlow()

    // Combined cascade state for UI
    val cascadeState = combine(
        cascadeStage,
        stageStates,
        isCascadeRunning,
        cascadeError,
        uptimeMillis,
        trafficRxBytes,
        trafficTxBytes
    ) { stage, states, running, error, uptime, rx, tx ->
        CascadeUiState(
            stage = stage,
            stageStates = states,
            isRunning = running,
            error = error,
            uptimeMillis = uptime,
            trafficRxBytes = rx,
            trafficTxBytes = tx
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), CascadeUiState())

    init {
        observeServices()
    }

    private fun observeServices() {
        // Observe cascade service
        cascadeService?.let { service ->
            viewModelScope.launch {
                service.cascadeStage.collect { _cascadeStage.value = it }
            }
            viewModelScope.launch {
                service.stageStates.collect { _stageStates.value = it }
            }
            viewModelScope.launch {
                service.isCascadeRunning.collect { _isCascadeRunning.value = it }
            }
            viewModelScope.launch {
                service.cascadeError.collect { _cascadeError.value = it }
            }
            viewModelScope.launch {
                service.uptimeMillis.collect { _uptimeMillis.value = it }
            }
            viewModelScope.launch {
                service.trafficRxBytes.collect { _trafficRxBytes.value = it }
            }
            viewModelScope.launch {
                service.trafficTxBytes.collect { _trafficTxBytes.value = it }
            }
            viewModelScope.launch {
                service.logs.collect { _logs.value = it }
            }
        }

        // Observe Yggstack service
        yggstackService?.let { service ->
            viewModelScope.launch {
                service.yggdrasilIp.collect { _yggdrasilIp.value = it }
            }
            viewModelScope.launch {
                service.yggdrasilPublicKey.collect { _yggdrasilPublicKey.value = it }
            }
            viewModelScope.launch {
                service.peerCount.collect { _peerCount.value = it }
            }
            viewModelScope.launch {
                service.totalPeerCount.collect { _totalPeerCount.value = it }
            }
            viewModelScope.launch {
                service.connectedPeerUris.collect { _connectedPeerUris.value = it }
            }
            viewModelScope.launch {
                service.bestPeerSelection.collect { _bestPeerSelection.value = it }
            }
            viewModelScope.launch {
                service.isPowerSaveIdle.collect { _isPowerSaveIdle.value = it }
            }
            viewModelScope.launch {
                service.idleCountdownSeconds.collect { _idleCountdownSeconds.value = it }
            }
            viewModelScope.launch {
                service.powerSaveUpMillis.collect { _powerSaveUpMillis.value = it }
            }
            viewModelScope.launch {
                service.powerSaveIdleMillis.collect { _powerSaveIdleMillis.value = it }
            }
            viewModelScope.launch {
                service.logs.collect { logs ->
                    // Merge with cascade logs
                    _logs.value = (_logs.value + logs).distinct().takeLast(2000)
                }
            }
        }

        // Observe SingBox service
        singBoxService?.let { service ->
            viewModelScope.launch {
                service.currentProfile.collect { _currentProfile.value = it }
            }
            viewModelScope.launch {
                service.trafficRxBytes.collect { rx ->
                    // SingBox traffic is part of cascade
                }
            }
            viewModelScope.launch {
                service.logs.collect { logs ->
                    _logs.value = (_logs.value + logs).distinct().takeLast(2000)
                }
            }
        }

        // Observe TProxy service
        tProxyService?.let { service ->
            viewModelScope.launch {
                service.tunFd.collect { _tunFd.value = it }
            }
            viewModelScope.launch {
                service.logs.collect { logs ->
                    _logs.value = (_logs.value + logs).distinct().takeLast(2000)
                }
            }
        }
    }

    // Actions
    fun startCascade() {
        cascadeService?.startCascade()
    }

    fun stopCascade() {
        cascadeService?.stopCascade()
    }

    fun restartCascade() {
        cascadeService?.restartCascade()
    }

    fun wakeYggstack(reason: String = "manual") {
        yggstackService?.wakeNow(reason)
    }

    fun pingYggstack(target: String, count: Int) {
        yggstackService?.startPing(target, count)
    }

    fun stopPingYggstack() {
        yggstackService?.stopPing()
    }

    fun clearPingYggstack() {
        yggstackService?.clearPing()
    }

    fun addYggstackLivePeer(uri: String) {
        yggstackService?.addLivePeer(uri)
    }

    fun removeYggstackLivePeer(uri: String) {
        yggstackService?.removeLivePeer(uri)
    }

    fun refreshHealthChecks() {
        cascadeService?.let { service ->
            // Trigger health check via watchdog or direct call
            viewModelScope.launch {
                // Health checks are automatic via watchdog
            }
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
        cascadeService?.persistentLogger?.clearLogs()
        yggstackService?.persistentLogger?.clearLogs()
        singBoxService?.persistentLogger?.clearLogs()
        tProxyService?.persistentLogger?.clearLogs()
    }
}

data class CascadeUiState(
    val stage: CascadeStage = CascadeStage.STOPPED,
    val stageStates: Map<CascadeStage, StageState> = emptyMap(),
    val isRunning: Boolean = false,
    val error: String? = null,
    val uptimeMillis: Long = 0,
    val trafficRxBytes: Long = 0,
    val trafficTxBytes: Long = 0
)

import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn