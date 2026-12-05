package com.ailite.app.feature.settings.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ailite.app.core.theme.Spacing
import com.ailite.app.core.ui.AppSwitch
import compose.icons.FeatherIcons
import compose.icons.feathericons.Box
import compose.icons.feathericons.Cpu
import com.ailite.app.feature.settings.presentation.ExternalRuntimeViewModel

/**
 * 「外部容器」设置页：两档可选的真内核运行时。
 *
 * 设计原则：
 * - **默认关闭**，不进任何自动流程；用户不主动开，一切照旧走 PRoot；
 * - **检测按需**，点「检测」才跑（会弹 root 授权框）；
 * - 状态用一句话说清「能用 / 为什么不能用」，不堆技术术语。
 */
@Composable
internal fun ExternalRuntimeSection(viewModel: ExternalRuntimeViewModel) {
    val dsEnabled by viewModel.droidspacesEnabled.collectAsStateWithLifecycle()
    val dsContainer by viewModel.droidspacesContainer.collectAsStateWithLifecycle()
    val dsProbe by viewModel.droidspacesProbe.collectAsStateWithLifecycle()
    val containers by viewModel.containers.collectAsStateWithLifecycle()
    val probing by viewModel.probing.collectAsStateWithLifecycle()

    val chEnabled by viewModel.chrootEnabled.collectAsStateWithLifecycle()
    val chRootfs by viewModel.chrootRootfs.collectAsStateWithLifecycle()
    val chProbe by viewModel.chrootProbe.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        SettingsGroupHeader(text = "外部容器")

        // ── Droidspaces ────────────────────────────────────────────────
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Box,
                title = "Droidspaces（真内核容器）",
                subtitle = "namespace 隔离 + 独立 init，需安装 Droidspaces APK 并授予 root",
                trailing = {
                    AppSwitch(checked = dsEnabled, onCheckedChange = { viewModel.setDroidspacesEnabled(it) })
                }
            )
            SettingsDivider()
            StatusRow(
                label = "状态",
                value = when {
                    probing -> "检测中…"
                    dsProbe == null -> "未检测"
                    !dsProbe!!.installed -> "未安装"
                    !dsProbe!!.kernelOk -> "内核缺能力"
                    dsProbe!!.version != null -> "就绪 · ${dsProbe!!.version}"
                    else -> "就绪"
                },
                ok = dsProbe?.let { it.installed && it.kernelOk }
            )
            if (dsProbe?.installed == true && dsProbe?.kernelOk != true) {
                SettingsDivider()
                HintRow("缺少：" + dsProbe!!.missing.take(6).joinToString("、"))
            }
            if (containers.isNotEmpty()) {
                SettingsDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
                ) {
                    Text(
                        text = "容器",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    containers.forEach { c ->
                        val selected = c.name == dsContainer
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.setContainer(c.name) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (selected) "● " else "○ ",
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = c.name,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                                    )
                                )
                                val detail = buildString {
                                    if (c.osName.isNotBlank()) append(c.osName)
                                    if (c.running) {
                                        if (isNotEmpty()) append(" · ")
                                        append("运行中")
                                    } else {
                                        if (isNotEmpty()) append(" · ")
                                        append("已停止")
                                    }
                                }
                                if (detail.isNotBlank()) {
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = { viewModel.probeDroidspaces() }, enabled = !probing) {
                    Text(if (probing) "检测中…" else "检测")
                }
            }
        }

        // ── chroot ─────────────────────────────────────────────────────
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Cpu,
                title = "chroot（真根，共享内核）",
                subtitle = "本应用自行拼装：unshare + bind + chroot，只需 root",
                trailing = {
                    AppSwitch(checked = chEnabled, onCheckedChange = { viewModel.setChrootEnabled(it) })
                }
            )
            SettingsDivider()
            StatusRow(
                label = "root",
                value = when {
                    chProbe == null -> "未检测"
                    chProbe!!.rootAvailable -> "可用"
                    else -> chProbe!!.reason ?: "不可用"
                },
                ok = chProbe?.rootAvailable
            )
            SettingsDivider()
            StatusRow(
                label = "rootfs",
                value = if (chRootfs.isBlank()) "未设置" else chRootfs,
                ok = chRootfs.isNotBlank()
            )
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = { viewModel.probeChroot() }, enabled = !probing) {
                    Text(if (probing) "检测中…" else "检测 root")
                }
            }
        }

        Text(
            text = "两档都默认关闭。Droidspaces 需先在外部应用中创建并启动容器，并把宿主项目目录 bind 到容器内 /root/workspace；" +
                "chroot 需指定一个已解压的发行版根目录。任一档不可用时，命令仍走 PRoot。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.md, top = Spacing.xs)
        )
    }
}

/** 一行「标签 + 值」，右侧用颜色点出可用性。 */
@Composable
private fun StatusRow(label: String, value: String, ok: Boolean?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = when (ok) {
                true -> MaterialTheme.colorScheme.primary
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

/** 灰色提示行。 */
@Composable
private fun HintRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = 10.dp)
    )
}
