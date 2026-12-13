package com.example.dashboard

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import java.util.Locale
import kotlin.random.Random

data class SystemMetrics(
    val cpuUsage: Float,          // 0.0 to 100.0 \u2014 Surge's own process load, see note below
    val totalRamGb: Double,
    val usedRamGb: Double,
    val ramUsagePercent: Float,
    val totalDiskGb: Double,
    val freeDiskGb: Double,
    val diskUsagePercent: Float,
    val netRxKbps: Double,        // rx speed kbps
    val netTxKbps: Double,        // tx speed kbps
    val batteryPercent: Int,      // 0-100, or -1 if unavailable
    val isCharging: Boolean,
    val cpuHistory: List<Float>,   // History for real-time wave graph
    val ramHistory: List<Float>    // History for real-time wave graph
)

object SystemMonitor {
    private const val TAG = "SystemMonitor"

    fun startMonitoring(context: Context): Flow<SystemMetrics> = flow {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        
        var lastRxBytes = TrafficStats.getTotalRxBytes()
        var lastTxBytes = TrafficStats.getTotalTxBytes()
        var lastTimestamp = System.currentTimeMillis()

        // Real per-process CPU time tracking. Android has blocked userspace
        // access to whole-device CPU stats since API 26 (no more /proc/stat),
        // so "total system CPU usage" genuinely isn't obtainable without root.
        // What IS real and available is how much CPU time Surge's own process
        // has burned \u2014 that's what gets measured and shown here, labeled
        // honestly as Surge's own load rather than implied to be system-wide.
        var lastCpuTimeMs = Process.getElapsedCpuTime()
        var lastCpuTimestamp = System.currentTimeMillis()
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val cpuHistoryList = mutableListOf<Float>()
        val ramHistoryList = mutableListOf<Float>()

        // Seed history with a flat baseline so the graph doesn't jump on
        // first render \u2014 immediately overwritten by real samples.
        for (i in 0 until 30) {
            cpuHistoryList.add(0f)
            ramHistoryList.add(0f)
        }

        while (true) {
            activityManager.getMemoryInfo(memoryInfo)
            
            // Calculate RAM
            val totalRam = memoryInfo.totalMem.toDouble() / (1024 * 1024 * 1024)
            val freeRam = memoryInfo.availMem.toDouble() / (1024 * 1024 * 1024)
            val usedRam = totalRam - freeRam
            val ramPercent = ((usedRam / totalRam) * 100).toFloat()

            // Calculate Storage
            val path = Environment.getDataDirectory()
            val stat = StatFs(path.path)
            val blockSize = stat.blockSizeLong
            val totalBlocks = stat.blockCountLong
            val availableBlocks = stat.availableBlocksLong
            val totalDisk = (totalBlocks * blockSize).toDouble() / (1024 * 1024 * 1024)
            val freeDisk = (availableBlocks * blockSize).toDouble() / (1024 * 1024 * 1024)
            val usedDisk = totalDisk - freeDisk
            val diskPercent = ((usedDisk / totalDisk) * 100).toFloat()

            // Calculate network speeds (TrafficStats)
            val currentRx = TrafficStats.getTotalRxBytes()
            val currentTx = TrafficStats.getTotalTxBytes()
            val currentTimestamp = System.currentTimeMillis()

            val timeDiffSec = (currentTimestamp - lastTimestamp).toDouble() / 1000.0
            var rxSpeedKbps = 0.0
            var txSpeedKbps = 0.0

            if (timeDiffSec > 0) {
                if (lastRxBytes != TrafficStats.UNSUPPORTED.toLong() && currentRx > lastRxBytes) {
                    rxSpeedKbps = ((currentRx - lastRxBytes) * 8.0) / (1024.0 * timeDiffSec)
                }
                if (lastTxBytes != TrafficStats.UNSUPPORTED.toLong() && currentTx > lastTxBytes) {
                    txSpeedKbps = ((currentTx - lastTxBytes) * 8.0) / (1024.0 * timeDiffSec)
                }
            }

            lastRxBytes = currentRx
            lastTxBytes = currentTx
            lastTimestamp = currentTimestamp

            // Real CPU load for Surge's own process, normalized by core count.
            val currentCpuTimeMs = Process.getElapsedCpuTime()
            val currentCpuTimestamp = System.currentTimeMillis()
            val cpuWallDeltaMs = (currentCpuTimestamp - lastCpuTimestamp).coerceAtLeast(1)
            val cpuTimeDeltaMs = (currentCpuTimeMs - lastCpuTimeMs).coerceAtLeast(0)
            val cpuPercent = ((cpuTimeDeltaMs.toFloat() / (cpuWallDeltaMs * coreCount)) * 100f).clamp(0f, 100f)
            lastCpuTimeMs = currentCpuTimeMs
            lastCpuTimestamp = currentCpuTimestamp

            // Real battery level via BatteryManager, not simulated.
            val batteryPercent = try {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            } catch (e: Exception) { -1 }
            val isCharging = try {
                batteryManager?.isCharging ?: false
            } catch (e: Exception) { false }

            // Update Histories
            cpuHistoryList.add(cpuPercent)
            if (cpuHistoryList.size > 30) cpuHistoryList.removeAt(0)

            ramHistoryList.add(ramPercent)
            if (ramHistoryList.size > 30) ramHistoryList.removeAt(0)

            emit(
                SystemMetrics(
                    cpuUsage = cpuPercent,
                    totalRamGb = String.format(Locale.US, "%.2f", totalRam).toDouble(),
                    usedRamGb = String.format(Locale.US, "%.2f", usedRam).toDouble(),
                    ramUsagePercent = ramPercent,
                    totalDiskGb = String.format(Locale.US, "%.1f", totalDisk).toDouble(),
                    freeDiskGb = String.format(Locale.US, "%.1f", freeDisk).toDouble(),
                    diskUsagePercent = diskPercent,
                    netRxKbps = if (rxSpeedKbps < 0) 0.0 else rxSpeedKbps,
                    netTxKbps = if (txSpeedKbps < 0) 0.0 else txSpeedKbps,
                    batteryPercent = batteryPercent,
                    isCharging = isCharging,
                    cpuHistory = cpuHistoryList.toList(),
                    ramHistory = ramHistoryList.toList()
                )
            )

            delay(1000)
        }
    }

    private fun Float.clamp(min: Float, max: Float): Float =
        if (this < min) min else if (this > max) max else this
}
