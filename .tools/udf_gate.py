#!/usr/bin/env python3
"""单向数据流（UDF）门禁——只覆盖可无歧义判定的硬禁令。

覆盖：
  1. EventBus.getDefault / @Subscribe
  2. @Suppress("UNUSED_EXPRESSION") 这类 revision hack
  3. override var（用可变属性表达接口属性）
  4. 全局单槽 App.setVodInfo / App.getVodInfo
  5. ui/ 里直接调度 scheduler.set* / scheduler.mark*

未覆盖（需要 AST，当前用人工审查）：MutableStateFlow/mutableStateOf 的可见性、
ui 跨对象写状态（vm.xxx.value = ...）。基线恒为 0：命中即 FAIL。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main", "java")
UI = os.path.join(MAIN, "com", "github", "avbox", "osc", "ui")

RULES = [
    ("eventbus", re.compile(r"EventBus\.getDefault|@Subscribe\b")),
    ("suppress-hack", re.compile(r'@Suppress\(\s*"UNUSED_EXPRESSION"\s*\)')),
    ("override-var", re.compile(r"\boverride\s+var\b")),
    ("global-slot", re.compile(r"\bApp\.(?:set|get)VodInfo\b")),
]

UI_RULES = [
    ("ui-scheduler", re.compile(r"\bscheduler\.(?:set|mark)[A-Za-z]*\(")),
]


def scan():
    hits = []
    for dirpath, _, names in os.walk(MAIN):
        for name in names:
            if not name.endswith(".kt"):
                continue
            path = os.path.join(dirpath, name)
            with open(path, encoding="utf-8") as handle:
                lines = handle.read().splitlines()
            for number, line in enumerate(lines, start=1):
                for rule, pattern in RULES:
                    if pattern.search(line):
                        hits.append((rule, path, number, line.strip()))
                if os.path.commonpath([path, UI]) == UI:
                    for rule, pattern in UI_RULES:
                        if pattern.search(line):
                            hits.append((rule, path, number, line.strip()))
    return hits


def main():
    hits = scan()
    if hits:
        print(f"FAIL：UDF 硬禁令 {len(hits)} 处")
        for rule, path, number, text in hits:
            rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
            print(f"  [{rule}] {rel}:{number}: {text}")
        return 1
    print("PASS：UDF 硬禁令 0 处")
    return 0


if __name__ == "__main__":
    sys.exit(main())
