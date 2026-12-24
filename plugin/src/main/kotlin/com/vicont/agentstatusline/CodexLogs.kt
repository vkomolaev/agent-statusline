package com.vicont.agentstatusline

import com.google.gson.JsonObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.name

private const val TAIL_BYTES = 256 * 1024L

// Older records of a huge log are not searched.
private const val MAX_TAIL_BYTES = 64 * 1024 * 1024L

/** Follows one session log: reads the tail first, then only complete appended lines. */
class CodexLog(val file: Path) {
    var status = AgentStatus()
        private set
    var limitId: String? = null
        private set
    var limitsAt: Instant = Instant.EPOCH
        private set
    private var offset = 0L

    fun poll(): CodexLog {
        try {
            FileChannel.open(file).use { channel ->
                val size = channel.size()
                if (offset in 1..size) offset += fold(read(channel, offset, size)) else readTail(channel, size)
            }
        } catch (_: IOException) {
            // The log is gone or unreadable: the last valid values stay.
        }
        return this
    }

    private fun readTail(channel: FileChannel, size: Long) {
        var length = TAIL_BYTES
        while (true) {
            status = AgentStatus(); limitId = null; limitsAt = Instant.EPOCH
            val start = (size - length).coerceAtLeast(0)
            val bytes = read(channel, start, size)
            val skipped = if (start == 0L) 0 else bytes.indexOf('\n'.code.toByte()) + 1
            offset = start + skipped + fold(bytes.copyOfRange(skipped, bytes.size))
            val complete = status.model != null && status.contextTokens != null && status.limits != null
            if (complete || start == 0L || length >= MAX_TAIL_BYTES) return
            length *= 4
        }
    }

    private fun read(channel: FileChannel, from: Long, to: Long): ByteArray {
        val buffer = ByteBuffer.allocate((to - from).toInt())
        while (buffer.hasRemaining()) if (channel.read(buffer, from + buffer.position()) <= 0) break
        return buffer.array().copyOf(buffer.position())
    }

    /** Returns how many bytes were consumed: an unfinished last line is left for the next poll. */
    private fun fold(bytes: ByteArray): Int {
        val end = bytes.lastIndexOf('\n'.code.toByte()) + 1
        bytes.decodeToString(0, end).lineSequence()
            .filter { "turn_context" in it || "token_count" in it }
            .mapNotNull(::parseObject).forEach(::apply)
        return end
    }

    private fun apply(line: JsonObject) {
        val payload = line.obj("payload") ?: return
        if (line.text("type") == "turn_context") {
            status = status.copy(model = payload.text("model") ?: status.model, effort = payload.text("effort"))
        } else if (payload.text("type") == "token_count") {
            val info = payload.obj("info")
            val tokens = info?.obj("last_token_usage")?.number("input_tokens")?.toLong() ?: 0
            if (tokens > 0) status = status.copy(contextTokens = tokens, windowSize = info?.number("model_context_window")?.toLong())
            val limits = payload.obj("rate_limits") ?: return
            val windows = listOfNotNull(limits.obj("primary"), limits.obj("secondary"))
            fun limit(minutes: Double) = windows.find { it.number("window_minutes") == minutes }
                ?.let { json -> json.number("used_percent")?.let { Limit(it, epochSecond(json.number("resets_at"))) } }
            val parsed = Limits(limit(300.0), limit(10_080.0))
            if (parsed == Limits(null, null)) return
            status = status.copy(limits = parsed)
            limitId = limits.text("limit_id")
            limitsAt = line.text("timestamp")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: limitsAt
        }
    }
}

data class CodexView(val status: AgentStatus?, val ambiguous: Boolean = false)

/** Decides which log belongs to a tab for one run of Codex. */
class CodexBinding {
    private var ambiguous = false

    /** [own] is the log the tab's process holds open; [othersInFolder] means other tabs run unbound Codex here. */
    fun choose(own: CodexLog?, candidates: List<CodexLog>, othersInFolder: Boolean): CodexView {
        if (own != null) return CodexView(own.status)
        if (othersInFolder || candidates.size > 1) ambiguous = true
        if (candidates.isEmpty()) return CodexView(null)
        if (!ambiguous) return CodexView(candidates.single().status)
        val limited = candidates.filter { it.status.limits != null }
        val limits = if (limited.distinctBy { it.limitId }.size == 1) limited.maxBy { it.limitsAt }.status.limits else null
        return CodexView(AgentStatus(limits = limits), ambiguous = true)
    }
}

/** Finds session logs on disk and the processes that hold them open. */
object CodexLogs {
    private data class Header(val cwd: String?, val subagent: Boolean)

    private val headers = ConcurrentHashMap<Path, Header>()

    fun isSubagent(file: Path): Boolean = header(file)?.subagent == true

    /** Logs of sessions in [cwd] written since [since], in any date folder: a resumed session keeps its old file. [exclude] holds real paths. */
    fun written(homes: List<Path>, cwd: Path, since: Instant, exclude: Set<Path>): List<Path> =
        homes.map { it.resolve("sessions") }.filter { it.exists() }.flatMap { root ->
            Files.walk(root, 4).use { files -> files.filter { isLog(it) && modified(it) >= since }.toList() }
        }.filter { file ->
            real(file) !in exclude && header(file)?.let { !it.subagent && it.cwd != null && real(Path.of(it.cwd)) == real(cwd) } == true
        }

    /** Open session logs by process id. The shared app-server is left out: it holds the logs of every session. */
    fun openByProcess(): Map<Long, List<Path>> {
        return parseLsof(output(5, "lsof", "-w", "-n", "-P", "-c", "codex", "-Fpn")).filterKeys { pid -> ProcessHandle.of(pid).map(::agentOf).orElse(null) == Agent.CODEX }
    }

    /** The lines a command prints, or nothing when it fails to start or is killed after [seconds]. */
    internal fun output(seconds: Long, vararg command: String): List<String> =
        try {
            val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            CompletableFuture.delayedExecutor(seconds, TimeUnit.SECONDS).execute { process.destroyForcibly() }
            val lines = process.inputStream.bufferedReader().use { it.readLines() }
            // Codes above 128 mean a signal: the list may be cut short.
            if (process.waitFor() > 128) emptyList() else lines
        } catch (_: IOException) {
            emptyList()
        }

    fun parseLsof(lines: List<String>): Map<Long, List<Path>> {
        val logs = mutableMapOf<Long, MutableList<Path>>()
        var pid = 0L
        for (line in lines) {
            if (line.startsWith("p")) pid = line.drop(1).toLongOrNull() ?: 0
            else if (line.startsWith("n/")) Path.of(line.drop(1)).takeIf(::isLog)?.let { logs.getOrPut(pid) { mutableListOf() }.add(it) }
        }
        return logs
    }

    fun modified(file: Path): Instant =
        try { file.getLastModifiedTime().toInstant() } catch (_: IOException) { Instant.EPOCH }

    fun real(path: Path): Path = try { path.toRealPath() } catch (_: IOException) { path }

    private fun isLog(file: Path) = file.name.startsWith("rollout-") && file.name.endsWith(".jsonl")

    private fun header(file: Path): Header? = headers[file] ?: readHeader(file)?.also { headers[file] = it }

    private fun readHeader(file: Path): Header? {
        val line = try { Files.newBufferedReader(file).use { it.readLine() } } catch (_: IOException) { null }
        val payload = line?.let(::parseObject)?.obj("payload") ?: return null
        return Header(payload.text("cwd"), payload.text("thread_source") == "subagent" || payload.obj("source")?.has("subagent") == true)
    }
}

fun agentOf(process: ProcessHandle): Agent? =
    process.info().let { agentOfProcess(it.command().orElse(null), it.arguments().orElse(emptyArray()).toList()) }
