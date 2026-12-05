package com.ailite.app.feature.agent.domain.container

import android.content.Context
import com.ailite.app.core.util.FileLogger
import com.ailite.app.feature.settings.data.repository.ExternalRuntimeSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

/**
 * Droidspaces 容器执行后端（真内核级：namespace + pivot_root + 独立 init）。
 *
 * 本应用不实现容器本身，只做**执行代理**：容器生命周期由用户安装的 Droidspaces APK 管理，
 * 这里通过它的 CLI 在指定容器内跑命令。
 *
 * 关键约束（均来自 Droidspaces 的实际行为）：
 * - 二进制固定在 `/data/local/Droidspaces/bin/droidspaces`，需要 root（走 `su -c`）；
 * - `run` 只能进**已运行**的容器，未运行时返回 255；
 * - `run` 的工作目录固定为 `/`，所以命令前面要拼 `cd <workspace> &&`；
 * - bind mount 只能在 `start` 时生效，`run` 无法临时加挂载；
 * - `--json show` 只列运行中的容器，`total` 才包含已停止的。
 */
@Singleton
class DroidspacesEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: ExternalRuntimeSettingsRepository
) : CommandEngine {

    private companion object {
        const val TAG = "DroidspacesEngine"

        /** Droidspaces 二进制固定位置（由其安装器写入）。 */
        const val BIN = "/data/local/Droidspaces/bin/droidspaces"

        /** 容器工作区根（AiCode 约定的工作目录挂载点）。 */
        const val CONTAINER_WORKSPACE = "/root/workspace"

        /** 进程退出等待宽限，超时后强杀。 */
        const val KILL_GRACE_MS = 300L

        /** 探测用的短超时：`su` 弹授权框时由调用方决定是否继续等。 */
        const val PROBE_TIMEOUT_MS = 8_000L
    }

    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
    override val initProgress: StateFlow<ContainerInitState> = _initProgress.asStateFlow()

    /**
     * 容器名的内存缓存。
     *
     * [CommandEngine.isProvisioned] 是同步方法，若在里面 runBlocking 读 DataStore，
     * 而调用方在 UI 线程，DataStore 首次初始化（IO 线程）与之互等会永久阻塞——
     * 表现为切到本后端后新会话一直转圈。故只用 IO 协程持续收集，同步方法读缓存。
     */
    @Volatile
    private var cachedContainer: String = ""

    init {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            settings.droidspacesContainerFlow.collect { cachedContainer = it }
        }
    }

    // ── 探测 ────────────────────────────────────────────────────────────

    /** 二进制是否已安装（不需要 root，只查文件）。 */
    fun isBinaryPresent(): Boolean = File(BIN).canExecute() || File(BIN).exists()

    /**
     * 内核能力探测：`droidspaces --json check`。
     * `requirements_met` 为 1 表示必需项全过；缺项时返回明细供 UI 显示。
     */
    fun probeKernel(): ProbeResult {
        if (!isBinaryPresent()) {
            return ProbeResult(installed = false, kernelOk = false, version = null, missing = listOf("未安装 Droidspaces"))
        }
        val raw = runSu("$BIN --json check", PROBE_TIMEOUT_MS)
            ?: return ProbeResult(installed = true, kernelOk = false, version = null, missing = listOf("无法获取 root 权限"))
        val version = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        val met = Regex("\"requirements_met\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1) == "1"
        val missing = if (met) emptyList() else {
            Regex("\"([a-z_0-9]+)\"\\s*:\\s*0").findAll(raw)
                .map { it.groupValues[1] }
                .filter { it != "requirements_met" }
                .toList()
        }
        return ProbeResult(installed = true, kernelOk = met, version = version, missing = missing)
    }

    /** 列出所有已安装容器（含已停止）：扫 workspace 目录 + `--json show` 补运行态。 */
        /** 列出所有已安装容器（含已停止）。 */
    fun listContainers(): List<ContainerEntry> {
        // /data/local 对应用进程不可读，必须借 root 读 container.config；
        // 直接用 File.listFiles() 会拿到 null，表现为容器列表永远为空。
        val script = "for f in /data/local/Droidspaces/Containers/*/container.config; do " +
            "[ -f \"\$f\" ] || continue; echo \"@@FILE:\$f\"; cat \"\$f\"; done"
        val raw = runSu(script, PROBE_TIMEOUT_MS).orEmpty()

        val onDisk = raw.split("@@FILE:")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapNotNull { block ->
                val lines = block.lineSequence().toList()
                val filePath = lines.firstOrNull()?.trim() ?: return@mapNotNull null
                val dirName = filePath.substringBeforeLast('/').substringAfterLast('/')
                val map = lines.drop(1)
                    .filter { '=' in it && !it.trimStart().startsWith("#") }
                    .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
                if (map.isEmpty()) return@mapNotNull null
                ContainerEntry(
                    name = map["name"] ?: dirName,
                    rootfsPath = map["rootfs_path"].orEmpty(),
                    hostname = map["hostname"] ?: dirName,
                    running = false,
                    osName = "",
                    pid = 0
                )
            }
            .distinctBy { it.name }

        val runningJson = runSu("$BIN --json show", PROBE_TIMEOUT_MS).orEmpty()
        val running = Regex("\\{[^{}]*\"name\"\\s*:\\s*\"([^\"]+)\"[^{}]*\\}")
            .findAll(runningJson)
            .mapNotNull { m ->
                val block = m.value
                val name = m.groupValues[1]
                val pid = Regex("\"pid\"\\s*:\\s*(\\d+)").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val os = Regex("\"os\"\\s*:\\s*\"([^\"]*)\"").find(block)?.groupValues?.get(1).orEmpty()
                name to (pid to os)
            }
            .toMap()

        return onDisk.map { e ->
            val r = running[e.name]
            if (r != null) e.copy(running = true, pid = r.first, osName = r.second) else e
        }.sortedBy { it.name }
    }


    // ── CommandEngine ──────────────────────────────────────────────────

        override fun runCommandStream(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): Flow<CommandEvent> = channelFlow {
        val container = settings.droidspacesContainer()
        if (container.isBlank()) {
            send(CommandEvent.Line("未选择 Droidspaces 容器：需要先在 设置 → 外部容器 里选择"))
            send(CommandEvent.Exit(1))
            return@channelFlow
        }
        if (!isBinaryPresent()) {
            send(CommandEvent.Line("未检测到 Droidspaces：$BIN 不存在"))
            send(CommandEvent.Exit(1))
            return@channelFlow
        }

        val full = buildCommand(command, projectPath)
        val argv = listOf("su", "-c", "$BIN -n ${shellQuote(container)} run ${shellQuote(full)}")
        FileLogger.d(TAG, "执行: su -c \"$BIN -n $container run <cmd>\"")

        val process = try {
            ProcessBuilder(argv)
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .start()
        } catch (e: Exception) {
            FileLogger.e(TAG, "启动 droidspaces 失败: ${e.message}", e)
            send(CommandEvent.Line("启动失败：${e.message}"))
            send(CommandEvent.Exit(null))
            return@channelFlow
        }

        // 阻塞读放独立协程：channelFlow + trySend 才能在超时后真正中断读线程
        val reader = launch(Dispatchers.IO) {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { trySend(CommandEvent.Line(it)) }
                }
            }
        }

        val finished = withTimeoutOrNull(timeoutMs) { reader.join() }
        val exitCode: Int? = if (finished == null) {
            process.destroyForcibly()
            reader.cancel()
            send(CommandEvent.Line("命令超时（${timeoutMs / 1000}s），已终止"))
            null
        } else {
            if (process.waitFor(KILL_GRACE_MS, TimeUnit.MILLISECONDS)) process.exitValue() else null
        }
        send(CommandEvent.Exit(exitCode))
    }.flowOn(Dispatchers.IO)
.flowOn(Dispatchers.IO)

    override suspend fun runCommandSync(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): String = collectOutput(command, projectPath, timeoutMs, UNBOUNDED_CHARS)

    override suspend fun runCommandSyncWithExit(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): CommandResult {
        val sb = StringBuilder()
        var code: Int? = null
        runCommandStream(command, projectPath, timeoutMs).collect { ev ->
            when (ev) {
                is CommandEvent.Line -> if (sb.length < BOUNDED_CHARS) sb.appendLine(ev.text)
                is CommandEvent.Exit -> code = ev.code
            }
        }
        val truncated = sb.length >= BOUNDED_CHARS
        return CommandResult(sb.toString().trimEnd(), code, truncated)
    }

    override suspend fun runCommandSyncUnbounded(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): CommandResult = runCommandSyncWithExit(command, projectPath, timeoutMs)

    override suspend fun runCommandSyncIfReady(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): CommandResult? {
        if (!isBinaryPresent()) return null
        if (settings.droidspacesContainer().isBlank()) return null
        return runCommandSyncWithExit(command, projectPath, timeoutMs)
    }

    override fun isContainerInstalled(): Boolean = isBinaryPresent()

    override fun isProvisioned(): Boolean = isBinaryPresent() && cachedContainer.isNotBlank()

    override fun defaultShell(): String = "/bin/bash"

    override fun notReadyHint(): String? = when {
        !isBinaryPresent() -> "未安装 Droidspaces：请先安装其 APK 并在设置里选择容器"
        else -> null
    }

    override suspend fun ensureInstalled() {
        if (!isBinaryPresent()) {
            _initProgress.value = ContainerInitState.Failed("未安装 Droidspaces")
            return
        }
        _initProgress.value = ContainerInitState.Ready
    }

    // ── 内部工具 ────────────────────────────────────────────────────────

    private fun buildCommand(command: String, projectPath: String?): String {
        // run 的工作目录是 /，必须自己 cd；项目路径在容器内固定映射到 /root/workspace。
        return if (projectPath != null) "cd $CONTAINER_WORKSPACE && $command" else command
    }

    private suspend fun collectOutput(
        command: String,
        projectPath: String?,
        timeoutMs: Long,
        limit: Int
    ): String {
        val sb = StringBuilder()
        runCommandStream(command, projectPath, timeoutMs).collect { ev ->
            if (ev is CommandEvent.Line && sb.length < limit) sb.appendLine(ev.text)
        }
        return sb.toString().trimEnd()
    }

    /** 单引号转义，供 proot/droidspaces 的命令参数与 `su -c` 双重解析时安全传递。 */
    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * 以 root 执行一次性命令，返回 stdout（失败返回 null）。
     * 用独立线程等超时，避免 `su` 在等用户点授权时把调用方永久挂住。
     */
    private fun runSu(command: String, timeoutMs: Long): String? {
        return try {
            val p = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val thread = Thread {
                runCatching { p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }
            }
            thread.start()
            thread.join(timeoutMs + 1_000)
            if (p.isAlive) {
                p.destroyForcibly()
                null
            } else {
                p.inputStream.bufferedReader().readText()
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "su 执行失败: ${e.message}")
            null
        }
    }

    data class ProbeResult(
        val installed: Boolean,
        val kernelOk: Boolean,
        val version: String?,
        val missing: List<String>
    )

    data class ContainerEntry(
        val name: String,
        val rootfsPath: String,
        val hostname: String,
        val running: Boolean,
        val osName: String,
        val pid: Int
    )

    /** 单次同步调用收集输出的上限，与 CommandEngine 的实现保持一致。 */
    private val UNBOUNDED_CHARS = 1_000_000
    private val BOUNDED_CHARS = 200_000
}
