package com.hybrid.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.hybrid.vpn.R
import com.hybrid.vpn.aidl.HealthCheckResult
import com.hybrid.vpn.data.CascadeStage
import com.hybrid.vpn.ui.theme.HybridVpnTheme
import com.hybrid.vpn.ui.viewmodel.MainViewModel

@Composable
fun DiagnosticsScreen(viewModel: MainViewModel) {
    val cascadeState by viewModel.cascadeState.collectAsStateWithLifecycle()
    val healthChecks by viewModel.healthChecks.collectAsStateWithLifecycle()
    val yggIp by viewModel.yggdrasilIp.collectAsStateWithLifecycle()
    val peerCount by viewModel.peerCount.collectAsStateWithLifecycle()
    val totalPeers by viewModel.totalPeerCount.collectAsStateWithLifecycle()
    val isPowerSaveIdle by viewModel.isPowerSaveIdle.collectAsStateWithLifecycle()
    val idleCountdown by viewModel.idleCountdownSeconds.collectAsStateWithLifecycle()
    val currentProfile by viewModel.currentProfile.collectAsStateWithLifecycle()
    val tunFd by viewModel.tunFd.collectAsStateWithLifecycle()
    val uptime by viewModel.uptimeMillis.collectAsStateWithLifecycle()
    val rxBytes by viewModel.trafficRxBytes.collectAsStateWithLifecycle()
    val txBytes by viewModel.trafficTxBytes.collectAsStateWithLifecycle()

    val scrollState = rememberScrollState()
    val runHealthCheck by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top App Bar
        TopAppBar(
            title = { Text(stringResource(R.string.diagnostics)) },
            navigationIcon = {
                IconButton(onClick = { /* Navigate back */ }) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                }
            },
            colors = TopAppBarDefaults.smallTopAppBarColors(
                containerColor = HybridVpnTheme.colorScheme.surfaceContainer
            ),
            actions = {
                IconButton(onClick = { /* Export diagnostics */ }) {
                    Icon(painterResource(R.drawable.ic_export), contentDescription = "Export")
                }
            }
        )

        // Cascade Status
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.cascade_status), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                spacer(Modifier.padding(12.dp))

                DiagnosticRow(
                    label = stringResource(R.string.stage),
                    value = cascadeState.stage.displayName,
                    valueColor = when {
                        cascadeState.isRunning -> HybridVpnTheme.colorScheme.primary
                        cascadeState.error != null -> HybridVpnTheme.colorScheme.error
                        else -> HybridVpnTheme.colorScheme.onSurfaceVariant
                    }
                )
                DiagnosticRow(
                    label = stringResource(R.string.running),
                    value = if (cascadeState.isRunning) stringResource(R.string.yes) else stringResource(R.string.no),
                    valueColor = if (cascadeState.isRunning) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.error
                )
                if (cascadeState.error != null) {
                    DiagnosticRow(
                        label = stringResource(R.string.error),
                        value = cascadeState.error!!,
                        valueColor = HybridVpnTheme.colorScheme.error
                    )
                }
                DiagnosticRow(
                    label = stringResource(R.string.uptime),
                    value = formatUptime(uptime)
                )
                DiagnosticRow(
                    label = stringResource(R.string.traffic),
                    value = "↓ ${formatBytes(rxBytes)}  ↑ ${formatBytes(txBytes)}"
                )
            }
        }

        // Health Checks
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.health_checks), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = { /* Trigger health check */ }) {
                        Text(stringResource(R.string.run_check))
                    }
                }
                spacer(Modifier.padding(12.dp))

                HealthCheckRow(
                    name = stringResource(R.string.yggstack),
                    stage = 0,
                    result = healthChecks[0]
                )
                HealthCheckRow(
                    name = stringResource(R.string.sing_box),
                    stage = 1,
                    result = healthChecks[1]
                )
                HealthCheckRow(
                    name = stringResource(R.string.socks_tun),
                    stage = 2,
                    result = healthChecks[2]
                )
            }
        }

        // Yggstack Details
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.yggstack_details), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                spacer(Modifier.padding(12.dp))

                DiagnosticRow(
                    label = stringResource(R.string.yggdrasil_ip),
                    value = yggIp ?: stringResource(R.string.not_connected),
                    valueColor = if (yggIp != null) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
                )
                DiagnosticRow(
                    label = stringResource(R.string.peers_connected),
                    value = "$peerCount / $totalPeers",
                    valueColor = if (peerCount > 0) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
                )
                DiagnosticRow(
                    label = stringResource(R.string.power_save_idle),
                    value = if (isPowerSaveIdle) stringResource(R.string.yes) else stringResource(R.string.no),
                    valueColor = if (isPowerSaveIdle) HybridVpnTheme.colorScheme.tertiary else HybridVpnTheme.colorScheme.onSurfaceVariant
                )
                if (isPowerSaveIdle && idleCountdown != null) {
                    DiagnosticRow(
                        label = stringResource(R.string.idle_countdown),
                        value = "${idleCountdown}s",
                        valueColor = HybridVpnTheme.colorScheme.tertiary
                    )
                }
            }
        }

        // SingBox Details
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.singbox_details), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                spacer(Modifier.padding(12.dp))

                DiagnosticRow(
                    label = stringResource(R.string.current_profile),
                    value = currentProfile ?: stringResource(R.string.none),
                    valueColor = if (currentProfile != null) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // TProxy Details
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.tproxy_details), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                spacer(Modifier.padding(12.dp))

                DiagnosticRow(
                    label = stringResource(R.string.tun_fd),
                    value = tunFd?.toString() ?: stringResource(R.string.not_connected),
                    valueColor = if (tunFd != null) HybridVpnTheme.colorScheme.primary else HybridVpnTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // System Info
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(stringResource(R.string.system_info), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                spacer(Modifier.padding(12.dp))

                DiagnosticRow(
                    label = stringResource(R.string.android_version),
                    value = "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
                )
                DiagnosticRow(
                    label = stringResource(R.string.device),
                    value = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
                )
                DiagnosticRow(
                    label = stringResource(R.string.app_version),
                    value = "1.0.0"
                )
            }
        }
    }
}

@Composable
fun DiagnosticRow(
    label: String,
    value: String,
    valueColor: Color = HybridVpnTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 14.sp, color = HybridVpnTheme.colorScheme.onSurfaceVariant)
        Text(text = value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = valueColor, maxLines = 1, overflow = androidx.compose.ui.text.TextOverflow.Ellipsis)
    }
    Divider()
}

@Composable
fun HealthCheckRow(
    name: String,
    stage: Int,
    result: HealthCheckResult?
) {
    val (icon, color, status) = when {
        result?.success == true -> (R.drawable.ic_check_circle, HybridVpnTheme.colorScheme.primary, stringResource(R.string.healthy))
        result?.success == false -> (R.drawable.ic_error, HybridVpnTheme.colorScheme.error, result?.message ?: stringResource(R.string.unhealthy))
        else -> (R.drawable.ic_help, HybridVpnTheme.colorScheme.onSurfaceVariant, stringResource(R.string.unknown))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(painterResource(icon), contentDescription = status, tint = color, modifier = Modifier.size(24.dp))
        Column {
            Text(text = name, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(text = status, fontSize = 12.sp, color = color)
        }
        if (result != null) {
            Text(
                text = "(${result.timestamp})",
                fontSize = 10.sp,
                color = HybridVpnTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }
    }
    Divider()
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