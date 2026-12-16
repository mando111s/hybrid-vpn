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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.hybrid.vpn.R
import com.hybrid.vpn.ui.theme.HybridVpnTheme

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    screen: String,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top App Bar
        TopAppBar(
            title = { Text(getScreenTitle(screen)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                }
            },
            colors = TopAppBarDefaults.smallTopAppBarColors(
                containerColor = HybridVpnTheme.colorScheme.surfaceContainer
            )
        )

        // Settings Content
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                when (screen) {
                    "yggstack" -> YggstackSettingsContent()
                    "singbox" -> SingBoxSettingsContent()
                    "sockstun" -> SocksTunSettingsContent()
                    "general" -> GeneralSettingsContent()
                    "logs" -> LogsSettingsContent()
                    "diagnostics" -> DiagnosticsSettingsContent()
                    else -> GeneralSettingsContent()
                }
            }
        }
    }
}

@Composable
fun getScreenTitle(screen: String): String = when (screen) {
    "yggstack" -> stringResource(R.string.settings_yggstack)
    "singbox" -> stringResource(R.string.settings_singbox)
    "sockstun" -> stringResource(R.string.settings_sockstun)
    "general" -> stringResource(R.string.settings_general)
    "logs" -> stringResource(R.string.settings_logs)
    "diagnostics" -> stringResource(R.string.settings_diagnostics)
    else -> stringResource(R.string.settings)
}

@Composable
fun YggstackSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Configuration Section
        SettingsSection(title = stringResource(R.string.section_configuration)) {
            SettingsItem(
                title = stringResource(R.string.peers),
                subtitle = stringResource(R.string.peers_subtitle),
                onClick = { /* Navigate to peers list */ }
            )
            SettingsItem(
                title = stringResource(R.string.private_key),
                subtitle = stringResource(R.string.private_key_subtitle),
                onClick = { /* Show/Generate private key */ }
            )
            SettingsItem(
                title = stringResource(R.string.listen_addresses),
                subtitle = stringResource(R.string.listen_addresses_subtitle),
                onClick = { /* Configure listen addresses */ }
            )
            SettingsItem(
                title = stringResource(R.string.multicast),
                subtitle = stringResource(R.string.multicast_subtitle),
                onClick = { /* Configure multicast */ }
            )
            SettingsItem(
                title = stringResource(R.string.proxy_settings),
                subtitle = stringResource(R.string.proxy_settings_subtitle),
                onClick = { /* Configure proxy */ }
            )
            SettingsItem(
                title = stringResource(R.string.port_forwarding),
                subtitle = stringResource(R.string.port_forwarding_subtitle),
                onClick = { /* Configure port forwarding */ }
            )
            SettingsItem(
                title = stringResource(R.string.peer_selection),
                subtitle = stringResource(R.string.peer_selection_subtitle),
                onClick = { /* Configure peer selection mode */ }
            )
        }

        // Diagnostics Section
        SettingsSection(title = stringResource(R.string.section_diagnostics)) {
            SettingsItem(
                title = stringResource(R.string.peers_status),
                subtitle = stringResource(R.string.peers_status_subtitle),
                onClick = { /* Show peers status */ }
            )
            SettingsItem(
                title = stringResource(R.string.port_checks),
                subtitle = stringResource(R.string.port_checks_subtitle),
                onClick = { /* Show port checks */ }
            )
            SettingsItem(
                title = stringResource(R.string.ping_test),
                subtitle = stringResource(R.string.ping_test_subtitle),
                onClick = { /* Run ping test */ }
            )
            SettingsItem(
                title = stringResource(R.string.logs),
                subtitle = stringResource(R.string.logs_subtitle),
                onClick = { /* Show logs */ }
            )
        }

        // System Section
        SettingsSection(title = stringResource(R.string.section_system)) {
            SettingsItem(
                title = stringResource(R.string.power_save),
                subtitle = stringResource(R.string.power_save_subtitle),
                onClick = { /* Configure power save */ }
            )
            SettingsItem(
                title = stringResource(R.string.log_level),
                subtitle = stringResource(R.string.log_level_subtitle),
                onClick = { /* Set log level */ }
            )
            SettingsItem(
                title = stringResource(R.string.about),
                subtitle = stringResource(R.string.about_subtitle),
                onClick = { /* Show about */ }
            )
        }
    }
}

@Composable
fun SingBoxSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Profiles Section
        SettingsSection(title = stringResource(R.string.section_profiles)) {
            SettingsItem(
                title = stringResource(R.string.profiles_list),
                subtitle = stringResource(R.string.profiles_list_subtitle),
                onClick = { /* Manage profiles */ }
            )
            SettingsItem(
                title = stringResource(R.string.create_profile),
                subtitle = stringResource(R.string.create_profile_subtitle),
                onClick = { /* Create new profile */ }
            )
            SettingsItem(
                title = stringResource(R.string.import_profile),
                subtitle = stringResource(R.string.import_profile_subtitle),
                onClick = { /* Import profile */ }
            )
            SettingsItem(
                title = stringResource(R.string.export_profile),
                subtitle = stringResource(R.string.export_profile_subtitle),
                onClick = { /* Export profile */ }
            )
        }

        // Logs Section
        SettingsSection(title = stringResource(R.string.section_logs)) {
            SettingsItem(
                title = stringResource(R.string.view_logs),
                subtitle = stringResource(R.string.view_logs_subtitle),
                onClick = { /* View SingBox logs */ }
            )
            SettingsItem(
                title = stringResource(R.string.log_level),
                subtitle = stringResource(R.string.log_level_subtitle),
                onClick = { /* Set log level */ }
            )
            SettingsItem(
                title = stringResource(R.string.export_logs),
                subtitle = stringResource(R.string.export_logs_subtitle),
                onClick = { /* Export logs */ }
            )
        }

        // Settings Section
        SettingsSection(title = stringResource(R.string.section_settings)) {
            SettingsItem(
                title = stringResource(R.string.inbounds),
                subtitle = stringResource(R.string.inbounds_subtitle),
                onClick = { /* Configure inbounds */ }
            )
            SettingsItem(
                title = stringResource(R.string.outbounds),
                subtitle = stringResource(R.string.outbounds_subtitle),
                onClick = { /* Configure outbounds */ }
            )
            SettingsItem(
                title = stringResource(R.string.routing),
                subtitle = stringResource(R.string.routing_subtitle),
                onClick = { /* Configure routing */ }
            )
            SettingsItem(
                title = stringResource(R.string.dns_settings),
                subtitle = stringResource(R.string.dns_settings_subtitle),
                onClick = { /* Configure DNS */ }
            )
            SettingsItem(
                title = stringResource(R.string.tun_settings),
                subtitle = stringResource(R.string.tun_settings_subtitle),
                onClick = { /* Configure TUN */ }
            )
        }
    }
}

@Composable
fun SocksTunSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // SOCKS Configuration
        SettingsSection(title = stringResource(R.string.section_socks_config)) {
            SettingsItem(
                title = stringResource(R.string.socks_server),
                subtitle = stringResource(R.string.socks_server_subtitle),
                onClick = { /* Configure SOCKS server */ }
            )
            SettingsItem(
                title = stringResource(R.string.socks_auth),
                subtitle = stringResource(R.string.socks_auth_subtitle),
                onClick = { /* Configure SOCKS auth */ }
            )
            SettingsItem(
                title = stringResource(R.string.tunnel_type),
                subtitle = stringResource(R.string.tunnel_type_subtitle),
                onClick = { /* Select tunnel type */ }
            )
            SettingsItem(
                title = stringResource(R.string.map_dns),
                subtitle = stringResource(R.string.map_dns_subtitle),
                onClick = { /* Configure MapDNS */ }
            )
        }

        // Per-App VPN
        SettingsSection(title = stringResource(R.string.section_per_app_vpn)) {
            SettingsItem(
                title = stringResource(R.string.allowed_apps),
                subtitle = stringResource(R.string.allowed_apps_subtitle),
                onClick = { /* Select allowed apps */ }
            )
            SettingsItem(
                title = stringResource(R.string.disallowed_apps),
                subtitle = stringResource(R.string.disallowed_apps_subtitle),
                onClick = { /* Select disallowed apps */ }
            )
            SettingsItem(
                title = stringResource(R.string.bypass_local_networks),
                subtitle = stringResource(R.string.bypass_local_networks_subtitle),
                trailing = {
                    Checkbox(
                        checked = true, // Would be bound to setting
                        onCheckedChange = { /* Update setting */ }
                    )
                }
            )
        }

        // Advanced
        SettingsSection(title = stringResource(R.string.section_advanced)) {
            SettingsItem(
                title = stringResource(R.string.log_level),
                subtitle = stringResource(R.string.log_level_subtitle),
                onClick = { /* Set log level */ }
            )
            SettingsItem(
                title = stringResource(R.string.mtu),
                subtitle = stringResource(R.string.mtu_subtitle),
                onClick = { /* Set MTU */ }
            )
            SettingsItem(
                title = stringResource(R.string.interface_name),
                subtitle = stringResource(R.string.interface_name_subtitle),
                onClick = { /* Set interface name */ }
            )
        }
    }
}

@Composable
fun GeneralSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // General
        SettingsSection(title = stringResource(R.string.section_general)) {
            SettingsItem(
                title = stringResource(R.string.boot_autostart),
                subtitle = stringResource(R.string.boot_autostart_subtitle),
                trailing = {
                    Checkbox(
                        checked = false, // Would be bound to setting
                        onCheckedChange = { /* Update setting */ }
                    )
                }
            )
            SettingsItem(
                title = stringResource(R.string.cascade_auto_restart),
                subtitle = stringResource(R.string.cascade_auto_restart_subtitle),
                trailing = {
                    Checkbox(
                        checked = true,
                        onCheckedChange = { /* Update setting */ }
                    )
                }
            )
            SettingsItem(
                title = stringResource(R.string.language),
                subtitle = stringResource(R.string.language_subtitle),
                onClick = { /* Select language */ }
            )
            SettingsItem(
                title = stringResource(R.string.theme),
                subtitle = stringResource(R.string.theme_subtitle),
                onClick = { /* Select theme */ }
            )
            SettingsItem(
                title = stringResource(R.string.logs_enabled),
                subtitle = stringResource(R.string.logs_enabled_subtitle),
                trailing = {
                    Checkbox(
                        checked = true,
                        onCheckedChange = { /* Update setting */ }
                    )
                }
            )
        }

        // About
        SettingsSection(title = stringResource(R.string.section_about)) {
            SettingsItem(
                title = stringResource(R.string.version),
                subtitle = "1.0.0",
                trailing = {}
            )
            SettingsItem(
                title = stringResource(R.string.open_source_licenses),
                subtitle = stringResource(R.string.open_source_licenses_subtitle),
                onClick = { /* Show licenses */ }
            )
            SettingsItem(
                title = stringResource(R.string.privacy_policy),
                subtitle = stringResource(R.string.privacy_policy_subtitle),
                onClick = { /* Show privacy policy */ }
            )
        }
    }
}

@Composable
fun LogsSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSection(title = stringResource(R.string.section_logs)) {
            SettingsItem(
                title = stringResource(R.string.view_all_logs),
                subtitle = stringResource(R.string.view_all_logs_subtitle),
                onClick = { /* Navigate to logs screen */ }
            )
            SettingsItem(
                title = stringResource(R.string.export_logs),
                subtitle = stringResource(R.string.export_logs_subtitle),
                onClick = { /* Export all logs */ }
            )
            SettingsItem(
                title = stringResource(R.string.clear_logs),
                subtitle = stringResource(R.string.clear_logs_subtitle),
                onClick = { /* Clear all logs */ }
            )
            SettingsItem(
                title = stringResource(R.string.log_retention),
                subtitle = stringResource(R.string.log_retention_subtitle),
                onClick = { /* Configure log retention */ }
            )
        }
    }
}

@Composable
fun DiagnosticsSettingsContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSection(title = stringResource(R.string.section_diagnostics)) {
            SettingsItem(
                title = stringResource(R.string.system_info),
                subtitle = stringResource(R.string.system_info_subtitle),
                onClick = { /* Show system info */ }
            )
            SettingsItem(
                title = stringResource(R.string.network_info),
                subtitle = stringResource(R.string.network_info_subtitle),
                onClick = { /* Show network info */ }
            )
            SettingsItem(
                title = stringResource(R.string.health_check),
                subtitle = stringResource(R.string.health_check_subtitle),
                onClick = { /* Run health check */ }
            )
            SettingsItem(
                title = stringResource(R.string.export_diagnostics),
                subtitle = stringResource(R.string.export_diagnostics_subtitle),
                onClick = { /* Export diagnostics */ }
            )
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = HybridVpnTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        content()
    }
}

@Composable
fun SettingsItem(
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null
) {
    val modifier = if (onClick != null) Modifier.fillMaxWidth().clickable(onClick = onClick) else Modifier.fillMaxWidth()

    Row(
        modifier = modifier
            .padding(vertical = 12.dp)
            .background(if (onClick != null) HybridVpnTheme.colorScheme.surfaceVariant else Color.Transparent),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, fontSize = 12.sp, color = HybridVpnTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
        if (onClick != null) {
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = "Navigate", tint = HybridVpnTheme.colorScheme.onSurfaceVariant)
        }
    }
    Divider()
}