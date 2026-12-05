#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""修复 DroidspacesEngine / ChrootEngine 在同步方法里 runBlocking 读 DataStore 导致的 UI 卡死。

症状：切到 Droidspaces 后端后，新会话一直转圈。
根因：isProvisioned() / isContainerInstalled() 是接口声明的**同步**方法，实现里用
runBlocking 读 DataStore；DataStore 首次读取要在 IO 线程完成初始化，而调用方在 UI 线程，
两边互等 → 永久阻塞。

修法：容器名 / rootfs 路径改为内存缓存，由 IO 协程收集 Flow 更新；同步方法只读缓存。
跑完即可删除本脚本。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAILS = []


def patch(rel: str, anchor: str, replacement: str, marker: str) -> None:
    f = ROOT / rel
    text = f.read_text(encoding="utf-8")
    if marker in text:
        print(f"skip: {marker[:40]}")
        return
    if anchor not in text:
        FAILS.append(f"{rel}: anchor not found")
        print(f"FAIL anchor in {rel}: {anchor[:60]}")
        return
    if text.count(anchor) != 1:
        FAILS.append(f"{rel}: anchor {text.count(anchor)}x")
        print(f"FAIL non-unique: {anchor[:60]}")
        return
    f.write_text(text.replace(anchor, replacement, 1), encoding="utf-8")
    print(f"patched: {rel}")

DS = "app/src/main/java/com/ailite/app/feature/agent/domain/container/DroidspacesEngine.kt"
CH = "app/src/main/java/com/ailite/app/feature/agent/domain/container/ChrootEngine.kt"

# ── DroidspacesEngine：加缓存字段 ─────────────────────────────────────────
patch(
    DS,
    """    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
    override val initProgress: StateFlow<ContainerInitState> = _initProgress.asStateFlow()""",
    """    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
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
    }""",
    "cachedContainer",
)

patch(
    DS,
    """    override fun isProvisioned(): Boolean = isBinaryPresent() && runCatching {
        kotlinx.coroutines.runBlocking { settings.droidspacesContainer() }.isNotBlank()
    }.getOrDefault(false)""",
    """    override fun isProvisioned(): Boolean = isBinaryPresent() && cachedContainer.isNotBlank()""",
    "cachedContainer.isNotBlank()",
)

# ── ChrootEngine：加缓存字段 ─────────────────────────────────────────────
patch(
    CH,
    """    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
    override val initProgress: StateFlow<ContainerInitState> = _initProgress.asStateFlow()""",
    """    private val _initProgress = MutableStateFlow<ContainerInitState>(ContainerInitState.Idle)
    override val initProgress: StateFlow<ContainerInitState> = _initProgress.asStateFlow()

    /** rootfs 路径的内存缓存，理由同 [DroidspacesEngine.cachedContainer]：同步方法不可 runBlocking。 */
    @Volatile
    private var cachedRootfs: String = ""

    init {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            settings.chrootRootfsFlow.collect { cachedRootfs = it }
        }
    }""",
    "cachedRootfs",
)

patch(
    CH,
    """    override fun isContainerInstalled(): Boolean =
        runCatching { kotlinx.coroutines.runBlocking { settings.chrootRootfs() } }
            .getOrNull()?.let { isRootfsReady(it) } ?: false""",
    """    override fun isContainerInstalled(): Boolean = isRootfsReady(cachedRootfs)""",
    "isRootfsReady(cachedRootfs)",
)

if FAILS:
    print("\n=== FAILED ===")
    for f in FAILS:
        print(" -", f)
    sys.exit(1)
print("\nHOTFIX DONE")
