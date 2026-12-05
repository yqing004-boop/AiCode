#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""修复 runCommandStream 的阻塞读无法被超时中断。

症状：切到 Droidspaces 后端后，会话永久转圈；切回 PRoot 立刻恢复。

根因：withTimeout { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { emit(it) } } }
里 useLines 是**阻塞 IO**，协程取消对它无效——readLine() 卡住时 withTimeout 拿不回控制权，
emit 永不返回，flow 收集者（会话初始化）原地死等。

修法：改 channelFlow + 独立协程 trySend。读线程可以继续阻塞，但主协程用
withTimeoutOrNull(reader.join()) 等它，超时就 destroyForcibly 并取消。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAILS = []

DS = "app/src/main/java/com/ailite/app/feature/agent/domain/container/DroidspacesEngine.kt"
CH = "app/src/main/java/com/ailite/app/feature/agent/domain/container/ChrootEngine.kt"


def replace_method(text: str, decl: str, new_body: str) -> str:
    start = text.find(decl)
    if start < 0:
        raise RuntimeError(f"method not found: {decl}")
    brace = text.find("{", start)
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


DS_METHOD = '''    override fun runCommandStream(
        command: String,
        projectPath: String?,
        timeoutMs: Long
    ): Flow<CommandEvent> = channelFlow {
        val container = settings.droidspacesContainer()
        if (container.isBlank()) {
            send(CommandEvent.Line("未选择 Droidspaces 容器：需要先在 设置 → 外部容器 里选择"))
            send(CommandEvent.Exit(1))
            return@channelFlow
        }
        if (!isBinaryPresent()) {
            send(CommandEvent.Line("未检测到 Droidspaces：$BIN 不存在"))
            send(CommandEvent.Exit(1))
            return@channelFlow
        }

        val full = buildCommand(command, projectPath)
        val argv = listOf("su", "-c", "$BIN -n ${shellQuote(container)} run ${shellQuote(full)}")
        FileLogger.d(TAG, "执行: su -c \\"$BIN -n $container run <cmd>\\"")

        val process = try {
            ProcessBuilder(argv)
                .redirectErrorStream(true)
                .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .start()
        } catch (e: Exception) {
            FileLogger.e(TAG, "启动 droidspaces 失败: ${e.message}", e)
            send(CommandEvent.Line("启动失败：${e.message}"))
            send(CommandEvent.Exit(null))
            return@channelFlow
        }

        // 阻塞读放独立协程：channelFlow + trySend 才能在超时后真正中断读线程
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
'''

CH_METHOD = '''    override fun runCommandStream(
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
'''


def add_imports(text: str) -> str:
    if "import kotlinx.coroutines.channelFlow" not in text:
        text = text.replace(
            "import kotlinx.coroutines.Dispatchers",
            "import kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.channelFlow",
            1,
        )
    if "import kotlinx.coroutines.withTimeoutOrNull" not in text:
        text = text.replace(
            "import kotlinx.coroutines.withTimeout",
            "import kotlinx.coroutines.withTimeout\nimport kotlinx.coroutines.withTimeoutOrNull",
            1,
        )
    return text


for rel, method in ((DS, DS_METHOD), (CH, CH_METHOD)):
    f = ROOT / rel
    text = f.read_text(encoding="utf-8")
    if "channelFlow {" in text:
        print(f"skip: {rel}")
        continue
    try:
        text = add_imports(text)
        text = replace_method(text, "override fun runCommandStream(", method)
        f.write_text(text, encoding="utf-8")
        print(f"patched: {rel}")
    except Exception as e:
        FAILS.append(f"{rel}: {e}")
        print(f"FAIL {rel}: {e}")

if FAILS:
    print("\n=== FAILED ===")
    for x in FAILS:
        print(" -", x)
    sys.exit(1)
print("\nSTREAM FIX DONE")
