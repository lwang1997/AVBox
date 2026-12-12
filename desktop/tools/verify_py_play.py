# -*- coding: utf-8 -*-
"""端到端验证 py 源的 detail → play 链路（用内置 CPython + runner）。

判据：
  1) detail 能返回剧集（含 vod_play_from / vod_play_url）
  2) play 至少一条线路返回 parse=0 且 url 是 http(s) 直链

用法：
  <bundle python> desktop/tools/verify_py_play.py <runner 目录> <站点 key> <vod_id> [--cache 目录]
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import threading

PY = sys.executable


def main() -> int:
    if len(sys.argv) < 4:
        print("usage: verify_py_play.py <runner_dir> <key> <vod_id> [--cache <dir>]")
        return 2
    runner_dir = os.path.abspath(sys.argv[1])
    key = sys.argv[2]
    vod_id = sys.argv[3]
    cache = os.environ.get("AVBOX_PY_CACHE") or os.path.expanduser("~/.avbox/files/py")
    plugin = os.path.join(cache, "pycache" + key + ".py")
    if not os.path.isfile(plugin):
        print("plugin missing:", plugin)
        return 2
    # runner 把 plugin 当 URL 处理：本地文件要用 file:// 前缀，否则会去「下载」。
    plugin_url = "file://" + plugin.replace(os.sep, "/")
    # runner 用 user.dir 定位，cwd 设成 runner 的父级（与桌面一致：<root>/pyramid/src/python）
    proc = subprocess.Popen(
        [PY, os.path.join(runner_dir, "desktop_runner.py")],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        text=True, encoding="utf-8", errors="replace", bufsize=1, cwd=runner_dir,
    )

    replies: dict = {}
    lock = threading.Lock()
    err_lines: list[str] = []

    def reader():
        for line in proc.stdout:
            line = line.strip()
            if not line:
                continue
            try:
                msg = json.loads(line)
            except Exception:
                continue
            with lock:
                replies[msg.get("rid")] = msg

    def err_reader():
        for line in proc.stderr:
            err_lines.append(line.rstrip())
            if len(err_lines) > 400:
                err_lines.pop(0)

    threading.Thread(target=reader, daemon=True).start()
    threading.Thread(target=err_reader, daemon=True).start()

    seq = [0]

    def call(op: str, timeout: float = 90.0, **params):
        seq[0] += 1
        rid = seq[0]
        payload = {"rid": rid, "op": op}
        payload.update(params)
        proc.stdin.write(json.dumps(payload, ensure_ascii=False) + "\n")
        proc.stdin.flush()
        import time
        deadline = time.time() + timeout
        while time.time() < deadline:
            with lock:
                if rid in replies:
                    return replies.pop(rid)
            time.sleep(0.05)
        return None

    try:
        st = call("start", key=key, plugin=plugin_url, extend="",
                  cache=cache, plugin_root=cache, proxy="", timeout=120)
        if not st or not st.get("ok"):
            print("START FAIL", st)
            print("stderr tail:", "\n".join(err_lines[-10:]))
            return 1
        handle = st["result"]["handle"]
        print("start ok handle=%s name=%s" % (handle, st["result"].get("name")))

        dt = call("detail", handle=handle, ids=[vod_id], timeout=90)
        if not dt or not dt.get("ok"):
            print("DETAIL FAIL", dt)
            print("stderr tail:", "\n".join(err_lines[-10:]))
            return 1
        raw = dt["result"]
        data = json.loads(raw) if isinstance(raw, str) else raw
        lst = data.get("list") or []
        if not lst:
            print("DETAIL EMPTY")
            return 1
        v = lst[0]
        froms = [x for x in str(v.get("vod_play_from") or "").split("$$$") if x]
        urls = [x for x in str(v.get("vod_play_url") or "").split("$$$") if x]
        print("detail ok title=%s lines=%d" % (v.get("vod_name"), len(froms)))

        ok_play = 0
        for i, flag in enumerate(froms):
            if i >= len(urls):
                break
            first = urls[i].split("#")[0]
            ep_id = first.split("$", 1)[-1] if "$" in first else first
            r = call("play", handle=handle, flag=flag, id=ep_id, vipFlags=[], timeout=120)
            if not r or not r.get("ok"):
                print("  [%s] play FAIL %s" % (flag, (r or {}).get("error")))
                continue
            pr = r["result"]
            obj = json.loads(pr) if isinstance(pr, str) else pr
            url = str(obj.get("url") or "")
            parse = obj.get("parse")
            good = parse == 0 and url.startswith("http")
            print("  [%s] parse=%s http=%s len=%d %s" % (
                flag, parse, url.startswith("http"), len(url), "OK" if good else "REJECT"))
            if good:
                ok_play += 1
                if ok_play >= 2:
                    break
        print("PLAYABLE_LINES=%d" % ok_play)
        if ok_play == 0 and err_lines:
            print("stderr tail:", "\n".join(err_lines[-12:]))
        return 0 if ok_play > 0 else 1
    finally:
        try:
            proc.kill()
        except Exception:
            pass


if __name__ == "__main__":
    sys.exit(main())
