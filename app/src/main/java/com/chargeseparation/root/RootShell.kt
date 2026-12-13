package com.chargeseparation.root

import java.util.concurrent.TimeUnit

/**
 * UI state for the root status card.
 */
enum class RootStatus { CHECKING, OK, DENIED, NOT_FOUND }

data class RootUiState(
    val status: RootStatus = RootStatus.CHECKING,
    val checked: Boolean = false,
    val rawOutput: String = "",
    val suPath: String = "",
    val nodeStat: String = "",
    val nodeWritable: Boolean = true
)

/**
 * Minimal ProcessBuilder-based root helper for Magisk / APatch.
 *
 * Every command runs as `su -c "<cmd>"` with a hard 5-second timeout:
 *
 *     ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
 *
 * - No libsu, no "--mount-master" / "-mm" flags.
 * - Failed checks are NEVER cached: [checkRoot] spawns fresh processes every
 *   single call. Only a su binary that actually worked is remembered, and even
 *   then every call falls back through the candidate list on failure.
 */
object RootShell {

    /** Candidate su locations: plain "su" (PATH) first, then common absolute paths. */
    private val SU_CANDIDATES = listOf(
        "su",
        "/data/adb/ap/bin/su", // APatch
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su"
    )

    /** Result of running one command. */
    data class Result(
        val output: String,
        val exitCode: Int,
        val timedOut: Boolean,
        val suPath: String?,
        val started: Boolean
    )

    /** Result of a full root check. */
    data class RootCheck(
        val status: RootStatus,
        val rawOutput: String,
        val suPath: String
    )

    /** Result of stat-ing the charging node. */
    data class NodeCheck(
        val raw: String,
        val exists: Boolean,
        val writable: Boolean
    )

    // Only a SUCCESSFUL su binary is remembered. A failed check is never cached.
    @Volatile
    private var knownGoodSu: String? = null

    /**
     * Runs `su -c "<cmd>"` and returns the merged output and exit code.
     * Tries the previously working su first, then every candidate path in order.
     */
    fun exec(cmd: String, timeoutSec: Long = 5): Result {
        val candidates = buildList {
            knownGoodSu?.let { add(it) }
            SU_CANDIDATES.forEach { if (it != knownGoodSu) add(it) }
        }
        val allOutput = StringBuilder()
        var lastExit = -1
        var lastSu: String? = null
        var anyStarted = false
        for (su in candidates) {
            val result = runOnce(su, cmd, timeoutSec)
            if (result == null) {
                allOutput.append("[$su] not found\n")
                continue
            }
            anyStarted = true
            lastSu = su
            allOutput.append(diag(su, result)).append('\n')
            lastExit = result.exitCode
            if (!result.timedOut && result.exitCode == 0) {
                knownGoodSu = su
                return Result(result.output, result.exitCode, false, su, true)
            }
            // This su failed or hung: try the next candidate.
        }
        return Result(allOutput.toString(), lastExit, false, lastSu, anyStarted)
    }

    /**
     * Fresh root check - never cached. Runs `su -c id` on a background thread
     * context; root is OK only if the output contains "uid=0". If plain "su"
     * fails, the APatch/Magisk su paths are tried in order.
     */
    fun checkRoot(): RootCheck {
        val sb = StringBuilder()
        var startedAny = false
        var lastSu = ""
        for (su in SU_CANDIDATES) {
            val result = runOnce(su, "id", 5)
            if (result == null) {
                sb.append("[$su] not found\n")
                continue
            }
            startedAny = true
            lastSu = su
            sb.append(diag(su, result)).append('\n')
            if (result.output.contains("uid=0")) {
                knownGoodSu = su
                return RootCheck(RootStatus.OK, sb.toString(), su)
            }
        }
        return if (startedAny) {
            RootCheck(RootStatus.DENIED, sb.toString(), lastSu)
        } else {
            RootCheck(RootStatus.NOT_FOUND, sb.toString(), lastSu)
        }
    }

    /**
     * After root works: re-read the charging node with stat and check that it
     * is actually writable.
     */
    fun checkNode(nodePath: String): NodeCheck {
        val cmd = "stat -c '%A %U %n' $nodePath 2>&1; " +
            "test -w $nodePath && echo __WRITABLE__ || echo __NOT_WRITABLE__"
        val result = exec(cmd)
        val raw = result.output
        val exists = result.started && !raw.contains("No such file or directory")
        val mode = Regex("[-bcdeflps][rwxsStT-]{9}").find(raw)?.value ?: ""
        val testWritable = raw.contains("__WRITABLE__") && !raw.contains("__NOT_WRITABLE__")
        return NodeCheck(
            raw = raw.trim(),
            exists = exists,
            writable = exists && mode.contains('w') && testWritable
        )
    }

    private fun diag(su: String, result: Result): String =
        "[$su] (exit ${result.exitCode}${if (result.timedOut) ", timed out" else ""}):\n" + result.output

    /**
     * Starts `su -c <cmd>`, reads the merged output on a helper thread, waits up
     * to [timeoutSec] seconds, then destroys the process. Returns null when the
     * su binary cannot be started at all (e.g. no such file).
     */
    private fun runOnce(su: String, cmd: String, timeoutSec: Long): Result? {
        return try {
            val process = ProcessBuilder(su, "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val out = StringBuilder()
            val reader = Thread {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { out.append(it).append('\n') }
                    }
                } catch (t: Throwable) {
                    // process destroyed / stream closed
                }
            }
            reader.isDaemon = true
            reader.start()

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            }
            reader.join(1_000)
            Result(
                output = out.toString(),
                exitCode = if (finished) process.exitValue() else -1,
                timedOut = !finished,
                suPath = su,
                started = true
            )
        } catch (t: Throwable) {
            // Cannot run program ... error=2 (no such file), permission denied, ...
            null
        }
    }
}
