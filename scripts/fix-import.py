#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""补上缺失的 `import kotlinx.coroutines.launch`。

上一版 init 块用了 CoroutineScope(...).launch，但 launch 是扩展函数必须显式 import，
编译器报 "Unresolved reference: launch" → CompilationErrorException。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAILS = []

FILES = [
    "app/src/main/java/com/ailite/app/feature/agent/domain/container/DroidspacesEngine.kt",
    "app/src/main/java/com/ailite/app/feature/agent/domain/container/ChrootEngine.kt",
]

for rel in FILES:
    f = ROOT / rel
    text = f.read_text(encoding="utf-8")
    if "import kotlinx.coroutines.launch" in text:
        print(f"skip: {rel}")
        continue
    anchor = "import kotlinx.coroutines.withTimeout"
    if anchor not in text:
        FAILS.append(f"{rel}: anchor not found")
        print(f"FAIL anchor: {rel}")
        continue
    text = text.replace(anchor, anchor + "\nimport kotlinx.coroutines.launch", 1)
    f.write_text(text, encoding="utf-8")
    print(f"patched: {rel}")

if FAILS:
    print("\n=== FAILED ===")
    for x in FAILS:
        print(" -", x)
    sys.exit(1)
print("\nIMPORT FIX DONE")