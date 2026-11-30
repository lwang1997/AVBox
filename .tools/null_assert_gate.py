#!/usr/bin/env python3
"""空断言门禁：禁止裸 `!!`。

口径：app/src/main 与 Chaquopy（app/src/python）下的 Kotlin 源码（测试不在判定域）；剥掉注释与字符串/字符字面量后再找 `!!`。
行级例外：该行或上一行带 `// null-assert: keep`。
基线恒为 0：出现即 FAIL。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_DIRS = [
    os.path.join(ROOT, "app", "src", "main", "java"),
    os.path.join(ROOT, "app", "src", "python", "java"),
]
EXEMPT = "null-assert: keep"


def code_only(source):
    """把注释与字符串/字符字面量替换成空格，保留换行与列位置。"""
    out = []
    i = 0
    n = len(source)
    state = "code"
    block_depth = 0
    while i < n:
        ch = source[i]
        nxt = source[i + 1] if i + 1 < n else ""
        if state == "code":
            if ch == "/" and nxt == "/":
                state = "line_comment"
                out.append("  ")
                i += 2
                continue
            if ch == "/" and nxt == "*":
                state = "block_comment"
                block_depth = 1
                out.append("  ")
                i += 2
                continue
            if source.startswith('"""', i):
                state = "raw_string"
                out.append("   ")
                i += 3
                continue
            if ch == '"':
                state = "string"
                out.append(" ")
                i += 1
                continue
            if ch == "'":
                state = "char"
                out.append(" ")
                i += 1
                continue
            out.append(ch)
            i += 1
            continue
        if state == "line_comment":
            if ch == "\n":
                state = "code"
                out.append("\n")
            else:
                out.append(" ")
            i += 1
            continue
        if state == "block_comment":
            if ch == "/" and nxt == "*":
                block_depth += 1
                out.append("  ")
                i += 2
                continue
            if ch == "*" and nxt == "/":
                block_depth -= 1
                out.append("  ")
                i += 2
                if block_depth == 0:
                    state = "code"
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
            continue
        if state == "raw_string":
            if source.startswith('"""', i):
                state = "code"
                out.append("   ")
                i += 3
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
            continue
        if state == "string":
            if ch == "\\":
                out.append("  ")
                i += 2
                continue
            if ch == '"':
                state = "code"
                out.append(" ")
                i += 1
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
            continue
        if state == "char":
            if ch == "\\":
                out.append("  ")
                i += 2
                continue
            if ch == "'":
                state = "code"
                out.append(" ")
                i += 1
                continue
            out.append(" ")
            i += 1
            continue
    return "".join(out)


def find_hits():
    hits = []
    for base in SRC_DIRS:
        if not os.path.isdir(base):
            continue
        for dirpath, _, filenames in os.walk(base):
            for name in filenames:
                if not name.endswith(".kt"):
                    continue
                path = os.path.join(dirpath, name)
                with open(path, encoding="utf-8") as handle:
                    source = handle.read()
                stripped = code_only(source).splitlines()
                original = source.splitlines()
                for index, line in enumerate(stripped):
                    if "!!" not in line:
                        continue
                    marker_here = EXEMPT in original[index]
                    marker_above = index > 0 and EXEMPT in original[index - 1]
                    if marker_here or marker_above:
                        continue
                    hits.append(
                        (
                            os.path.relpath(path, ROOT).replace(os.sep, "/"),
                            index + 1,
                            original[index].strip(),
                        )
                    )
    return hits


def main():
    hits = find_hits()
    if hits:
        print(f"FAIL：裸 !! {len(hits)} 处")
        for path, line, text in hits:
            print(f"  {path}:{line}: {text}")
        return 1
    print("PASS：0 处裸 !!")
    return 0


if __name__ == "__main__":
    sys.exit(main())
