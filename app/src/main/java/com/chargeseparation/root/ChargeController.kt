package com.chargeseparation.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Charging control through [RootShell] (`su -c "<cmd>"`).
 *
 * Tested on Red Magic 5S:
 *   bypass ON : su -c "echo 0 > /sys/class/power_supply/main/charging_enabled"
 *               -> status "Not charging", usb/online stays 1, current_now near 0
 *   NORMAL    : su -c "echo 1 > /sys/class/power_supply/main/charging_enabled"
 */
object ChargeController {

    const val DEFAULT_NODE_PATH = "/sys/class/power_supply/main/charging_enabled"
    const val DEFAULT_VALUE_BYPASS = "0"
    const val DEFAULT_VALUE_NORMAL = "1"

    private const val USB_ONLINE_PATH = "/sys/class/power_supply/usb/online"
    private const val PC_PORT_ONLINE_PATH = "/sys/class/power_supply/pc_port/online"
    private const val BATTERY_STATUS_PATH = "/sys/class/power_supply/battery/status"
    private const val BATTERY_CURRENT_PATH = "/sys/class/power_supply/battery/current_now"
    private const val BATTERY_CAPACITY_PATH = "/sys/class/power_supply/battery/capacity"
    private const val BATTERY_TEMP_PATH = "/sys/class/power_supply/battery/temp"

    // Values are embedded in a root shell command line, so keep them strictly alphanumeric.
    private val SAFE_PATH = Regex("^[A-Za-z0-9_./\\-]+$")
    private val SAFE_VALUE = Regex("^[A-Za-z0-9_.+\\-]{1,16}$")

    data class Snapshot(
        val chargerOnline: Boolean = false,
        val batteryStatus: String = "Unknown",
        val currentUa: Long? = null,
        val capacity: Int? = null,
        val temperatureTenthsC: Int? = null
    ) {
        /** "Bypass active" = status "Not charging" while a charger is online. */
        val isBypassObserved: Boolean
            get() = chargerOnline && batteryStatus.equals("Not charging", ignoreCase = true)
    }

    /**
     * Fresh root check + charging-node check. Never cached: every call spawns
     * new `su -c id` processes. Used by the UI loop, the service and the boot path.
     */
    suspend fun fullRootCheck(nodePath: String): RootUiState = withContext(Dispatchers.IO) {
        val check = RootShell.checkRoot()
        if (check.status != RootStatus.OK) {
            return@withContext RootUiState(
                status = check.status,
                checked = true,
                rawOutput = check.rawOutput,
                suPath = check.suPath
            )
        }
        val path = nodePath.trim()
        if (!SAFE_PATH.matches(path)) {
            return@withContext RootUiState(
                status = RootStatus.OK,
                checked = true,
                rawOutput = check.rawOutput,
                suPath = check.suPath,
                nodeStat = "invalid node path: $path",
                nodeWritable = false
            )
        }
        val node = RootShell.checkNode(path)
        RootUiState(
            status = RootStatus.OK,
            checked = true,
            rawOutput = check.rawOutput,
            suPath = check.suPath,
            nodeStat = node.raw,
            nodeWritable = node.writable
        )
    }

    suspend fun writeNode(path: String, value: String): Boolean = withContext(Dispatchers.IO) {
        val p = path.trim()
        val v = value.trim()
        if (!SAFE_PATH.matches(p) || !SAFE_VALUE.matches(v)) return@withContext false
        try {
            val result = RootShell.exec("echo $v > $p")
            result.started && !result.timedOut && result.exitCode == 0
        } catch (t: Throwable) {
            false
        }
    }

    suspend fun readNode(path: String): String? = withContext(Dispatchers.IO) {
        val p = path.trim()
        if (!SAFE_PATH.matches(p)) return@withContext null
        try {
            val direct = File(p).readText().trim()
            if (direct.isNotEmpty()) return@withContext direct
        } catch (t: Throwable) {
            // fall through to a root read
        }
        try {
            val result = RootShell.exec("cat $p")
            if (result.started && !result.timedOut && result.exitCode == 0) {
                result.output.trim().ifEmpty { null }
            } else {
                null
            }
        } catch (t: Throwable) {
            null
        }
    }

    suspend fun readSnapshot(): Snapshot {
        val usbOnline = readNode(USB_ONLINE_PATH)
        val pcPortOnline = readNode(PC_PORT_ONLINE_PATH)
        return Snapshot(
            chargerOnline = usbOnline?.trim() == "1" || pcPortOnline?.trim() == "1",
            batteryStatus = readNode(BATTERY_STATUS_PATH)?.trim() ?: "Unknown",
            currentUa = readNode(BATTERY_CURRENT_PATH)?.trim()?.toLongOrNull(),
            capacity = readNode(BATTERY_CAPACITY_PATH)?.trim()?.toIntOrNull(),
            temperatureTenthsC = readNode(BATTERY_TEMP_PATH)?.trim()?.toIntOrNull()
        )
    }

    /** enabled=true writes the NORMAL value, enabled=false writes the BYPASS value. */
    suspend fun setChargingEnabled(
        enabled: Boolean,
        nodePath: String,
        valueBypass: String,
        valueNormal: String
    ): Boolean = writeNode(nodePath, if (enabled) valueNormal else valueBypass)

    /** SAFETY: force normal charging. */
    suspend fun forceNormal(nodePath: String, valueNormal: String): Boolean =
        writeNode(nodePath, valueNormal)
}
