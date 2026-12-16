package com.hybrid.vpn.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.hybrid.vpn.R
import com.hybrid.vpn.data.CascadeStage
import com.hybrid.vpn.data.StageState
import com.hybrid.vpn.ui.viewmodel.MainViewModel
import com.hybrid.vpn.ui.theme.HybridVpnTheme

@Composable
fun CascadeScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: (String) -> Unit
) {
    val cascadeState by viewModel.cascadeState.collectAsStateWithLifecycle()
    val isRunning = cascadeState.isRunning
    val stage = cascadeState.stage
    val stageStates = cascadeState.stageStates
    val error = cascadeState.error
    val uptime = cascadeState.uptimeMillis
    val rxBytes = cascadeState.trafficRxBytes
    val txBytes = cascadeState.trafficTxBytes

    val yggIp by viewModel.yggdrasilIp.collectAsStateWithLifecycle()
    val peerCount by viewModel.peerCount.collectAsStateWithLifecycle()
    val totalPeers by viewModel.totalPeerCount.collectAsStateWithLifecycle()
    val isPowerSaveIdle by viewModel.isPowerSaveIdle.collectAsStateWithLifecycle()
    val idleCountdown by viewModel.idleCountdownSeconds.collectAsStateWithLifecycle()

    val bgColor by animateColorAsState(
        targetValue = if (isRunning) HybridVpnTheme.colorScheme.primaryContainer
        else if (error != null) HybridVpnTheme.colorScheme.errorContainer
        else HybridVpnTheme.colorScheme.surfaceContainerHighest
    )

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top App Bar
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            colors = TopAppBarDefaults.smallTopAppBarColors(
                containerColor = HybridVpnTheme.colorScheme.surfaceContainer
            ),
            actions = {
                IconButton(onClick = { onNavigateToSettings("general") }) {
                    Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                }
                IconButton(onClick = { onNavigateToSettings("logs") }) {
                    Icon(painterResource(R.drawable.ic_logs), contentDescription = "Logs")
                }
                IconButton(onClick = { onNavigateToSettings("diagnostics") }) {
                    Icon(painterResource(R.drawable.ic_diagnostics), contentDescription = "Diagnostics")
                }
            }
        )

        // Main Status Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = bgColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Status Icon with animation
                val iconScale by animateFloatAsState(targetValue = if (isRunning) 1.2f else 1.0f)
                val iconColor = if (isRunning) HybridVpnTheme.colorScheme.primary
                else if (error != null) HybridVpnTheme.colorScheme.error
                else HybridVpnTheme.colorScheme.onSurfaceVariant

                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                ) {
                    Icon(
                        painter = painterResource(
                            when {
                                isRunning -> R.drawable.ic_vpn_connected
                                error != null -> R.drawable.ic_vpn_error
                                stage != CascadeStage.STOPPED -> R.drawable.ic_vpn_connecting
                                else -> R.drawable.ic_vpn_disconnected
                            }
                        ),
                        contentDescription = "VPN Status",
                        tint = iconColor
                    )
                }

                spacer(Modifier.padding(16.dp))

                // Status Text
                Text(
                    text = when {
                        error != null -> stringResource(R.string.status_error, error)
                        isRunning -> stringResource(R.string.status_connected)
                        stage != CascadeStage.STOPPED -> stringResource(R.string.status_starting_stage, stage.displayName)
                        isPowerSaveIdle -> stringResource(R.string.status_power_save_idle)
                        else -> stringResource(R.string.status_stopped)
                    },
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = iconColor,
                    textAlign = TextAlign.Center
                )

                spacer(Modifier.padding(8.dp))

                // Uptime or Countdown
                if (isRunning) {
                    Text(
                        text = stringResource(R.string.uptime, formatUptime(uptime)),
                        fontSize = 14.sp,
                        color = HybridVpnTheme.colorScheme.onSurfaceVariant
                    )
                } else if (idleCountdown != null && idleCountdown > 0) {
                    Text(
                        text = stringResource(R.string.power_save_idle_countdown, idleCountdown),
                        fontSize = 14.sp,
                        color = HybridVpnTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Traffic Stats
                if (rxBytes > 0 || txBytes > 0) {
                    spacer(Modifier.padding(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        TrafficStatItem(
                            label = stringResource(R.string.rx),
                            value = formatBytes(rxBytes),
                            icon = R.drawable.ic_download,
                            color = HybridVpnTheme.colorScheme.tertiary
                        )
                        TrafficStatItem(
                            label = stringResource(R.string.tx),
                            value = formatBytes(txBytes),
                            icon = R.drawable.ic_upload,
                            color = HybridVpnTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        // Cascade Progress Steps
        if (stage != CascadeStage.STOPPED && stage != CascadeStage.RUNNING && stage != CascadeStage.ERROR) {
            CascadeProgressSteps(
                currentStage = stage,
                stageStates = stageStates
            )
        }

        // Connection Info Card (when running)
        if (isRunning) {
            ConnectionInfoCard(
                yggIp = yggIp,
                peerCount = peerCount,
                totalPeers = totalPeers,
                isPowerSaveIdle = isPowerSaveIdle,
                idleCountdown = idleCountdown
            )
        }

        // Control Buttons
        ControlButtons(
            isRunning = isRunning,
            isPowerSaveIdle = isPowerSaveIdle,
            onStart = { viewModel.startCascade() },
            onStop = { viewModel.stopCascade() },
            onRestart = { viewModel.restartCascade() },
            onWake = { viewModel.wakeYggstack("manual") }
        )

        // Quick Settings Row
        QuickSettingsRow(onNavigateToSettings = onNavigateToSettings)
    }
}

@Composable
fun TrafficStatItem(
    label: String,
    value: String,
    icon: Int,
    color: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), contentDescription = label, tint = color, modifier = Modifier.size(24.dp))
        spacer(Modifier.padding(4.dp))
        Text(text = value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = color)
        Text(text = label, fontSize = 12.sp, color = HybridVpnTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CascadeProgressSteps(
    currentStage: CascadeStage,
    stageStates: Map<CascadeStage, StageState>
) {
    val stages = listOf(
        CascadeStage.STARTING_YGGSTACK,
        CascadeStage.YGGSTACK_HEALTH_CHECK,
        CascadeStage.STARTING_SINGBOX,
        CascadeStage.SINGBOX_HEALTH_CHECK,
        CascadeStage.STARTING_TPROXY,
        CascadeStage.TPROXY_HEALTH_CHECK
    )

    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.cascade_progress),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            spacer(Modifier.padding(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                stages.forEach { stage ->
                    val state = stageStates[stage] ?: StageState.PENDING
                    val isCurrent = stage == currentStage
                    val isCompleted = state == StageState.COMPLETED
                    val isFailed = state == StageState.FAILED

                    CascadeStepItem(
                        stage = stage,
                        state = state,
                        isCurrent = isCurrent
                    )
                }
            }
        }
    }
}

@Composable
fun CascadeStepItem(
    stage: CascadeStage,
    state: StageState,
    isCurrent: Boolean
) {
    val (icon, color) = when (state) {
        StageState.COMPLETED -> (R.drawable.ic_check_circle, HybridVpnTheme.colorScheme.primary)
        StageState.FAILED -> (R.drawable.ic_error, HybridVpnTheme.colorScheme.error)
        StageState.IN_PROGRESS -> (R.drawable.ic_sync, HybridVpnTheme.colorScheme.tertiary)
        else -> (R.drawable.ic_radio_unchecked, HybridVpnTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .animateContentSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stage.displayName,
            tint = color,
            modifier = Modifier.size(24.dp)
        )
        Text(
            text = stage.displayName,
            fontSize = 14.sp,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
            color = if (isCurrent) HybridVpnTheme.colorScheme.onSurface else HybridVpnTheme.colorScheme.onSurfaceVariant
        )
        if (state == StageState.IN_PROGRESS) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = color,
                strokeWidth = 2.dp
            )
        }
    }
}

@Composable
fun ConnectionInfoCard(
    yggIp: String?,
    peerCount: Int,
    totalPeers: Int,
    isPowerSaveIdle: Boolean,
    idleCountdown: Long?
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.connection_info), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (isPowerSaveIdle) {
                    Text(
                        text = stringResource(R.string.power_save_mode),
                        fontSize = 12.sp,
                        color = HybridVpnTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            spacer(Modifier.padding(12.dp))

            InfoRow(
                label = stringResource(R.string.yggdrasil_ip),
                value = yggIp ?: stringResource(R.string.not_connected),
                valueColor = if (yggIp != null) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
            )

            InfoRow(
                label = stringResource(R.string.connected_peers),
                value = "$peerCount / $totalPeers",
                valueColor = if (peerCount > 0) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
            )

            if (isPowerSaveIdle && idleCountdown != null && idleCountdown > 0) {
                InfoRow(
                    label = stringResource(R.string.wake_in),
                    value = "${idleCountdown}s",
                    valueColor = HybridVpnTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: Color = HybridVpnTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 14.sp, color = HybridVpnTheme.colorScheme.onSurfaceVariant)
        Text(text = value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = valueColor)
    }
}

@Composable
fun ControlButtons(
    isRunning: Boolean,
    isPowerSaveIdle: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onWake: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        if (!isRunning && !isPowerSaveIdle) {
            // Stopped state - show Start button
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = HybridVpnTheme.colorScheme.primary
                )
            ) {
                Text(stringResource(R.string.start_cascade), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        } else if (isPowerSaveIdle) {
            // Power save idle - show Wake button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onWake,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = HybridVpnTheme.colorScheme.primary
                    )
                ) {
                    Text(stringResource(R.string.wake_now), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onStop,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = HybridVpnTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(stringResource(R.string.stop_cascade), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            // Running state - show Stop and Restart
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onRestart,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = HybridVpnTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Text(stringResource(R.string.restart_cascade), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onStop,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = HybridVpnTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(stringResource(R.string.stop_cascade), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun QuickSettingsRow(onNavigateToSettings: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        QuickSettingTile(
            title = stringResource(R.string.yggstack),
            icon = R.drawable.ic_qs_tile_y,
            onClick = { onNavigateToSettings("yggstack") }
        )
        QuickSettingTile(
            title = stringResource(R.string.sing_box),
            icon = R.drawable.ic_qs_tile_s,
            onClick = { onNavigateToSettings("singbox") }
        )
        QuickSettingTile(
            title = stringResource(R.string.socks_tun),
            icon = R.drawable.ic_qs_tile_t,
            onClick = { onNavigateToSettings("sockstun") }
        )
    }
}

@Composable
fun QuickSettingTile(title: String, icon: Int, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .weight(1f)
            .height(80.dp)
            .fillMaxWidth(),
        onClick = onClick,
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(painterResource(icon), contentDescription = title, tint = HybridVpnTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            spacer(Modifier.padding(4.dp))
            Text(text = title, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

fun CascadeStage.displayName: String = when (this) {
    STARTING_YGGSTACK -> "Starting Yggstack"
    YGGSTACK_HEALTH_CHECK -> "Yggstack Health Check"
    STARTING_SINGBOX -> "Starting SingBox"
    SINGBOX_HEALTH_CHECK -> "SingBox Health Check"
    STARTING_TPROXY -> "Starting SocksTun"
    TPROXY_HEALTH_CHECK -> "SocksTun Health Check"
    RUNNING -> "Running"
    STOPPING -> "Stopping"
    ERROR -> "Error"
    else -> "Stopped"
}

fun formatUptime(millis: Long): String {
    val seconds = millis / 1000
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) String.format("%dh %dm", hours, minutes)
    else if (minutes > 0) String.format("%dm %ds", minutes, secs)
    else "${secs}s"
}

fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1_000_000_000 -> String.format("%.1f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000 -> String.format("%.1f KB", bytes / 1000.0)
        else -> "$bytes B"
    }
}