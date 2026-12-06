#!/usr/bin/env python3
"""包循环门禁：只按 import 行统计包级依赖，报告 SCC（强连通分量）。

口径与 AGENTS.md #6 一致：只看 import 行，FQN 全限定调用不可见（那部分要看 scc_full）。
基线 .tools/pkg_cycles_baseline.json 记录当前已存在的环；出现基线外的环即 FAIL。
--update 重新冻结（默认拒绝新增环，确需接受加 --force）。
"""

import argparse
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_DIRS = [
    os.path.join(ROOT, "app", "src", "main", "java"),
    os.path.join(ROOT, "app", "src", "python", "java"),
]
BASELINE = os.path.join(ROOT, ".tools", "pkg_cycles_baseline.json")
PACKAGE_DECL = re.compile(r"^package\s+([\w.]+)")
IMPORT_DECL = re.compile(r"^import\s+(com\.github\.(?:avbox\.osc|catvod)\.[\w.]+)")
PREFIXES = ("com.github.avbox.osc", "com.github.catvod")


def source_files():
    for base in SRC_DIRS:
        if not os.path.isdir(base):
            continue
        for dirpath, _, names in os.walk(base):
            for name in names:
                if name.endswith((".kt", ".java")):
                    yield os.path.join(dirpath, name)


def read(path):
    with open(path, encoding="utf-8", errors="ignore") as handle:
        return handle.read()


def import_package(fqn):
    parts = fqn.split(".")
    if len(parts) < 2:
        return None
    last = parts[-1]
    if last[:1].isupper() or last in ("R", "BuildConfig"):
        return ".".join(parts[:-1])
    return fqn


def scan():
    packages = {}
    contents = {}
    for path in source_files():
        text = read(path)
        contents[path] = text
        for line in text.splitlines():
            match = PACKAGE_DECL.match(line.strip())
            if match:
                packages.setdefault(match.group(1), []).append(path)
                break

    edges = {}
    for pkg, paths in packages.items():
        for path in paths:
            for line in contents[path].splitlines():
                match = IMPORT_DECL.match(line.strip())
                if not match:
                    continue
                target = import_package(match.group(1))
                if not target or target not in packages or target == pkg:
                    continue
                edges.setdefault(pkg, set()).add(target)
    return packages, edges


def tarjan(packages, edges):
    index = {}
    low = {}
    stack = []
    on_stack = set()
    result = []
    counter = [0]

    def visit(node):
        index[node] = counter[0]
        low[node] = counter[0]
        counter[0] += 1
        stack.append(node)
        on_stack.add(node)
        for nxt in edges.get(node, ()):
            if nxt not in index:
                visit(nxt)
                low[node] = min(low[node], low[nxt])
            elif nxt in on_stack:
                low[node] = min(low[node], index[nxt])
        if low[node] == index[node]:
            component = []
            while True:
                item = stack.pop()
                on_stack.discard(item)
                component.append(item)
                if item == node:
                    break
            if len(component) > 1 or (node in edges.get(node, ())):
                result.append(sorted(component))

    for pkg in packages:
        if pkg not in index:
            visit(pkg)
    return sorted(result)


def load_baseline():
    if not os.path.exists(BASELINE):
        return None
    with open(BASELINE, encoding="utf-8") as handle:
        return json.load(handle)


def covered(cycle, known):
    """当前环被基线中某个环包含即视为已知：拆小后的子集属于「只减不增」。"""
    current = set(cycle)
    return any(current <= set(old) for old in known)


def save_baseline(cycles, package_count, edge_count):
    with open(BASELINE, "w", encoding="utf-8") as handle:
        json.dump(
            {
                "packages": package_count,
                "edges": edge_count,
                "cycles": cycles,
                "note": "只降不升；用 --update 重新冻结",
            },
            handle,
            ensure_ascii=False,
            indent=2,
        )
        handle.write("\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--update", action="store_true")
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()

    packages, edges = scan()
    edge_count = sum(len(v) for v in edges.values())
    cycles = tarjan(packages, edges)

    print(f"包 {len(packages)} / 边 {edge_count} / 环簇 {len(cycles)}")
    for cycle in cycles:
        print("  " + " <-> ".join(cycle))

    if args.update:
        base = load_baseline()
        if base and not args.force:
            known = {tuple(item) for item in base.get("cycles", [])}
            added = [c for c in cycles if not covered(c, known)]
            if added:
                print(f"拒绝冻结：出现基线外的新环 {len(added)} 个（确需接受加 --force）")
                return 1
        save_baseline(cycles, len(packages), edge_count)
        print("基线已更新")
        return 0

    base = load_baseline()
    if base is None:
        print("FAIL：基线缺失，先执行 --update 冻结当前状态")
        return 1
    known = {tuple(item) for item in base.get("cycles", [])}
    added = [c for c in cycles if not covered(c, known)]
    if added:
        print(f"FAIL：新增 {len(added)} 个包环")
        for cycle in added:
            print("  " + " <-> ".join(cycle))
        return 1
    print("PASS：无新增包环")
    return 0


if __name__ == "__main__":
    sys.exit(main())
