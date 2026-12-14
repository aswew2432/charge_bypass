package com.chargeseparation.root

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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
 * Persistent-shell root helper for Magisk / APatch.
 *
 * A single `su` process (`su -c /system/bin/sh`) is kept open; commands are
 * sent through stdin behind a lock and answered with per-command markers plus
 * a hard 5-second timeout. If the shell dies it is restarted on the next
 * command. The su candidate fallback (`su`, `/data/adb/ap/bin/su`, ...) is
 * used only while establishing the FIRST connection - a command that merely
 * FAILS (e.g. `cat` on a missing file) is never retried on another su binary.
 *
 * No libsu, no "--mount-master" / "-mm" flags. Failed checks are never cached:
 * when no shell is up, every call attempts a fresh connection.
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

    // Only a SUCCESSFUL su binary is remembered (first-connection fallback).
    @Volatile
    private var knownGoodSu: String? = null

    private val commandCounter = AtomicLong(0)
    private val rcRegex = Regex("__CS_RC_(\\d+)__")

    // ---- the persistent shell (guarded by the RootShell monitor) ----
    private var session: ShellSession? = null
    private var connectDiag = ""
    private var anySuStarted = false

    /**
     * Runs `su -c "<cmd>"` on the persistent shell and returns the merged
     * output and exit code. The command executes exactly once: another su
     * path is only tried when no su could be started at all.
     */
    fun exec(cmd: String, timeoutSec: Long = 5): Result = synchronized(this) {
        val s = connect()
        if (s == null) {
            return Result(connectDiag, -1, false, knownGoodSu, started = false)
        }
        val outcome = s.run(cmd, timeoutSec)
        if (outcome.timedOut || outcome.broken) {
            // The shell hung or died: kill it and restart for the next command.
            closeSession()
            connect()
            return Result(outcome.output, -1, outcome.timedOut, s.suPath, started = true)
        }
        Result(outcome.output, outcome.exitCode, false, s.suPath, started = true)
    }

    /**
     * Fresh root check. Runs `id` on the persistent shell - when no shell is
     * up a new connection is attempted, so a failed check is never cached.
     * Root is OK only if the output contains "uid=0".
     */
    fun checkRoot(): RootCheck = synchronized(this) {
        val s = connect()
        if (s == null) {
            val status = if (anySuStarted) RootStatus.DENIED else RootStatus.NOT_FOUND
            return RootCheck(status, connectDiag, "")
        }
        val outcome = s.run("id", 5)
        if (outcome.timedOut || outcome.broken) {
            closeSession()
            return RootCheck(RootStatus.DENIED, outcome.output, s.suPath)
        }
        if (outcome.output.contains("uid=0")) {
            return RootCheck(RootStatus.OK, outcome.output.trim(), s.suPath)
        }
        closeSession()
        RootCheck(RootStatus.DENIED, outcome.output.trim(), s.suPath)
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

    // ------------------------------------------------------------------
    // Connection handling (caller must hold the RootShell lock)
    // ------------------------------------------------------------------

    /** Returns the live shell, or connects a new one. */
    private fun connect(): ShellSession? {
        val current = session
        if (current != null && current.alive) return current
        closeSession()
        anySuStarted = false
        val diag = StringBuilder()
        val candidates = buildList {
            knownGoodSu?.let { add(it) }
            SU_CANDIDATES.forEach { if (it != knownGoodSu) add(it) }
        }
        for (su in candidates) {
            val process = try {
                ProcessBuilder(su, "-c", "/system/bin/sh")
                    .redirectErrorStream(true)
                    .start()
            } catch (t: Throwable) {
                // Cannot run program ... error=2 (no such file), permission denied, ...
                diag.append("[$su] not found\n")
                continue
            }
            anySuStarted = true
            val s = ShellSession(su, process)
            val probe = s.run("id", 5)
            if (!probe.timedOut && !probe.broken && probe.output.contains("uid=0")) {
                session = s
                knownGoodSu = su
                connectDiag = diag.toString()
                return s
            }
            diag.append("[$su] probe failed")
            if (probe.output.isNotBlank()) diag.append(": ").append(probe.output.trim())
            diag.append('\n')
            s.close()
        }
        connectDiag = diag.toString()
        return null
    }

    private fun closeSession() {
        session?.close()
        session = null
    }

    /**
     * One persistent `su -c /system/bin/sh` process. Commands are written to
     * stdin and delimited with unique end markers plus an echoed exit code.
     */
    private class ShellSession(
        val suPath: String,
        private val process: Process
    ) {
        private val writer = BufferedWriter(OutputStreamWriter(process.outputStream))
        private val reader = BufferedReader(InputStreamReader(process.inputStream))
        private val queue = LinkedBlockingQueue<String>()
        private val runLock = Any()

        init {
            val t = Thread {
                try {
                    while (true) {
                        val line = reader.readLine() ?: break
                        queue.offer(line)
                    }
                } catch (t: Throwable) {
                    // Stream closed when the shell dies.
                }
            }
            t.isDaemon = true
            t.start()
        }

        val alive: Boolean
            get() = process.isAlive

        class Outcome(
            val output: String,
            val exitCode: Int,
            val timedOut: Boolean,
            val broken: Boolean
        )

        /** Runs one command line and collects output until its end marker. */
        fun run(cmd: String, timeoutSec: Long): Outcome = synchronized(runLock) {
            val token = RootShell.commandCounter.incrementAndGet()
            val endMarker = "__CS_END_${token}__"
            val out = StringBuilder()
            var exitCode = -1
            try {
                writer.write(cmd.replace('\n', ' ').replace('\r', ' '))
                writer.write("\n")
                // Remote shell expands $?; the literal "$" is written as \u0024.
                writer.write("echo __CS_RC_\u0024?__\n")
                writer.write("echo $endMarker\n")
                writer.flush()
            } catch (t: Throwable) {
                return Outcome(out.toString(), -1, timedOut = false, broken = true)
            }
            val deadline = System.currentTimeMillis() + timeoutSec * 1000
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    return Outcome(out.toString(), -1, timedOut = true, broken = false)
                }
                val line = queue.poll(remaining.coerceAtMost(250), TimeUnit.MILLISECONDS)
                if (line == null) {
                    if (!process.isAlive && queue.isEmpty()) {
                        return Outcome(out.toString(), -1, timedOut = false, broken = true)
                    }
                    continue
                }
                var work = line
                val endIdx = work.indexOf(endMarker)
                if (endIdx >= 0) {
                    val rest = work.substring(0, endIdx) + work.substring(endIdx + endMarker.length)
                    if (rest.isNotEmpty()) out.append(rest).append('\n')
                    return Outcome(out.toString(), exitCode, timedOut = false, broken = false)
                }
                val rcMatch = RootShell.rcRegex.find(work)
                if (rcMatch != null) {
                    exitCode = rcMatch.groupValues[1].toIntOrNull() ?: -1
                    work = work.replace(rcMatch.value, "")
                }
                if (work.isNotEmpty()) out.append(work).append('\n')
            }
            @Suppress("UNREACHABLE_CODE")
            Outcome(out.toString(), exitCode, timedOut = false, broken = false)
        }

        fun close() {
            try {
                writer.close()
            } catch (t: Throwable) {
            }
            try {
                reader.close()
            } catch (t: Throwable) {
            }
            try {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            } catch (t: Throwable) {
            }
        }
    }
}
