#!/usr/bin/env python3
"""UI 层穿透门禁。

口径：app/src/main/java/com/github/avbox/osc/ui/ 下**含 @Composable** 的文件，
禁止 import com.github.avbox.osc.{api,base,data,sourcedata,net}.*；
*ViewModel.kt 与 AppBootstrap.kt 文件本身豁免。

基线 .tools/ui_layer_baseline.json 只允许下调：出现基线外的新命中即 FAIL。
--update 写回当前结果（默认拒绝上调，确需上调用 --force）。
"""

import argparse
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
UI_DIR = os.path.join(ROOT, "app", "src", "main", "java", "com", "github", "avbox", "osc", "ui")
BASELINE = os.path.join(ROOT, ".tools", "ui_layer_baseline.json")
FORBIDDEN = re.compile(r"^import\s+com\.github\.avbox\.osc\.(api|base|data|sourcedata|net)\.")
EXEMPT_FILES = ("ViewModel.kt", "AppBootstrap.kt")


def scan():
    hits = {}
    for dirpath, _, filenames in os.walk(UI_DIR):
        for name in filenames:
            if not name.endswith(".kt") or name.endswith(EXEMPT_FILES):
                continue
            path = os.path.join(dirpath, name)
            with open(path, encoding="utf-8") as handle:
                source = handle.read()
            if "@Composable" not in source:
                continue
            imports = [line.strip() for line in source.splitlines() if FORBIDDEN.match(line)]
            if imports:
                hits[os.path.relpath(path, ROOT).replace(os.sep, "/")] = imports
    return hits


def load_baseline():
    if not os.path.exists(BASELINE):
        return {"files": {}, "hits": 0, "note": "baseline missing"}
    with open(BASELINE, encoding="utf-8") as handle:
        return json.load(handle)


def save_baseline(current):
    payload = {
        "hits": sum(len(v) for v in current.values()),
        "files": {k: sorted(v) for k, v in sorted(current.items())},
        "note": "只降不升；用 --update 下调",
    }
    with open(BASELINE, "w", encoding="utf-8") as handle:
        json.dump(payload, handle, ensure_ascii=False, indent=2)
        handle.write("\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--update", action="store_true", help="写回当前基线（只允许下调）")
    parser.add_argument("--force", action="store_true", help="允许上调基线（谨慎）")
    args = parser.parse_args()

    current = scan()
    base = load_baseline()
    base_files = base.get("files", {})
    base_hits = base.get("hits", 0)
    cur_hits = sum(len(v) for v in current.values())

    if args.update:
        if os.path.exists(BASELINE) and cur_hits > base_hits and not args.force:
            print(f"拒绝上调基线：当前 {cur_hits} > 基线 {base_hits}（确需上调加 --force）")
            return 1
        save_baseline(current)
        print(f"基线已更新：{len(current)} 文件 / {cur_hits} 处")
        return 0

    added = {}
    for path, imports in current.items():
        old = set(base_files.get(path, []))
        new = [item for item in imports if item not in old]
        if new:
            added[path] = new

    if added:
        print(f"FAIL：UI 层新增穿透 {sum(len(v) for v in added.values())} 处")
        for path, imports in sorted(added.items()):
            print(f"  {path}")
            for item in imports:
                print(f"    {item}")
        return 1

    print(f"PASS：{len(current)} 文件 / {cur_hits} 处（基线 {len(base_files)} 文件 / {base_hits} 处）")
    if cur_hits < base_hits:
        print(f"提示：已低于基线，可执行 --update 下调到 {cur_hits}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
