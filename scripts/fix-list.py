#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""修复 listContainers 读不到容器：/data/local 对应用进程不可读，必须借 su。

原实现用 File("/data/local/Droidspaces/Containers").listFiles()，返回 null（权限不足），
导致设置页容器列表永远为空，用户选不了容器，命令执行时报「未选择 Droidspaces 容器」。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REL = "app/src/main/java/com/ailite/app/feature/agent/domain/container/DroidspacesEngine.kt"

NEW_METHOD = '''    /** 列出所有已安装容器（含已停止）。 */
    fun listContainers(): List<ContainerEntry> {
        // /data/local 对应用进程不可读，必须借 root 读 container.config；
        // 直接用 File.listFiles() 会拿到 null，表现为容器列表永远为空。
        val script = "for f in /data/local/Droidspaces/Containers/*/container.config; do " +
            "[ -f \\"\\$f\\" ] || continue; echo \\"@@FILE:\\$f\\"; cat \\"\\$f\\"; done"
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
        val running = Regex("\\\\{[^{}]*\\"name\\"\\\\s*:\\\\s*\\"([^\\"]+)\\"[^{}]*\\\\}")
            .findAll(runningJson)
            .mapNotNull { m ->
                val block = m.value
                val name = m.groupValues[1]
                val pid = Regex("\\"pid\\"\\\\s*:\\\\s*(\\\\d+)").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val os = Regex("\\"os\\"\\\\s*:\\\\s*\\"([^\\"]*)\\"").find(block)?.groupValues?.get(1).orEmpty()
                name to (pid to os)
            }
            .toMap()

        return onDisk.map { e ->
            val r = running[e.name]
            if (r != null) e.copy(running = true, pid = r.first, osName = r.second) else e
        }.sortedBy { it.name }
    }
'''


def replace_method(text: str, decl: str, new_body: str) -> str:
    """从 decl 起做括号配对，替换整个方法。"""
    start = text.find(decl)
    if start < 0:
        raise RuntimeError(f"method not found: {decl}")
    brace = text.find("{", start)
    if brace < 0:
        raise RuntimeError("no opening brace")
    depth = 0
    i = brace
    while i < len(text):
        c = text[i]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return text[:start] + new_body + text[i + 1:]
        i += 1
    raise RuntimeError("unbalanced braces")


def main() -> int:
    f = ROOT / REL
    text = f.read_text(encoding="utf-8")
    if "for f in /data/local/Droidspaces/Containers/*/container.config" in text:
        print("skip: already patched")
        return 0
    new_text = replace_method(text, "fun listContainers(): List<ContainerEntry>", NEW_METHOD)
    f.write_text(new_text, encoding="utf-8")
    print("patched listContainers")
    print("LIST FIX DONE")
    return 0


if __name__ == "__main__":
    sys.exit(main())