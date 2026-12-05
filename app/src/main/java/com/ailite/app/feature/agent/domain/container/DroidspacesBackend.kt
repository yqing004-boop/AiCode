package com.ailite.app.feature.agent.domain.container

import com.ailite.app.feature.workspace.domain.FileAccessProvider
import com.ailite.app.feature.workspace.domain.LocalFileAccess
import dagger.Lazy
import java.math.BigInteger
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Droidspaces 执行后端（`id = "builtin:droidspaces"`）。
 *
 * 文件访问直接复用 [LocalFileAccess]：Droidspaces 容器把宿主的项目目录 bind 到容器内
 * `/root/workspace`，两边看到的是同一份物理文件，不需要额外的 SFTP/桥接层。
 *
 * 终端会话暂不提供（[capabilities].terminal = false）：`enter` 需要真实 PTY，
 * 而当前终端页只能为 App 自身 uid 起进程，root 会话留到后续迭代。
 */
@Singleton
class DroidspacesBackend @Inject constructor(
    private val droidspacesEngine: DroidspacesEngine,
    private val localFileAccess: Lazy<LocalFileAccess>
) : ExecutionBackend {

    constructor(engine: DroidspacesEngine, fileAccess: LocalFileAccess) : this(engine, Lazy { fileAccess })

    override val id: String = ExecutionBackendRegistry.BUILTIN_DROIDSPACES_ID
    override val displayName: String = "Droidspaces（真内核容器）"

    override val capabilities: BackendCapabilities = CAPABILITIES

    override fun environmentDescription(): String =
        "$displayName：namespace 隔离 + 独立 init，命令通过 droidspaces CLI 在容器内执行"

    override fun environmentCacheKey(): String =
        "droidspaces:${runCatching { droidspacesEngine.isBinaryPresent() }.getOrDefault(false)}"

    override fun workspaceRootDisplay(workspacePath: String): String =
        if (workspacePath.isNotBlank()) "/root/workspace" else ""

    override fun projectConfigKey(workspacePath: String): String = hashProjectKey(workspacePath)

    override val commandEngine: CommandEngine
        get() = droidspacesEngine

    override val fileAccess: FileAccessProvider
        get() = localFileAccess.get()

    override val terminalSessionProvider = null

    private fun hashProjectKey(workspacePath: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("droidspaces\u0000$workspacePath".toByteArray())
        return BigInteger(1, digest).toString(16).padStart(64, '0').take(16)
    }

    companion object {
        val CAPABILITIES = BackendCapabilities(
            filesystem = true,
            command = true,
            terminal = false,
            fileWatch = true,
            portForward = false,
            isRemoteEnvironment = false,
            workspaceDiscovery = WorkspaceDiscoveryMode.SCAN,
            projectConfigLocation = ProjectConfigLocation.WORKSPACE_DIR
        )
    }
}
