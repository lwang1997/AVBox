# -*- coding: utf-8 -*-
"""闸门：spider.jar 引用的 android.* 类型必须都有桌面桩。

口径与 `skill/avbox-desktop-jar-compat-plan.md` §2 一致：
  - 扫 jar 常量池里的 `android/*` 类型引用（含方法描述符、注解、父类/接口）；
  - 与 `desktop/src/main/java/android/**` 的类型集合做差集；
  - 差集里出现白名单以外的类型即 FAIL。

jar 位置按顺序取：环境变量 `AVBOX_SPIDER_JAR` → `.temp/out/spider-classes.jar`
→ `.temp/probe/spider.jar`。都没有时打印 SKIP 并以 0 退出（CI 上没有这份 jar）。

用法：
  python .tools/android_stub_gate.py
  python .tools/android_stub_gate.py --jar <path>
"""
import io
import os
import re
import sys
import zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
STUB_ROOT = os.path.join(ROOT, 'desktop', 'src', 'main', 'java', 'android')

CANDIDATES = [
    os.path.join(ROOT, '.temp', 'out', 'spider-classes.jar'),
    os.path.join(ROOT, '.temp', 'probe', 'spider.jar'),
]

TYPE_RE = re.compile(rb'(?:(?<=\bL)|(?<![A-Za-z0-9_$/]))android/[A-Za-z0-9_]+(?:/[A-Za-z0-9_$]+)*')

# 平台强绑定、桌面端不提供等价实现的白名单（见计划 §4）。
# 阶段 2 完成（WebView 走系统浏览器 / Canvas 系改 no-op）后逐项删除。
ALLOWLIST = {
    'android/graphics/Canvas',
    'android/graphics/Paint',
    'android/graphics/Paint$Style',
    'android/graphics/Path',
    'android/graphics/Path$FillType',
    'android/webkit/WebChromeClient',
    'android/webkit/WebSettings',
    'android/webkit/WebSettings$LayoutAlgorithm',
    'android/webkit/WebSettings$PluginState',
    'android/webkit/WebSettings$RenderPriority',
    'android/webkit/WebView',
    'android/webkit/WebViewClient',
}


def find_jar(argv):
    for i, arg in enumerate(argv):
        if arg == '--jar' and i + 1 < len(argv):
            return argv[i + 1]
    env = os.environ.get('AVBOX_SPIDER_JAR')
    if env:
        return env
    for path in CANDIDATES:
        if os.path.exists(path):
            return path
    return None


def scan_jar(path):
    refs = set()
    with zipfile.ZipFile(path) as archive:
        for info in archive.infolist():
            if not info.filename.endswith('.class'):
                continue
            for match in TYPE_RE.findall(archive.read(info)):
                refs.add(match.decode('utf-8', 'replace'))
    return refs


def scan_stubs():
    stubs = set()
    for dirpath, _dirnames, filenames in os.walk(STUB_ROOT):
        for name in filenames:
            if not name.endswith('.java'):
                continue
            rel = os.path.relpath(os.path.join(dirpath, name), os.path.dirname(STUB_ROOT))
            fqn = rel.replace(os.sep, '/')[:-len('.java')]
            stubs.add(fqn)
            with io.open(os.path.join(dirpath, name), encoding='utf-8', errors='replace') as handle:
                source = handle.read()
            for match in re.finditer(
                    r'\b(?:public\s+|protected\s+|private\s+|static\s+|final\s+|abstract\s+)*'
                    r'(?:class|interface|enum)\s+([A-Za-z_$][A-Za-z0-9_$]*)', source):
                inner = match.group(1)
                if inner != fqn.rsplit('/', 1)[-1]:
                    stubs.add(fqn + '$' + inner)
    return stubs


def main(argv):
    jar = find_jar(argv)
    if jar is None or not os.path.exists(jar):
        print('SKIP：没找到 spider jar（可用 AVBOX_SPIDER_JAR 或 --jar 指定）')
        return 0
    refs = scan_jar(jar)
    stubs = scan_stubs()
    missing = sorted(refs - stubs - ALLOWLIST)
    if not missing:
        print('PASS：jar 引用 android 类型 %d 个，桩 %d 个，缺口 0'
              % (len(refs), len(stubs)))
        return 0
    print('FAIL：%d 个 android 类型没有桌面桩' % len(missing))
    for name in missing:
        print('  ' + name)
    print('处理方式：在 desktop/src/main/java/<包路径>.java 补桩；'
          '确实无法实现时加进本脚本 ALLOWLIST 并说明理由')
    return 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
