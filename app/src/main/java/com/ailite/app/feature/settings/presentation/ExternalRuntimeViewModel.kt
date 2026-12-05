package com.ailite.app.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ailite.app.feature.agent.domain.container.ChrootEngine
import com.ailite.app.feature.agent.domain.container.DroidspacesEngine
import com.ailite.app.feature.settings.data.repository.ExternalRuntimeSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「外部容器」设置页的状态持有者。
 *
 * 检测全部**按需触发**，不在页面进入时自动跑：
 * `droidspaces check` 与 `su -c id` 都会弹 root 授权框，自动探测会让用户每次进设置都被打扰。
 */
@HiltViewModel
class ExternalRuntimeViewModel @Inject constructor(
    private val settings: ExternalRuntimeSettingsRepository,
    private val droidspacesEngine: DroidspacesEngine,
    private val chrootEngine: ChrootEngine
) : ViewModel() {

    // ── Droidspaces ──────────────────────────────────────────────────────

    val droidspacesEnabled: StateFlow<Boolean> = settings.droidspacesEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val droidspacesContainer: StateFlow<String> = settings.droidspacesContainerFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val _droidspacesProbe = MutableStateFlow<DroidspacesEngine.ProbeResult?>(null)
    val droidspacesProbe: StateFlow<DroidspacesEngine.ProbeResult?> = _droidspacesProbe.asStateFlow()

    private val _containers = MutableStateFlow<List<DroidspacesEngine.ContainerEntry>>(emptyList())
    val containers: StateFlow<List<DroidspacesEngine.ContainerEntry>> = _containers.asStateFlow()

    private val _probing = MutableStateFlow(false)
    val probing: StateFlow<Boolean> = _probing.asStateFlow()

    fun setDroidspacesEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setDroidspacesEnabled(enabled) }
    }

    fun setContainer(name: String) {
        viewModelScope.launch { settings.setDroidspacesContainer(name) }
    }

    /** 探测二进制 + 内核能力 + 容器列表。会触发一次 root 授权。 */
    fun probeDroidspaces() {
        if (_probing.value) return
        viewModelScope.launch {
            _probing.value = true
            val probe = withContext(Dispatchers.IO) { droidspacesEngine.probeKernel() }
            val list = withContext(Dispatchers.IO) { droidspacesEngine.listContainers() }
            _droidspacesProbe.value = probe
            _containers.value = list
            // 只有一个容器且尚未选择时自动选中，省一次点击
            if (list.size == 1 && settings.droidspacesContainer().isBlank()) {
                settings.setDroidspacesContainer(list.first().name)
            }
            _probing.value = false
        }
    }

    // ── chroot ──────────────────────────────────────────────────────────

    val chrootEnabled: StateFlow<Boolean> = settings.chrootEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val chrootRootfs: StateFlow<String> = settings.chrootRootfsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val _chrootProbe = MutableStateFlow<ChrootEngine.RootProbe?>(null)
    val chrootProbe: StateFlow<ChrootEngine.RootProbe?> = _chrootProbe.asStateFlow()

    fun setChrootEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setChrootEnabled(enabled) }
    }

    fun setChrootRootfs(path: String) {
        viewModelScope.launch { settings.setChrootRootfs(path) }
    }

    /** 探测 root 与 rootfs 就绪情况。root 探测会触发一次 su 授权。 */
    fun probeChroot() {
        if (_probing.value) return
        viewModelScope.launch {
            _probing.value = true
            val probe = withContext(Dispatchers.IO) { chrootEngine.probeRoot() }
            _chrootProbe.value = probe
            _probing.value = false
        }
    }
}
