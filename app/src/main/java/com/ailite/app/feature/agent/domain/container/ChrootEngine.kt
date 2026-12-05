package com.ailite.app.feature.agent.domain.container

import android.content.Context
import android.util.Base64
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
 * chroot 容器执行引擎（真根、共享内核）。
 *
 * 与 Droidspaces 的差别：
 * - Droidspaces 是**别人的容器运行时**，本应用只调 CLI；这里由本应用**自己拼装容器**；
 * - 只用 `unshare -m` + `mount --bind` + `chroot`，不依赖内核 namespace 之外的任何能力；
 * - 因此它是「有 root 但内核缺 namespace 支持」时的中间档。
 *
 * 关键实现细节：
 * - 所有 mount 都在 `unshare -m` 的私有 namespace 内完成，进程退出自动清理，不污染宿主；
 * - Android 的 linker 在 `/system`，不 bind 进去容器内任何程序都起不来；
 * - `/apex` 在 Android 10+ 必需，`libc.so` 由它提供；
 * - 命令通过 base64 写入 rootfs 内的临时脚本再 chroot 执行，避免多层引号转义。
 */
@Singleton
class ChrootEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: ExternalRuntimeSettingsRepository
) : CommandEngine {

    private companion object {
        const val TAG = "ChrootEngine"
        const val CONTAINER_WORKSPACE = "/root/workspace"
        const val KILL_GRACE_MS = 300L
        const val PROBE_TIMEOUT_MS = 6_000L
        const val RUNNER_NAME = "ailite_chroot_runner.sh"
    }

    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
    override val initProgress: StateFlow<ContainerInitState> = _initProgress.asStateFlow()

    /** rootfs 路径的内存缓存，理由同 [DroidspacesEngine.cachedContainer]：同步方法不可 runBlocking。 */
    @Volatile
    private var cachedRootfs: String = ""

    init {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            settings.chrootRootfsFlow.collect { cachedRootfs = it }
        }
    }

    /** 运行器脚本：由本应用写入私有目录，root 通过 su 执行。 */
    private val runnerScript: File
        get() = File(context.filesDir, RUNNER_NAME).apply { if (!exists()) writeRunner() }

    private fun writeRunner() {
        val script = """
            #!/system/bin/sh
            # Ai Lite chroot 运行器（由应用生成，勿手改）
            # 参数：$1=rootfs  $2=宿主工作区（可为空）  $3=base64 编码的容器内命令
            ROOTFS="${'$'}1"
            WORKSPACE="${'$'}2"
            CMD_B64="${'$'}3"

            if [ -z "${'$'}ROOTFS" ] || [ ! -d "${'$'}ROOTFS" ]; then
              echo "chroot: rootfs 不存在：${'$'}ROOTFS" >&2
              exit 126
            fi

            # Android 运行时依赖：缺一个容器内程序就起不来
            mount --bind /system "${'$'}ROOTFS/system" 2>/dev/null
            mount --bind /apex   "${'$'}ROOTFS/apex"   2>/dev/null
            mount --bind /vendor "${'$'}ROOTFS/vendor" 2>/dev/null
            mount -t proc proc   "${'$'}ROOTFS/proc"   2>/dev/null
            mount --bind /dev    "${'$'}ROOTFS/dev"    2>/dev/null
            mount --bind /sys    "${'$'}ROOTFS/sys"    2>/dev/null

            if [ -n "${'$'}WORKSPACE" ] && [ -d "${'$'}WORKSPACE" ]; then
              mkdir -p "${'$'}ROOTFS$CONTAINER_WORKSPACE" 2>/dev/null
              mount --bind "${'$'}WORKSPACE" "${'$'}ROOTFS$CONTAINER_WORKSPACE" 2>/dev/null
            fi

            # 命令落盘再执行，绕开 chroot + su + sh 三层引号
            TMP="${'$'}ROOTFS/.ailite_cmd.sh"
            echo "${'$'}CMD_B64" | base64 -d > "${'$'}TMP" 2>/dev/null
            chmod 755 "${'$'}TMP" 2>/dev/null
            chroot "${'$'}ROOTFS" /bin/sh /.ailite_cmd.sh
            RC=${'$'}?
            rm -f "${'$'}TMP" 2>/dev/null
            exit ${'$'}RC
        """.trimIndent()
        runCatching { runnerScript.writeText(script) }
    }

    // ── 探测 ────────────────────────────────────────────────────────────

    /** rootfs 是否就绪（目录存在且有 /bin/sh）。 */
    fun isRootfsReady(rootfs: String): Boolean =
        rootfs.isNotBlank() && File(rootfs, "bin/sh").exists()

    /**
     * root 与 mount 能力探测。
     * 只跑一次极轻的 su，避免每次命令都付一次权限检查开销。
     */
    fun probeRoot(): RootProbe {
        val out = runSu("id -u", PROBE_TIMEOUT_MS)
            ?: return RootProbe(rootAvailable = false, reason = "无法获取 root 权限")
        val uid = out.trim().toIntOrNull()
        return if (uid == 0) {
            RootProbe(rootAvailable = true, reason = null)
        } else {
            RootProbe(rootAvailable = false, reason = "su 返回 uid=$uid，不是 root")
        }
    }

    // ── CommandEngine ──────────────────────────────────────────────────

        override fun runCommandStream(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): Flow<CommandEvent> = channelFlow {
        val rootfs = settings.chrootRootfs()
        if (!isRootfsReady(rootfs)) {
            send(CommandEvent.Line("chroot rootfs 未就绪：请在 设置 → 外部容器 中指定已解压的发行版根目录"))
            send(CommandEvent.Exit(1))
            return@channelFlow
        }

        val script = runnerScript
        if (!script.exists()) writeRunner()

        val encoded = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val workspace = projectPath.orEmpty()
        val shellCmd = buildString {
            append("unshare -m /system/bin/sh ")
            append(shellQuote(script.absolutePath)).append(' ')
            append(shellQuote(rootfs)).append(' ')
            append(shellQuote(workspace)).append(' ')
            append(shellQuote(encoded))
        }

        val process = try {
            ProcessBuilder("su", "-c", shellCmd)
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .start()
        } catch (e: Exception) {
            FileLogger.e(TAG, "启动 chroot 失败: ${e.message}", e)
            send(CommandEvent.Line("启动失败：${e.message}"))
            send(CommandEvent.Exit(null))
            return@channelFlow
        }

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
    ): String = runCommandSyncWithExit(command, projectPath, timeoutMs).output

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
        return CommandResult(sb.toString().trimEnd(), code, sb.length >= BOUNDED_CHARS)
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
        if (!isRootfsReady(settings.chrootRootfs())) return null
        return runCommandSyncWithExit(command, projectPath, timeoutMs)
    }

    override fun isContainerInstalled(): Boolean = isRootfsReady(cachedRootfs)

    override fun isProvisioned(): Boolean = isContainerInstalled()

    override fun defaultShell(): String = "/bin/bash"

    override fun notReadyHint(): String? =
        if (isContainerInstalled()) null
        else "chroot rootfs 未就绪：需要指定已解压的发行版根目录（含 bin/sh）"

    override suspend fun ensureInstalled() {
        val rootfs = settings.chrootRootfs()
        _initProgress.value = if (isRootfsReady(rootfs)) {
            ContainerInitState.Ready
        } else {
            ContainerInitState.Failed("chroot rootfs 未就绪")
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun runSu(command: String, timeoutMs: Long): String? = try {
        val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val t = Thread { runCatching { p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) } }
        t.start()
        t.join(timeoutMs + 1_000)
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

    data class RootProbe(val rootAvailable: Boolean, val reason: String?)

    private val BOUNDED_CHARS = 200_000
}
