#!/usr/bin/env python3
r"""compose 资源 `%%` 门禁：含 `%%` 的文案不得直接用 CMP `stringResource` 取。

背景：CMP `stringResource` 内部只按 `%(\d+)\\$[ds]` 替换占位符，不会像 Android
`getString` 那样把 `%%` 还原成一个 `%` ⇒ `正在下载… %1$d%%` 会渲染成「11%%」。
这类文案必须走 `com.github.avbox.osc.ui.i18n.stringResourceEscaped`。

判定：
  1. 收集 `ui/src/**/composeResources/values*/strings.xml` 里值含 `%%` 的 key；
  2. 扫描仓库内 `.kt` 中 `stringResource(Res.string.<key>` 形式的调用，
     命中即 FAIL（`stringResourceEscaped(` 不算，正则要求 `stringResource` 后紧跟 `(`）。
无命中基线为 0，出现即 FAIL。
"""

import glob
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES_GLOB = os.path.join(ROOT, "ui", "src", "*", "composeResources", "values*", "strings.xml")
SCAN_DIRS = ["ui", "app/src/main", "desktop/src"]
STRING_DEF = re.compile(r'<string name="([^"]+)">(.*?)</string>', re.S)
CALL = re.compile(r"\bstringResource\s*\(\s*Res\.string\.(\w+)", re.S)


def escaped_keys():
    keys = set()
    for path in sorted(glob.glob(RES_GLOB)):
        with open(path, encoding="utf-8") as handle:
            for name, value in STRING_DEF.findall(handle.read()):
                if "%%" in value:
                    keys.add(name)
    return keys


def find_calls(keys):
    hits = []
    for rel in SCAN_DIRS:
        base = os.path.join(ROOT, rel)
        if not os.path.isdir(base):
            continue
        for dirpath, _, filenames in os.walk(base):
            for name in filenames:
                if not name.endswith(".kt"):
                    continue
                path = os.path.join(dirpath, name)
                with open(path, encoding="utf-8") as handle:
                    source = handle.read()
                for match in CALL.finditer(source):
                    key = match.group(1)
                    if key in keys:
                        line = source.count("\n", 0, match.start()) + 1
                        hits.append(
                            (os.path.relpath(path, ROOT).replace(os.sep, "/"), line, key)
                        )
    return hits


def main():
    keys = escaped_keys()
    if not keys:
        print("PASS：compose 资源里没有含 `%%` 的文案")
        return 0
    hits = find_calls(keys)
    if hits:
        print(f"FAIL：{len(hits)} 处含 `%%` 的文案走了 CMP stringResource（应改用 stringResourceEscaped）")
        for path, number, key in hits:
            print(f"  {path}:{number}: {key}")
        return 1
    print(f"PASS：{len(keys)} 个含 `%%` 的文案全部走 stringResourceEscaped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
