#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""修正 channelFlow 的 import 包路径。

channelFlow 定义在 kotlinx.coroutines.flow 包，不是 kotlinx.coroutines。
写错导致 Unresolved reference 'channelFlow'，进而 send/trySend/withTimeoutOrNull
全部连锁报错（lambda 的 receiver 类型无法推断）。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = [
    "app/src/main/java/com/ailite/app/feature/agent/domain/container/DroidspacesEngine.kt",
    "app/src/main/java/com/ailite/app/feature/agent/domain/container/ChrootEngine.kt",
]
WRONG = "import kotlinx.coroutines.channelFlow"
RIGHT = "import kotlinx.coroutines.flow.channelFlow"

fail = False
for rel in FILES:
    f = ROOT / rel
    text = f.read_text(encoding="utf-8")
    if RIGHT in text:
        print(f"skip: {rel}")
        continue
    if WRONG not in text:
        print(f"FAIL anchor missing: {rel}")
        fail = True
        continue
    f.write_text(text.replace(WRONG, RIGHT, 1), encoding="utf-8")
    print(f"patched: {rel}")

sys.exit(1 if fail else 0)
