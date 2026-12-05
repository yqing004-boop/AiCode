#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把「外部容器」设置页接进 SettingsScreen（枚举 + 入口按钮 + 内容分支 + 文案）。

幂等：以 settings_external_runtimes 是否已出现判定。跑完即可删除本脚本。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAILS = []


def patch(rel: str, anchor: str, replacement: str, marker: str) -> None:
    f = ROOT / rel
    text = f.read_text(encoding="utf-8")
    if marker in text:
        print(f"skip: {marker[:44]}")
        return
    if anchor not in text:
        FAILS.append(f"{rel}: anchor not found: {anchor[:60]}")
        print(f"FAIL anchor: {anchor[:60]}")
        return
    if text.count(anchor) != 1:
        FAILS.append(f"{rel}: anchor {text.count(anchor)}x")
        print(f"FAIL non-unique ({text.count(anchor)}x): {anchor[:60]}")
        return
    f.write_text(text.replace(anchor, replacement, 1), encoding="utf-8")
    print("patched: " + marker[:44])


SCREEN = "app/src/main/java/com/ailite/app/feature/settings/presentation/component/SettingsScreen.kt"

# 1) 枚举加一项
patch(
    SCREEN,
    """    Container(R.string.settings_container),
    ContainerDownloads(R.string.container_download_image),""",
    """    Container(R.string.settings_container),
    ContainerDownloads(R.string.container_download_image),
    ExternalRuntimes(R.string.settings_external_runtimes),""",
    "ExternalRuntimes(R.string.settings_external_runtimes)",
)

# 2) 顶部动作栏加跳转按钮
patch(
    SCREEN,
    """                        SettingsSection.Container -> {
                            IconButton(onClick = { showContainerAnnouncement = true }) {""",
    """                        SettingsSection.Container -> {
                            IconButton(onClick = { section = SettingsSection.ExternalRuntimes }) {
                                Icon(
                                    FeatherIcons.Cpu,
                                    contentDescription = stringResource(R.string.settings_external_runtimes),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            IconButton(onClick = { showContainerAnnouncement = true }) {""",
    "section = SettingsSection.ExternalRuntimes",
)

# 3) 内容渲染分支
patch(
    SCREEN,
    """                SettingsSection.Container -> ContainerSection(""",
    """                SettingsSection.ExternalRuntimes -> {
                    val externalRuntimeVm: com.ailite.app.feature.settings.presentation.ExternalRuntimeViewModel =
                        androidx.hilt.navigation.compose.hiltViewModel()
                    ExternalRuntimeSection(externalRuntimeVm)
                }
                SettingsSection.Container -> ContainerSection(""",
    "ExternalRuntimeSection(externalRuntimeVm)",
)

# 4) 中英文案
patch(
    "app/src/main/res/values/strings.xml",
    """    <string name="settings_container">容器与镜像</string>""",
    """    <string name="settings_container">容器与镜像</string>
    <string name="settings_external_runtimes">外部容器</string>""",
    "settings_external_runtimes",
)

patch(
    "app/src/main/res/values-en/strings.xml",
    """    <string name="settings_container">Container &amp; Images</string>""",
    """    <string name="settings_container">Container &amp; Images</string>
    <string name="settings_external_runtimes">External runtimes</string>""",
    "settings_external_runtimes",
)

if FAILS:
    print("\n=== FAILED ===")
    for f in FAILS:
        print(" -", f)
    sys.exit(1)
print("\nUI WIRING DONE")
