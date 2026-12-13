package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.control.SurgeAccessibilityService
import com.example.data.SettingsRepository
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.theme.SurgeTheme
import com.example.ui.theme.ThemePack
import java.util.Locale

/**
 * Device diagnostics as a technical utility, separate from Insights: battery,
 * memory, storage, CPU and network telemetry. Reached from
 * Settings -> Diagnostics; nothing here is deleted, only relocated out of
 * the usage-analytics screen.
 */
@Composable
fun DiagnosticsScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val metrics by viewModel.systemMetrics.collectAsState()
    val settings by viewModel.settingsMap.collectAsState()
    val context = LocalContext.current
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        GlassScreenHeader(
            title = "Diagnostics",
            subtitle = "Live device telemetry for troubleshooting",
            onBack = { viewModel.goBack() }
        )
        Text(
            "Technical details for troubleshooting — not usage analytics.",
            fontSize = 13.sp,
            color = tokens.textSecondary
        )

        // Voice and phone-control status. These are the states that explain
        // why a spoken command did or didn't run, without guessing.
        Text(text = "Voice & Control", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val micGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                DiagnosticRow(
                    label = "Microphone",
                    value = if (micGranted) "Granted" else "Not granted",
                    ok = micGranted,
                    tokens = tokens
                )
                DiagnosticRow(
                    label = "Speech-to-text",
                    value = if (micGranted) "Available through Android's recogniser" else "Needs microphone permission",
                    ok = micGranted,
                    tokens = tokens
                )
                DiagnosticRow(
                    label = "Read-aloud engine",
                    value = viewModel.activeVoiceEngineName(),
                    ok = settings[SettingsRepository.KEY_TTS_ENABLED] == "true",
                    tokens = tokens
                )
                DiagnosticRow(
                    label = "Hey Surge",
                    value = if (viewModel.wakeWordEnabled) viewModel.wakeStatusText else "Off",
                    ok = viewModel.wakeWordEnabled &&
                        viewModel.wakeStatusText.startsWith("Listening", ignoreCase = true),
                    tokens = tokens
                )
                val controlSetting = settings[SettingsRepository.KEY_ANDROID_CONTROL_ENABLED] == "true"
                val controlConnected = SurgeAccessibilityService.instance != null
                DiagnosticRow(
                    label = "Android Control",
                    value = when {
                        controlConnected -> "On and connected"
                        controlSetting -> "On in Surge, not connected in Accessibility settings"
                        else -> "Off"
                    },
                    ok = controlConnected,
                    tokens = tokens
                )
            }
        }

        metrics?.let { liveMetrics ->
            Text(text = "Device", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)

            // PRIMARY \u2014 the numbers worth reading at a glance: Memory,
            // Storage, and Battery get full-size cards.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    TelemetryMiniCard(
                        title = "Memory",
                        value = "${String.format(Locale.US, "%.0f", liveMetrics.ramUsagePercent)}%",
                        subtext = "${liveMetrics.usedRamGb} of ${liveMetrics.totalRamGb} GB",
                        icon = Icons.Default.Memory,
                        accentColor = accentColor,
                        percentage = liveMetrics.ramUsagePercent / 100f
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    TelemetryMiniCard(
                        title = "Storage",
                        value = "${String.format(Locale.US, "%.0f", liveMetrics.diskUsagePercent)}%",
                        subtext = "${String.format(Locale.US, "%.1f", liveMetrics.totalDiskGb - liveMetrics.freeDiskGb)} of ${liveMetrics.totalDiskGb} GB",
                        icon = Icons.Default.Save,
                        accentColor = accentColor,
                        percentage = liveMetrics.diskUsagePercent / 100f
                    )
                }
            }

            if (liveMetrics.batteryPercent >= 0) {
                TelemetryMiniCard(
                    title = "Battery",
                    value = "${liveMetrics.batteryPercent}%${if (liveMetrics.isCharging) " \u26A1" else ""}",
                    subtext = if (liveMetrics.isCharging) "Charging" else "On battery",
                    icon = if (liveMetrics.isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                    accentColor = if (liveMetrics.batteryPercent <= 15) tokens.danger else accentColor,
                    percentage = liveMetrics.batteryPercent / 100f
                )
            }

            // SECONDARY \u2014 CPU and Network stay available but compact, as a
            // single quiet strip instead of two more full-size cards.
            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CompactStat(
                        label = "CPU",
                        value = "${String.format(Locale.US, "%.0f", liveMetrics.cpuUsage)}%",
                        icon = Icons.Default.Speed,
                        accentColor = accentColor,
                        modifier = Modifier.weight(1f)
                    )
                    CompactStat(
                        label = "Network",
                        value = "\u2193${String.format(Locale.US, "%.0f", liveMetrics.netRxKbps)} \u2191${String.format(Locale.US, "%.0f", liveMetrics.netTxKbps)} kb/s",
                        icon = Icons.Default.NetworkCheck,
                        accentColor = accentColor,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            TelemetryChartSection(cpuHistory = liveMetrics.cpuHistory, ramHistory = liveMetrics.ramHistory, accentColor = accentColor)
        } ?: run {
            Box(modifier = Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = accentColor)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Loading…", fontSize = 13.sp, color = tokens.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    ok: Boolean,
    tokens: ThemePack
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, color = tokens.textSecondary)
        Text(
            value,
            fontSize = 12.sp,
            color = if (ok) tokens.accent else tokens.textMuted,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}
