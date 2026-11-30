#!/usr/bin/env python3
"""i18n 硬闸门：ui 层不得出现中文字面量。

口径：app/src/main/java/com/github/avbox/osc/ui/ 下的 Kotlin 源码，剥掉注释后，
字符串/原始字符串里出现 CJK 统一表意文字即算命中。
行级例外：该行或上一行带 `// i18n: keep`（数据值、日志、匹配关键字等）。
基线恒为 0：出现即 FAIL。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
UI_DIR = os.path.join(ROOT, "app", "src", "main", "java", "com", "github", "avbox", "osc", "ui")
CJK = re.compile(r"[\u4e00-\u9fff]")
EXEMPT = "i18n: keep"


def literals(source):
    """产出 (行号, 字符串内容)；注释与代码里的普通字符跳过。"""
    i = 0
    n = len(source)
    line = 1
    state = "code"
    block_depth = 0
    buf = []
    start_line = 0
    while i < n:
        ch = source[i]
        nxt = source[i + 1] if i + 1 < n else ""
        if ch == "\n":
            line += 1
        if state == "code":
            if ch == "/" and nxt == "/":
                state = "line_comment"
                i += 2
                continue
            if ch == "/" and nxt == "*":
                state = "block_comment"
                block_depth = 1
                i += 2
                continue
            if source.startswith('"""', i):
                state = "raw_string"
                start_line = line
                buf = []
                i += 3
                continue
            if ch == '"':
                state = "string"
                start_line = line
                buf = []
                i += 1
                continue
            i += 1
            continue
        if state == "line_comment":
            if ch == "\n":
                state = "code"
            i += 1
            continue
        if state == "block_comment":
            if ch == "/" and nxt == "*":
                block_depth += 1
                i += 2
                continue
            if ch == "*" and nxt == "/":
                block_depth -= 1
                i += 2
                if block_depth == 0:
                    state = "code"
                continue
            i += 1
            continue
        if state == "raw_string":
            if source.startswith('"""', i):
                state = "code"
                yield start_line, "".join(buf)
                i += 3
                continue
            buf.append(ch)
            i += 1
            continue
        if state == "string":
            if ch == "\\":
                if i + 1 < n:
                    buf.append(source[i + 1])
                i += 2
                continue
            if ch == '"':
                state = "code"
                yield start_line, "".join(buf)
                i += 1
                continue
            buf.append(ch)
            i += 1
            continue
    return


def find_hits():
    hits = []
    for dirpath, _, filenames in os.walk(UI_DIR):
        for name in filenames:
            if not name.endswith(".kt"):
                continue
            path = os.path.join(dirpath, name)
            with open(path, encoding="utf-8") as handle:
                source = handle.read()
            original = source.splitlines()
            for line_no, text in literals(source):
                if not CJK.search(text):
                    continue
                index = line_no - 1
                marker_here = 0 <= index < len(original) and EXEMPT in original[index]
                marker_above = index > 0 and EXEMPT in original[index - 1]
                if marker_here or marker_above:
                    continue
                hits.append(
                    (
                        os.path.relpath(path, ROOT).replace(os.sep, "/"),
                        line_no,
                        text.strip()[:80],
                    )
                )
    return hits


def main():
    hits = find_hits()
    if hits:
        print(f"FAIL：ui 层中文字面量 {len(hits)} 处")
        for path, line, text in hits:
            print(f'  {path}:{line}: "{text}"')
        return 1
    print("PASS：ui 层 0 处中文字面量")
    return 0


if __name__ == "__main__":
    sys.exit(main())
