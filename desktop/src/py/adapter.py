# coding=utf-8
"""AVBox 桌面端 CPython 适配器。

用法：python adapter.py <插件目录>
stdin/stdout 走行 JSON 协议（与 com.github.avbox.desktop.pyramid.PyProcessHost 对应）：
  请求  {"id":1,"method":"homeContent","args":[true]}
  响应  {"id":1,"result":{...}} / {"id":1,"error":"..."} / {"event":"log","message":"..."}

复用 pyramid 的 app.py（Chaquopy 与桌面共用同一份 Python 源码）。
JSON 协议传不了对象引用，所以适配器持有唯一的 Spider 生命周期：
  - {"method":"load","args":["/abs/path/spider.py"]}  加载插件并记录到全局
  - {"method":"init","args":["extend json"]}          初始化
  - 其余方法透传 app.<fn>(spider, *args)，签名与 app.py 一致
"""
import json
import os
import sys
import traceback

PLUGIN_DIR = sys.argv[1] if len(sys.argv) > 1 else "."
sys.path.insert(0, PLUGIN_DIR)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))  # base/ 与 app.py 的导入根
sys.dont_write_bytecode = True

# 桌面端代理由宿主控制（PyProcessHost.setProxy），继承环境变量会绕过开关
for key in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"):
    os.environ.pop(key, None)

import app  # noqa: E402  pyramid/src/python/app.py

SPIDER = None  # 当前插件 Spider 实例（app.loadFromDisk 的返回值）


def emit(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def dispatch(method, args):
    global SPIDER
    if method == "load":
        SPIDER = app.loadFromDisk(args[0])
        return {"name": app.getName(SPIDER), "dependence": app.getDependence(SPIDER)}
    if SPIDER is None:
        raise RuntimeError("spider not loaded; call load() first")
    fn = getattr(app, method)
    if method == "destroy":
        fn(SPIDER)
        SPIDER = None
        return ""
    return fn(SPIDER, *args)


def main():
    emit({"event": "log", "message": "adapter ready plugin=%s" % PLUGIN_DIR})
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            req = json.loads(line)
        except ValueError as e:
            emit({"event": "log", "message": "bad line: %s" % e})
            continue
        rid = req.get("id")
        method = req.get("method")
        args = req.get("args") or []
        try:
            result = dispatch(method, args)
            emit({"id": rid, "result": result})
        except Exception as e:
            emit({"event": "log", "message": traceback.format_exc(limit=3)})
            emit({"id": rid, "error": "%s: %s" % (type(e).__name__, e)})


if __name__ == "__main__":
    main()
