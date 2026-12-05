package com.ailite.app.feature.settings.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ailite.app.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.externalRuntimeDataStore by preferencesDataStore(
    name = "external_runtime_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 外部容器运行时的持久化配置。
 *
 * 两个后端各自独立：
 * - **Droidspaces**：真内核级容器（namespace + pivot_root + 独立 init），由用户安装的
 *   Droidspaces APK 提供二进制，本应用只做执行代理。需要 root。
 * - **chroot**：真根、共享内核，由本应用自行用 unshare + mount --bind + chroot 拼装。
 *   需要 root，只要求 CAP_SYS_CHROOT 与 CAP_SYS_ADMIN。
 *
 * 两者都只是 ExecutionBackend 的候选，是否启用由用户在设置里决定，默认关闭、默认走 PRoot。
 */
@Singleton
class ExternalRuntimeSettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val DROIDSPACES_ENABLED = booleanPreferencesKey("droidspaces_enabled")
        val DROIDSPACES_CONTAINER = stringPreferencesKey("droidspaces_container")
        val CHROOT_ENABLED = booleanPreferencesKey("chroot_enabled")
        val CHROOT_ROOTFS = stringPreferencesKey("chroot_rootfs")
        val CHROOT_WORKSPACE = stringPreferencesKey("chroot_workspace_path")
    }

    // ── Droidspaces ──────────────────────────────────────────────────────

    val droidspacesEnabledFlow: Flow<Boolean> =
        context.externalRuntimeDataStore.data.map { it[DROIDSPACES_ENABLED] ?: false }

    /** 用户在 Droidspaces 里选中的容器名；空表示未选择。 */
    val droidspacesContainerFlow: Flow<String> =
        context.externalRuntimeDataStore.data.map { it[DROIDSPACES_CONTAINER] ?: "" }

    suspend fun setDroidspacesEnabled(enabled: Boolean) {
        context.externalRuntimeDataStore.edit { it[DROIDSPACES_ENABLED] = enabled }
    }

    suspend fun setDroidspacesContainer(name: String) {
        context.externalRuntimeDataStore.edit { it[DROIDSPACES_CONTAINER] = name }
    }

    suspend fun isDroidspacesEnabled(): Boolean = droidspacesEnabledFlow.first()

    suspend fun droidspacesContainer(): String = droidspacesContainerFlow.first()

    // ── chroot ──────────────────────────────────────────────────────────

    val chrootEnabledFlow: Flow<Boolean> =
        context.externalRuntimeDataStore.data.map { it[CHROOT_ENABLED] ?: false }

    /** chroot 使用的 rootfs 目录（已解压的发行版根）。 */
    val chrootRootfsFlow: Flow<String> =
        context.externalRuntimeDataStore.data.map { it[CHROOT_ROOTFS] ?: "" }

    /** 工作区在 chroot 内的挂载点，默认 /root/workspace。 */
    val chrootWorkspaceFlow: Flow<String> =
        context.externalRuntimeDataStore.data.map { it[CHROOT_WORKSPACE] ?: "/root/workspace" }

    suspend fun setChrootEnabled(enabled: Boolean) {
        context.externalRuntimeDataStore.edit { it[CHROOT_ENABLED] = enabled }
    }

    suspend fun setChrootRootfs(path: String) {
        context.externalRuntimeDataStore.edit { it[CHROOT_ROOTFS] = path }
    }

    suspend fun setChrootWorkspace(path: String) {
        context.externalRuntimeDataStore.edit { it[CHROOT_WORKSPACE] = path }
    }

    suspend fun isChrootEnabled(): Boolean = chrootEnabledFlow.first()

    suspend fun chrootRootfs(): String = chrootRootfsFlow.first()

    suspend fun chrootWorkspace(): String = chrootWorkspaceFlow.first()
}
