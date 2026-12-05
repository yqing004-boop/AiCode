#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 Droidspaces / chroot 两个后端接进 ExecutionBackendRegistry。

幂等：以 BUILTIN_DROIDSPACES_ID 是否已出现判定。跑完即可删除本脚本。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REL = "app/src/main/java/com/ailite/app/feature/agent/domain/container/ExecutionBackendRegistry.kt"
FAILS = []


def patch(anchor: str, replacement: str, marker: str) -> None:
    f = ROOT / REL
    text = f.read_text(encoding="utf-8")
    if marker in text:
        print(f"skip (already patched): {marker[:40]}")
        return
    if anchor not in text:
        FAILS.append(f"anchor not found: {anchor[:60]}")
        print(f"FAIL anchor: {anchor[:60]}")
        return
    if text.count(anchor) != 1:
        FAILS.append(f"anchor {text.count(anchor)}x: {anchor[:60]}")
        print(f"FAIL non-unique ({text.count(anchor)}x): {anchor[:60]}")
        return
    f.write_text(text.replace(anchor, replacement, 1), encoding="utf-8")
    print("patched: " + marker[:40])


# 1) 注入两个后端
patch(
    """class ExecutionBackendRegistry @Inject constructor(
    private val localProotBackend: BuiltinLocalProotBackend,
    private val remoteSshBackend: BuiltinRemoteSshBackend,
    internal val browserWorkspaceState: BrowserWorkspaceState = BrowserWorkspaceState()
) {""",
    """class ExecutionBackendRegistry @Inject constructor(
    private val localProotBackend: BuiltinLocalProotBackend,
    private val remoteSshBackend: BuiltinRemoteSshBackend,
    private val droidspacesBackend: DroidspacesBackend,
    private val chrootBackend: ChrootBackend,
    internal val browserWorkspaceState: BrowserWorkspaceState = BrowserWorkspaceState()
) {""",
    "private val droidspacesBackend: DroidspacesBackend",
)

# 2) 初始注册表加两项
patch(
    """    private val registered = LinkedHashMap<String, ExecutionBackend>().apply {
        put(localProotBackend.id, localProotBackend)
        put(remoteSshBackend.id, remoteSshBackend)
    }""",
    """    private val registered = LinkedHashMap<String, ExecutionBackend>().apply {
        put(localProotBackend.id, localProotBackend)
        put(remoteSshBackend.id, remoteSshBackend)
        put(droidspacesBackend.id, droidspacesBackend)
        put(chrootBackend.id, chrootBackend)
    }""",
    "put(droidspacesBackend.id, droidspacesBackend)",
)

# 3) updateBuiltinInstance 支持新后端
patch(
    """        val base = when (backendId) {
            BUILTIN_LOCAL_PROOT_ID -> localProotBackend
            BUILTIN_REMOTE_SSH_ID -> remoteSshBackend
            else -> return@synchronized
        }""",
    """        val base = when (backendId) {
            BUILTIN_LOCAL_PROOT_ID -> localProotBackend
            BUILTIN_REMOTE_SSH_ID -> remoteSshBackend
            BUILTIN_DROIDSPACES_ID -> droidspacesBackend
            BUILTIN_CHROOT_ID -> chrootBackend
            else -> return@synchronized
        }""",
    "BUILTIN_DROIDSPACES_ID -> droidspacesBackend",
)

# 4) register 的内置保护放行新后端
patch(
    """        if (backend.id in BUILTIN_IDS &&
            backend !== localProotBackend &&
            backend !== remoteSshBackend
        ) {""",
    """        if (backend.id in BUILTIN_IDS &&
            backend !== localProotBackend &&
            backend !== remoteSshBackend &&
            backend !== droidspacesBackend &&
            backend !== chrootBackend
        ) {""",
    "backend !== droidspacesBackend &&",
)

# 5) 常量
patch(
    """        const val BUILTIN_LOCAL_PROOT_ID = "builtin:local-proot"
        const val BUILTIN_REMOTE_SSH_ID = "builtin:remote-ssh"
        private val BUILTIN_IDS = setOf(BUILTIN_LOCAL_PROOT_ID, BUILTIN_REMOTE_SSH_ID)""",
    """        const val BUILTIN_LOCAL_PROOT_ID = "builtin:local-proot"
        const val BUILTIN_REMOTE_SSH_ID = "builtin:remote-ssh"

        /** Droidspaces 真内核容器（外部运行时，需用户安装其 APK + root）。 */
        const val BUILTIN_DROIDSPACES_ID = "builtin:droidspaces"

        /** chroot 真根容器（root + unshare/mount，本应用自行拼装）。 */
        const val BUILTIN_CHROOT_ID = "builtin:chroot"

        private val BUILTIN_IDS = setOf(
            BUILTIN_LOCAL_PROOT_ID,
            BUILTIN_REMOTE_SSH_ID,
            BUILTIN_DROIDSPACES_ID,
            BUILTIN_CHROOT_ID
        )""",
    'const val BUILTIN_DROIDSPACES_ID = "builtin:droidspaces"',
)

if FAILS:
    print("\n=== FAILED ===")
    for f in FAILS:
        print(" -", f)
    sys.exit(1)
print("\nREGISTRY PATCH DONE")
