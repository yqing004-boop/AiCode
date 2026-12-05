package com.ailite.app.feature.agent.domain.container

import com.ailite.app.feature.workspace.domain.FileAccessProvider
import com.ailite.app.feature.workspace.domain.LocalFileAccess
import dagger.Lazy
import java.math.BigInteger
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * chroot 执行后端（`id = "builtin:chroot"`）。
 *
 * 定位是「有 root、但内核缺 namespace 支持」时的中间档：
 * 比 PRoot 快（无 syscall 翻译），比 Droidspaces 门槛低（不要求内核 config、不要求装第三方 App）。
 *
 * 文件访问复用 [LocalFileAccess]：chroot 把宿主项目目录 bind 到容器内 `/root/workspace`，
 * 两边是同一份物理文件。
 */
@Singleton
class ChrootBackend @Inject constructor(
    private val chrootEngine: ChrootEngine,
    private val localFileAccess: Lazy<LocalFileAccess>
) : ExecutionBackend {

    constructor(engine: ChrootEngine, fileAccess: LocalFileAccess) : this(engine, Lazy { fileAccess })

    override val id: String = ExecutionBackendRegistry.BUILTIN_CHROOT_ID
    override val displayName: String = "chroot（真根，共享内核）"

    override val capabilities: BackendCapabilities = CAPABILITIES

    override fun environmentDescription(): String =
        "$displayName：内核级换根，无 syscall 翻译，需要 root"

    override fun environmentCacheKey(): String =
        "chroot:${runCatching { chrootEngine.isContainerInstalled() }.getOrDefault(false)}"

    override fun workspaceRootDisplay(workspacePath: String): String =
        if (workspacePath.isNotBlank()) "/root/workspace" else ""

    override fun projectConfigKey(workspacePath: String): String = hashProjectKey(workspacePath)

    override val commandEngine: CommandEngine
        get() = chrootEngine

    override val fileAccess: FileAccessProvider
        get() = localFileAccess.get()

    override val terminalSessionProvider = null

    private fun hashProjectKey(workspacePath: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("chroot\u0000$workspacePath".toByteArray())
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
