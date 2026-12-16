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
import com.hybrid.vpn.ui.theme.HybridVpnTheme
import com.hybrid.vpn.ui.viewmodel.MainViewModel

@Composable
fun LogsScreen(viewModel: MainViewModel) {
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val autoScroll by remember { mutableStateOf(true) }
    val filter by remember { mutableStateOf("All") }

    val filteredLogs = remember(logs, filter) {
        logs.filter { log ->
            when (filter) {
                "Error" -> log.startsWith("[E]")
                "Warn" -> log.startsWith("[W]")
                "Info" -> log.startsWith("[I]")
                "Debug" -> log.startsWith("[D]")
                else -> true
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top App Bar
        TopAppBar(
            title = { Text(stringResource(R.string.logs)) },
            navigationIcon = {
                IconButton(onClick = { /* Navigate back */ }) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                }
            },
            colors = TopAppBarDefaults.smallTopAppBarColors(
                containerColor = HybridVpnTheme.colorScheme.surfaceContainer
            ),
            actions = {
                // Filter dropdown
                IconButton(onClick = { /* Show filter menu */ }) {
                    Icon(painterResource(R.drawable.ic_filter), contentDescription = "Filter")
                }
                // Clear logs
                IconButton(onClick = { viewModel.clearLogs() }) {
                    Icon(painterResource(R.drawable.ic_clear), contentDescription = "Clear Logs")
                }
                // Export logs
                IconButton(onClick = { /* Export logs */ }) {
                    Icon(painterResource(R.drawable.ic_export), contentDescription = "Export Logs")
                }
            }
        )

        // Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("All", "Error", "Warn", "Info", "Debug").forEach { f ->
                FilterChip(
                    label = f,
                    selected = filter == f,
                    onClick = { /* Update filter */ }
                )
            }
        }

        // Log List
        Card(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(scrollState),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (filteredLogs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_logs),
                        fontSize = 14.sp,
                        color = HybridVpnTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        filteredLogs.forEach { log ->
                            LogEntry(log = log)
                        }
                    }
                }
            }
        }

        // Bottom Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = { viewModel.clearLogs() },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.clear_logs))
            }
            Button(
                onClick = { /* Export logs */ },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.export_logs))
            }
        }
    }
}

@Composable
fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = if (selected) {
        androidx.compose.material3.FilterChipDefaults.filterChipColors(
            containerColor = HybridVpnTheme.colorScheme.primaryContainer,
            labelColor = HybridVpnTheme.colorScheme.onPrimaryContainer
        )
    } else {
        androidx.compose.material3.FilterChipDefaults.filterChipColors(
            containerColor = HybridVpnTheme.colorScheme.surfaceVariant,
            labelColor = HybridVpnTheme.colorScheme.onSurfaceVariant
        )
    }

    androidx.compose.material3.FilterChip(
        onClick = onClick,
        selected = selected,
        label = { Text(text = label) },
        colors = colors,
        modifier = Modifier.height(32.dp)
    )
}

@Composable
fun LogEntry(log: String) {
    val (level, color) = when {
        log.startsWith("[E]") -> ("ERROR", HybridVpnTheme.colorScheme.error)
        log.startsWith("[W]") -> ("WARN", HybridVpnTheme.colorScheme.tertiary)
        log.startsWith("[I]") -> ("INFO", HybridVpnTheme.colorScheme.primary)
        log.startsWith("[D]") -> ("DEBUG", HybridVpnTheme.colorScheme.onSurfaceVariant)
        else -> ("", HybridVpnTheme.colorScheme.onSurface)
    }

    Text(
        text = log,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        color = color,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .selectable()
    )
}