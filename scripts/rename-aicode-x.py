#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""改名补丁：AiCode → AiCode X，包名 com.aicode → com.aicodex.app。

幂等：用正则 com\\.aicode(?!x) 匹配，已改过的 com.aicodex.app 不会被二次替换。
跑完即可删除本脚本。
"""
import os
import re
import shutil
import sys
from pathlib import Path

OLD_PKG = "com.aicode"
NEW_PKG = "com.aicodex.app"
OLD_APP = "AiCode"
NEW_APP = "AiCode X"

# 匹配 com.aicode，但排除已经改过的 com.aicodex
PKG_RE = re.compile(r"com\.aicode(?!x)")

SKIP_DIRS = {".git", "build", ".gradle", ".idea", "node_modules", ".kotlin"}
TEXT_EXTS = {
    ".kt", ".java", ".xml", ".kts", ".pro", ".aidl", ".json", ".txt", ".md",
    ".yml", ".yaml", ".properties", ".toml", ".sh", ".gradle", ".cfg", ".ini",
}

ROOT = Path(__file__).resolve().parent.parent


def replace_pkg_in_files() -> int:
    changed = 0
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            p = Path(dirpath) / name
            if p.suffix.lower() not in TEXT_EXTS:
                continue
            try:
                text = p.read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            if not PKG_RE.search(text):
                continue
            p.write_text(PKG_RE.sub(NEW_PKG, text), encoding="utf-8")
            changed += 1
    return changed


def move_package_dirs() -> list:
    moved = []
    bases = [
        "app/src/main/java",
        "app/src/main/aidl",
        "app/src/test/java",
        "app/src/androidTest/java",
    ]
    for base in bases:
        src = ROOT / base / "com" / "aicode"
        if not src.is_dir():
            continue
        dst = ROOT / base / "com" / "aicodex" / "app"
        dst.parent.mkdir(parents=True, exist_ok=True)
        if dst.exists():
            shutil.rmtree(dst)
        shutil.move(str(src), str(dst))
        moved.append(f"{src} -> {dst}")
        try:
            (ROOT / base / "com" / "aicode").rmdir()
        except OSError:
            pass
    return moved


def move_schema_dir() -> list:
    moved = []
    schemas = ROOT / "app" / "schemas"
    if not schemas.is_dir():
        return moved
    old_name = f"{OLD_PKG}.feature.agent.data.local.database.AgentDatabase"
    new_name = f"{NEW_PKG}.feature.agent.data.local.database.AgentDatabase"
    src = schemas / old_name
    if src.is_dir():
        dst = schemas / new_name
        if dst.exists():
            shutil.rmtree(dst)
        shutil.move(str(src), str(dst))
        moved.append(f"{src.name} -> {dst.name}")
    return moved


def rename_app_strings() -> list:
    targets = [
        ("app/src/main/res/values/strings.xml", "AiCode", NEW_APP),
        ("app/src/main/res/values-en/strings.xml", "AiCode", NEW_APP),
        ("app/src/beta/res/values/strings.xml", "AiCode (Beta)", f"{NEW_APP} (Beta)"),
        ("app/src/beta/res/values-en/strings.xml", "AiCode (Beta)", f"{NEW_APP} (Beta)"),
        ("app/src/debug/res/values/strings.xml", "AiCode (Debug)", f"{NEW_APP} (Debug)"),
        ("app/src/debug/res/values-en/strings.xml", "AiCode (Debug)", f"{NEW_APP} (Debug)"),
    ]
    changed = []
    for rel, old, new in targets:
        p = ROOT / rel
        if not p.is_file():
            continue
        text = p.read_text(encoding="utf-8")
        needle = f'<string name="app_name">{old}</string>'
        repl = f'<string name="app_name">{new}</string>'
        if needle in text:
            p.write_text(text.replace(needle, repl), encoding="utf-8")
            changed.append(rel)
    return changed


def main() -> int:
    if not (ROOT / "app/src/main/java/com/aicode").is_dir():
        print("skip: app/src/main/java/com/aicode 已不存在，视为已改名")

    for m in move_package_dirs():
        print(f"moved: {m}")

    for m in move_schema_dir():
        print(f"schema: {m}")

    print(f"replaced files: {replace_pkg_in_files()}")

    for s in rename_app_strings():
        print(f"app_name: {s}")

    leftover = []
    for dirpath, dirnames, filenames in os.walk(ROOT / "app" / "src"):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            p = Path(dirpath) / name
            if p.suffix.lower() not in TEXT_EXTS:
                continue
            try:
                text = p.read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            if PKG_RE.search(text):
                leftover.append(str(p.relative_to(ROOT)))

    if leftover:
        print("\n=== 仍有 com.aicode 残留 ===")
        for x in leftover[:20]:
            print(" -", x)
        return 1

    print("\nRENAME DONE")
    return 0


if __name__ == "__main__":
    sys.exit(main())
