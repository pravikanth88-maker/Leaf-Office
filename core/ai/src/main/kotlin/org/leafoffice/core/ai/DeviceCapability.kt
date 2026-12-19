package org.leafoffice.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs

/** What local AI features the device's RAM allows by default. */
enum class AiTier(val label: String, val summary: String) {
    /** Under 6 GB RAM: local models are not recommended. */
    Unsupported("Under 6 GB RAM", "Too little memory for local AI models."),

    /** 6 GB RAM: small Q&A / summary models only. */
    QuestionsOnly("Questions & summaries", "6 GB RAM detected — best for lightweight models (0.6B–1B)."),

    /** 8 GB RAM and up: full local assistant support. */
    Full("Full local AI", "8 GB+ RAM detected — supports Gemma 4 E2B and larger models."),
}

data class DeviceCapabilities(
    val totalRamGb: Double,
    val availableRamGb: Double,
    val freeStorageGb: Double,
    val supportsArm64: Boolean,
    val thermalStatus: Int,
    val tier: AiTier,
) {
    val isHot: Boolean get() = Build.VERSION.SDK_INT >= 29 && thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    fun canRun(spec: ModelSpec): Boolean = supportsArm64 && totalRamGb >= spec.minRamGb - 0.5
}

object DeviceCapability {
    private const val GB = 1024.0 * 1024.0 * 1024.0

    fun inspect(context: Context): DeviceCapabilities {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val totalGb = mem.totalMem / GB
        val availGb = mem.availMem / GB

        val stat = StatFs(context.filesDir.absolutePath)
        val freeStorageGb = (stat.availableBlocksLong * stat.blockSizeLong) / GB

        val arm64 = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(PowerManager::class.java).currentThermalStatus
        } else {
            0
        }

        // Real phones report slightly under 6/8 GB (e.g. 5.6 GB or 7.4 GB) after kernel reserve.
        val tier = when {
            totalGb >= 7.0 -> AiTier.Full
            totalGb >= 5.2 -> AiTier.QuestionsOnly
            else -> AiTier.Unsupported
        }
        return DeviceCapabilities(
            totalRamGb = totalGb,
            availableRamGb = availGb,
            freeStorageGb = freeStorageGb,
            supportsArm64 = arm64,
            thermalStatus = thermal,
            tier = tier,
        )
    }
}
