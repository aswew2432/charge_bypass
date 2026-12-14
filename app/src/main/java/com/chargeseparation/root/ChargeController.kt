package com.chargeseparation.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Charging control through [RootShell] (one persistent `su` shell).
 *
 * Tested on Red Magic 5S:
 *   bypass ON : echo 0 > /sys/class/power_supply/main/charging_enabled
 *               -> status "Not charging", usb/online stays 1, current_now near 0
 *   NORMAL    : echo 1 > /sys/class/power_supply/main/charging_enabled
 */
object ChargeController {

    const val DEFAULT_NODE_PATH = "/sys/class/power_supply/main/charging_enabled"
    const val DEFAULT_VALUE_BYPASS = "0"
    const val DEFAULT_VALUE_NORMAL = "1"

    private const val USB_ONLINE_PATH = "/sys/class/power_supply/usb/online"
    private const val PC_PORT_ONLINE_PATH = "/sys/class/power_supply/pc_port/online"
    private const val BATTERY_STATUS_PATH = "/sys/class/power_supply/battery/status"
    private const val BATTERY_CURRENT_PATH = "/sys/class/power_supply/battery/current_now"

    // Values are embedded in a root shell command line, so keep them strictly alphanumeric.
    private val SAFE_PATH = Regex("^[A-Za-z0-9_./\\\\-]+$")
    private val SAFE_VALUE = Regex("^[A-Za-z0-9_.+\\\\-]{1,16}$")

    /**
     * ONE root call reads all four sysfs values; the echo markers separate the
     * files safely (cat with several files just concatenates them).
     */
    private const val SNAPSHOT_CMD =
        "echo __CS_V1__;" +
            "cat $BATTERY_STATUS_PATH;" +
            "echo __CS_V2__;" +
            "cat $BATTERY_CURRENT_PATH;" +
            "echo __CS_V3__;" +
            "cat $USB_ONLINE_PATH;" +
            "echo __CS_V4__;" +
            "cat $PC_PORT_ONLINE_PATH;" +
            "echo __CS_V5__"

    /**
     * Sysfs values read with a single root call. [batteryStatus], [currentUa],
     * [usbOnline] and [pcPortOnline] are null when their file could not be
     * read; [readOk] is false when the whole root call failed.
     *
     * Charger state, battery level and temperature do NOT come from here:
     * they are taken from the sticky ACTION_BATTERY_CHANGED broadcast (no root
     * needed). A failed root read must never clear the last known good values.
     */
    data class Snapshot(
        val batteryStatus: String? = null,
        val currentUa: Long? = null,
        val usbOnline: Boolean? = null,
        val pcPortOnline: Boolean? = null,
        val readOk: Boolean = false
    )

    /**
     * Fresh root check + charging-node check. Every call runs new `id`/`stat`
     * commands on the persistent shell (a failed check is never cached).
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

    /**
     * Reads the sysfs status values with ONE root command per refresh.
     * Callers keep their last known good values when [readOk] is false.
     */
    suspend fun readSnapshot(): Snapshot = withContext(Dispatchers.IO) {
        try {
            val result = RootShell.exec(SNAPSHOT_CMD)
            if (!result.started || result.timedOut || !result.output.contains("__CS_V5__")) {
                return@withContext Snapshot(readOk = false)
            }
            parseSnapshot(result.output)
        } catch (t: Throwable) {
            Snapshot(readOk = false)
        }
    }

    private fun parseSnapshot(output: String): Snapshot {
        fun segment(from: String, to: String): String? {
            val i = output.indexOf(from)
            val j = output.indexOf(to, i + from.length)
            if (i < 0 || j < 0) return null
            return output.substring(i + from.length, j)
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.contains("No such file") }
        }
        return Snapshot(
            batteryStatus = segment("__CS_V1__", "__CS_V2__"),
            currentUa = segment("__CS_V2__", "__CS_V3__")?.toLongOrNull(),
            usbOnline = segment("__CS_V3__", "__CS_V4__")?.let { it == "1" },
            pcPortOnline = segment("__CS_V4__", "__CS_V5__")?.let { it == "1" },
            readOk = true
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
