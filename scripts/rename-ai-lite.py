#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""改名补丁：AiCode -> Ai Lite（包名 com.aicode -> com.ailite.app）+ GPLv3 修改声明。

幂等：包名用正则在已改过的文件上不会二次替换；品牌替换以 app_name 判定是否已做。
跑完即可删除本脚本。
"""
import os
import re
import shutil
import sys
from pathlib import Path

OLD_PKG = "com.aicode"
NEW_PKG = "com.ailite.app"
OLD_BRAND = "AiCode"
NEW_BRAND = "Ai Lite"
UPSTREAM = "https://github.com/jieapi/AiCode"
FORK_DATE = "2026-12-05"

PKG_RE = re.compile(r"com\.aicode(?!x)")

SKIP_DIRS = {".git", "build", ".gradle", ".idea", "node_modules", ".kotlin"}

# GITHUB_TOKEN 没有 workflows 权限，改 workflow 文件会导致 push 被拒；
# 这些文件由人工/MCP 单独处理。
SKIP_PREFIXES = (".github/workflows/",)

TEXT_EXTS = {
    ".kt", ".java", ".xml", ".kts", ".pro", ".aidl", ".json", ".txt", ".md",
    ".yml", ".yaml", ".properties", ".toml", ".sh", ".gradle", ".cfg", ".ini",
}

ROOT = Path(__file__).resolve().parent.parent


def replace_in_files() -> int:
    changed = 0
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        rel_dir = Path(dirpath).relative_to(ROOT).as_posix()
        rel_dir = "" if rel_dir == "." else rel_dir + "/"
        if any(rel_dir.startswith(pref) for pref in SKIP_PREFIXES):
            dirnames[:] = []
            continue
        for name in filenames:
            p = Path(dirpath) / name
            if p.suffix.lower() not in TEXT_EXTS:
                continue
            try:
                text = p.read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            new = text
            if PKG_RE.search(new):
                new = PKG_RE.sub(NEW_PKG, new)
            if OLD_BRAND in new and "Ai Lite 的 AI 编程助手" not in new:
                new = new.replace(OLD_BRAND, NEW_BRAND)
            new = new.replace(
                f"[{NEW_BRAND}]({UPSTREAM})", f"[{OLD_BRAND}]({UPSTREAM})"
            )
            if new != text:
                p.write_text(new, encoding="utf-8")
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
        dst = ROOT / base / "com" / "ailite" / "app"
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


NOTICE_BLOCK = f"""Ai Lite
Copyright (C) 2026 Ai Lite contributors

This is a modified version of AiCode ({UPSTREAM}), modified on {FORK_DATE}.
Original work Copyright (C) 2026 AiCode contributors.
Not affiliated with or endorsed by the original author.

------------------------------------------------------------------------
MODIFICATION NOTICE (GNU GPL v3 section 5(a))
------------------------------------------------------------------------
This version differs from the original AiCode as follows:
  - application id and Java package renamed to com.ailite.app
  - application name changed to "Ai Lite"
  - built-in prompts revised (no use-case gatekeeping, local safety kept)
  - new global "always allow all tool calls" permission switch

========================================================================
"""

README_ZH_BLOCK = """> **Ai Lite** —— 本仓库是 [AiCode](https://github.com/jieapi/AiCode) 的修改版，
> 修改日期 2026-12-05，与原项目作者无隶属关系，也未获其背书。
> 原作品版权归 AiCode contributors 所有，遵循 GPL-3.0 授权。
> 修改内容：包名与名称调整、内置提示词修订、新增全局「始终允许所有工具调用」开关。

"""

README_EN_BLOCK = """> **Ai Lite** is a modified version of [AiCode](https://github.com/jieapi/AiCode),
> modified on 2026-12-05. Not affiliated with or endorsed by the original author.
> Original work Copyright (C) 2026 AiCode contributors, licensed under GPL-3.0.

"""


def prepend_once(rel: str, block: str, marker: str) -> bool:
    p = ROOT / rel
    if not p.is_file():
        return False
    text = p.read_text(encoding="utf-8")
    if marker in text:
        print(f"skip notice: {rel}")
        return False
    p.write_text(block + text, encoding="utf-8")
    print(f"notice added: {rel}")
    return True


def fix_star_strings() -> int:
    p = ROOT / "app/src/main/res/values/strings.xml"
    if not p.is_file():
        return 0
    text = p.read_text(encoding="utf-8")
    pairs = [
        (
            '<string name="about_star_prompt">支持 Ai Lite</string>',
            '<string name="about_star_prompt">支持上游 AiCode</string>',
        ),
        (
            '<string name="star_prompt_message">Ai Lite 完全开源免费。如果它帮到了你的日常开发，欢迎去 GitHub 点个 Star 支持，让更多开发者看到这个项目。</string>',
            '<string name="star_prompt_message">Ai Lite 基于 AiCode 修改，同样完全开源免费。如果它帮到了你的日常开发，欢迎给上游项目点个 Star。</string>',
        ),
    ]
    n = 0
    for old, new in pairs:
        if old in text:
            text = text.replace(old, new)
            n += 1
    if n:
        p.write_text(text, encoding="utf-8")
        print(f"star strings fixed: {n}")
    return n


def main() -> int:
    for m in move_package_dirs():
        print(f"moved: {m}")

    for m in move_schema_dir():
        print(f"schema: {m}")

    print(f"replaced files: {replace_in_files()}")

    prepend_once("NOTICE", NOTICE_BLOCK, "MODIFICATION NOTICE (GNU GPL v3 section 5(a))")
    prepend_once("README.md", README_ZH_BLOCK, "与原项目作者无隶属关系")
    prepend_once("README.en.md", README_EN_BLOCK, "Not affiliated with or endorsed")

    fix_star_strings()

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
