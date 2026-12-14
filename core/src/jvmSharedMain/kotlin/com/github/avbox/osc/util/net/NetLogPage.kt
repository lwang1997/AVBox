package com.github.avbox.osc.util.net

/**
 * 局域网调试用的自包含 HTML 页面（手机与桌面共用）。
 *
 * 页面只认 `/netlog` 下的四个接口，靠 JS 每秒增量拉 `/netlog/json?since=<seq>`，
 * 不依赖任何外部资源/CDN，断网环境也能打开。开关走 `/netlog/enable`、`/netlog/disable`，
 * 与 WebHTV 一样把「记录中 / 已关闭」放在页面顶部，并且持久化到设置里。
 */
object NetLogPage {

    fun html(): String = HTML

    private val HTML = """
<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>网络日志 · AVBox</title>
<style>
:root{--bg:#0e1116;--panel:#161b22;--line:#232b36;--fg:#e6edf3;--dim:#8b949e;--ok:#3fb950;--warn:#d29922;--err:#f85149;--info:#58a6ff;--accent:#2f81f7}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:13px/1.45 -apple-system,"Segoe UI","Microsoft YaHei",sans-serif}
header{display:flex;align-items:center;gap:8px;padding:12px 14px;background:var(--panel);border-bottom:1px solid var(--line);position:sticky;top:0;z-index:3}
h1{font-size:15px;margin:0;font-weight:600;letter-spacing:.3px}
.dot{width:8px;height:8px;border-radius:50%;background:var(--ok);display:inline-block;margin-left:8px;animation:pulse 1.6s infinite}
.dot.off{background:#6e7681;animation:none}
.state{font-size:12px;color:var(--dim)}
@keyframes pulse{0%,100%{opacity:1}50%{opacity:.25}}
.meta{margin-left:auto;color:var(--dim);font-variant-numeric:tabular-nums;white-space:nowrap}
.toolbar{display:flex;flex-wrap:wrap;gap:8px;align-items:center;padding:10px 14px;background:var(--panel);border-bottom:1px solid var(--line);position:sticky;top:46px;z-index:2}
input[type=text]{flex:1 1 200px;min-width:120px;background:#0d1117;border:1px solid var(--line);border-radius:6px;color:var(--fg);padding:7px 9px;font-size:13px;outline:none}
input[type=text]:focus{border-color:var(--accent)}
button{background:#21262d;border:1px solid var(--line);color:var(--fg);border-radius:6px;padding:7px 11px;font-size:13px;cursor:pointer}
button:hover{background:#30363d}
button:disabled{opacity:.5;cursor:default}
.chips{display:flex;flex-wrap:wrap;gap:6px;padding:8px 14px;background:var(--panel);border-bottom:1px solid var(--line)}
.chip{padding:4px 10px;font-size:12px;border-radius:999px;background:#0d1117;border:1px solid var(--line);color:var(--dim)}
.chip.on{background:var(--accent);border-color:var(--accent);color:#fff}
label.chk{display:flex;gap:6px;align-items:center;color:var(--dim)}
.hint{padding:6px 14px;color:var(--dim);font-size:12px;border-bottom:1px solid #1a2028}
.list{padding:0 0 48px}
.item.hide{display:none}
.row{display:flex;gap:8px;align-items:baseline;padding:5px 14px;border-bottom:1px solid #1a2028;cursor:pointer}
.row:hover{background:#151a21}
.row.flash{animation:fade .8s ease}
@keyframes fade{from{background:#17301f}to{background:transparent}}
.clock{color:var(--dim);font-variant-numeric:tabular-nums;flex:0 0 76px}
.badge{flex:0 0 52px;text-align:center;border-radius:4px;padding:1px 0;font-size:11px;font-weight:600;overflow:hidden}
.b-ok{background:#12331d;color:var(--ok)}
.b-warn{background:#332b12;color:var(--warn)}
.b-err{background:#3d1618;color:var(--err)}
.b-info{background:#132338;color:var(--info)}
.b-evt{background:#1d2430;color:#a5d6ff}
.ms{flex:0 0 58px;color:var(--dim);text-align:right;font-variant-numeric:tabular-nums}
.site{flex:0 0 auto;max-width:150px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:11px;padding:1px 7px;border-radius:999px;border:1px solid transparent}
.main{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.evt .main{color:#c9d1d9}
.detail{display:none;padding:4px 14px 9px 14px;color:var(--dim);word-break:break-all;font-size:12px;border-bottom:1px solid #1a2028}
.row.open + .detail{display:block}
.line{margin-top:2px}
.line.sec{margin-top:6px;color:#a5d6ff;font-weight:600}
.pre{white-space:pre-wrap;word-break:break-all;font-family:ui-monospace,Consolas,monospace;font-size:11px;line-height:1.5;color:#9da7b3;background:#0d1117;border:1px solid #1f2630;border-radius:4px;padding:5px 7px;margin-top:3px;max-height:220px;overflow:auto}
.err{color:var(--err)}
.warn{color:var(--warn)}
.empty{padding:40px;text-align:center;color:var(--dim)}
@media(max-width:640px){.clock{flex:0 0 66px}.ms{flex:0 0 50px}.site{max-width:96px}.toolbar{top:46px}}
</style>
</head>
<body>
<header>
  <h1>网络日志</h1>
  <span class="dot" id="dot"></span>
  <span class="state" id="state">连接中…</span>
  <div class="meta" id="meta"></div>
</header>
<div class="toolbar">
  <input type="text" id="q" placeholder="过滤：站点 / 域名 / 路径 / 事件 / 错误">
  <label class="chk"><input type="checkbox" id="auto" checked>自动滚动</label>
  <button id="pause">暂停</button>
  <button id="clear">清空</button>
  <button id="toggle">关闭记录</button>
</div>
<div class="chips" id="chips">
  <button class="chip on" data-cat="all">全部</button>
  <button class="chip" data-cat="net">网络</button>
  <button class="chip" data-cat="source">站源</button>
  <button class="chip" data-cat="player">播放</button>
  <button class="chip" data-cat="error">错误</button>
</div>
<div class="hint">「站源」是站点调用（搜索 / 分类 / 详情 / 播放）及其发出的请求；「网络」是其余宿主请求。点击任意一行可看完整地址、请求头、响应头与响应预览（Cookie、Authorization 与敏感查询参数已打码）。采集跟随设置里的「日志记录」总开关，总开关关闭时不记录；源脚本自建的请求不一定经过这里。</div>
<div class="list" id="list"></div>
<div class="empty" id="empty">暂无日志，去 App 里刷一下首页或搜索。</div>
<script>
var list = document.getElementById('list');
var meta = document.getElementById('meta');
var dot = document.getElementById('dot');
var stateText = document.getElementById('state');
var q = document.getElementById('q');
var auto = document.getElementById('auto');
var pauseBtn = document.getElementById('pause');
var clearBtn = document.getElementById('clear');
var toggleBtn = document.getElementById('toggle');
var chips = document.getElementById('chips');
var empty = document.getElementById('empty');
var since = 0;
var paused = false;
var recording = true;
var category = 'all';
var maxRows = 800;
var DEFAULT_EMPTY = empty.textContent;
var SITE_COLORS = ['#1f6feb', '#8957e5', '#1a7f37', '#9e6a03', '#a40e26', '#0e7490', '#5a5f00'];

function siteColor(key) {
  var sum = 0;
  for (var i = 0; i < key.length; i++) sum += key.charCodeAt(i);
  return SITE_COLORS[sum % SITE_COLORS.length];
}

function badgeClass(code) {
  if (code >= 200 && code < 300) return 'b-ok';
  if (code >= 300 && code < 400) return 'b-info';
  if (code >= 400 && code < 500) return 'b-warn';
  return 'b-err';
}

function levelClass(level) {
  if (level === 'error') return 'b-err';
  if (level === 'warn') return 'b-warn';
  return 'b-evt';
}

function levelText(level) {
  if (level === 'error') return '错误';
  if (level === 'warn') return '告警';
  return '站源';
}

function fmtSize(n) {
  if (n < 0) return '未知';
  if (n < 1024) return n + ' B';
  if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
  return (n / 1048576).toFixed(2) + ' MB';
}

function appendItem(it) {
  var isEvent = it.kind === 'event';
  var item = document.createElement('div');
  item.className = 'item' + (isEvent ? ' evt' : '');

  var cats = [];
  if (isEvent) cats.push('event');
  if (it.site) cats.push('source');
  if (it.tag === 'player') cats.push('player');
  if (it.tag === 'net') cats.push('net');
  if (it.level === 'error') cats.push('error');
  item.dataset.cats = ' ' + cats.join(' ') + ' ';

  var row = document.createElement('div');
  row.className = 'row flash';

  var clock = document.createElement('span');
  clock.className = 'clock';
  clock.textContent = it.clock;

  var badge = document.createElement('span');
  if (isEvent) {
    badge.className = 'badge ' + levelClass(it.level);
    badge.textContent = levelText(it.level);
  } else {
    badge.className = 'badge ' + badgeClass(it.status);
    badge.textContent = it.status > 0 ? it.status : '失败';
  }

  var ms = document.createElement('span');
  ms.className = 'ms';
  ms.textContent = isEvent ? '' : it.ms + 'ms';

  row.appendChild(clock);
  row.appendChild(badge);
  row.appendChild(ms);

  if (it.site) {
    var site = document.createElement('span');
    site.className = 'site';
    site.textContent = it.siteName || it.site;
    site.title = it.siteName ? it.siteName + ' (' + it.site + ')' : it.site;
    site.style.color = siteColor(it.site);
    site.style.borderColor = siteColor(it.site);
    row.appendChild(site);
  }

  var main = document.createElement('span');
  main.className = 'main';
  main.textContent = isEvent ? it.text : it.method + ' ' + it.path + (it.error ? ' · ' + it.error : '');
  row.appendChild(main);

  row.addEventListener('click', function () { row.classList.toggle('open'); });

  var detail = document.createElement('div');
  detail.className = 'detail';
  if (isEvent) {
    var textLine = document.createElement('div');
    textLine.className = 'line' + (it.level === 'error' ? ' err' : (it.level === 'warn' ? ' warn' : ''));
    textLine.textContent = it.text;
    detail.appendChild(textLine);
    if (it.site) {
      var ownerLine = document.createElement('div');
      ownerLine.className = 'line';
      ownerLine.textContent = '站点 ' + (it.siteName || it.site) + ' · key=' + it.site + ' · 分类 ' + it.tag;
      detail.appendChild(ownerLine);
    }
  } else {
    var urlLine = document.createElement('div');
    urlLine.className = 'line';
    urlLine.textContent = it.url;
    detail.appendChild(urlLine);
    if (it.error) {
      var errLine = document.createElement('div');
      errLine.className = 'line err';
      errLine.textContent = it.error;
      detail.appendChild(errLine);
    }
    var sizeLine = document.createElement('div');
    sizeLine.className = 'line';
    sizeLine.textContent = '状态 ' + (it.status > 0 ? it.status : '失败') +
      ' · 协议 ' + (it.protocol || '—') +
      (it.redirects > 0 ? ' · 重定向 ' + it.redirects : '') +
      ' · 耗时 ' + it.ms + 'ms' +
      (it.reqSize >= 0 ? ' · 请求体 ' + fmtSize(it.reqSize) : '') +
      ' · 响应体 ' + fmtSize(it.size) +
      (it.mime ? ' · ' + it.mime : '') +
      (it.site ? ' · 来源站点 ' + (it.siteName || it.site) : '');
    detail.appendChild(sizeLine);
    if (it.reqHeaders) {
      appendBlock(detail, '请求头', it.reqHeaders);
    }
    if (it.respHeaders) {
      appendBlock(detail, '响应头', it.respHeaders);
    }
    if (it.preview) {
      appendBlock(detail, '响应预览', it.preview);
    }
  }

  item.appendChild(row);
  item.appendChild(detail);
  item.dataset.text = [
    it.clock, it.method, it.url, it.status, it.error, it.text, it.site, it.siteName, it.tag,
    it.preview, it.reqHeaders, it.respHeaders
  ].join(' ').toLowerCase();
  list.appendChild(item);
}

function appendBlock(parent, title, body) {
  var head = document.createElement('div');
  head.className = 'line sec';
  head.textContent = title;
  parent.appendChild(head);
  var pre = document.createElement('div');
  pre.className = 'pre';
  pre.textContent = body;
  parent.appendChild(pre);
}

function applyFilter() {
  var term = q.value.trim().toLowerCase();
  var items = list.children;
  for (var i = 0; i < items.length; i++) {
    var node = items[i];
    var catOk = category === 'all' || (node.dataset.cats || '').indexOf(' ' + category + ' ') >= 0;
    var hit = !term || (node.dataset.text || '').indexOf(term) >= 0;
    node.classList.toggle('hide', !(catOk && hit));
  }
}

function trimRows() {
  while (list.children.length > maxRows) {
    list.removeChild(list.firstChild);
  }
}

function renderState() {
  stateText.textContent = recording ? '记录中' : '已关闭记录';
  dot.className = recording ? 'dot' : 'dot off';
  dot.style.background = paused ? '#d29922' : (recording ? '#3fb950' : '#6e7681');
  toggleBtn.textContent = recording ? '关闭记录' : '开启记录';
}

function resetList() {
  list.textContent = '';
  since = 0;
  meta.textContent = '0 条';
  empty.style.display = 'block';
}

function poll() {
  if (paused) return;
  var xhr = new XMLHttpRequest();
  xhr.open('GET', '/netlog/json?since=' + since, true);
  xhr.timeout = 8000;
  xhr.onload = function () {
    if (xhr.status === 404) {
      recording = false;
      renderState();
      dot.className = 'dot off';
      dot.style.background = '#6e7681';
      stateText.textContent = '日志记录总开关已关闭';
      meta.textContent = '';
      empty.style.display = 'block';
      empty.textContent = '「日志记录」已关闭，在 App 设置里开启后才能查看网络日志。';
      return;
    }
    try {
      var data = JSON.parse(xhr.responseText);
      if (data.lastSeq < since) resetList();
      recording = data.enabled === true;
      var items = data.items || [];
      for (var i = 0; i < items.length; i++) appendItem(items[i]);
      since = data.lastSeq;
      trimRows();
      applyFilter();
      renderState();
      meta.textContent = data.total + ' 条 · 序号 ' + data.lastSeq;
      dot.style.background = paused ? '#d29922' : (recording ? '#3fb950' : '#6e7681');
      empty.style.display = list.children.length ? 'none' : 'block';
      empty.textContent = DEFAULT_EMPTY;
      if (auto.checked && items.length) {
        window.scrollTo(0, document.body.scrollHeight);
      }
    } catch (err) {
      dot.style.background = '#f85149';
      stateText.textContent = '数据解析失败';
    }
  };
  xhr.onerror = function () {
    dot.style.background = '#f85149';
    stateText.textContent = '连接中断，重试中…';
  };
  xhr.ontimeout = xhr.onerror;
  xhr.send();
}

function setRecording(next) {
  var xhr = new XMLHttpRequest();
  xhr.open('POST', next ? '/netlog/enable' : '/netlog/disable', true);
  xhr.onload = function () {
    if (xhr.status === 404) {
      stateText.textContent = '需先在 App 设置里开启「日志记录」';
      return;
    }
    recording = next;
    renderState();
    if (next) poll();
  };
  xhr.onerror = function () { stateText.textContent = '切换失败，请重试'; };
  xhr.send();
}

pauseBtn.addEventListener('click', function () {
  paused = !paused;
  pauseBtn.textContent = paused ? '继续' : '暂停';
  renderState();
  if (!paused) poll();
});

clearBtn.addEventListener('click', function () {
  if (!window.confirm('清空当前日志？')) return;
  var xhr = new XMLHttpRequest();
  xhr.open('GET', '/netlog/clear', true);
  xhr.onload = function () { resetList(); };
  xhr.send();
});

toggleBtn.addEventListener('click', function () {
  setRecording(!recording);
});

chips.addEventListener('click', function (event) {
  var target = event.target;
  if (!target || !target.dataset || !target.dataset.cat) return;
  category = target.dataset.cat;
  var buttons = chips.getElementsByTagName('button');
  for (var i = 0; i < buttons.length; i++) {
    buttons[i].classList.toggle('on', buttons[i] === target);
  }
  applyFilter();
});

q.addEventListener('input', applyFilter);

renderState();
setInterval(poll, 1000);
poll();
</script>
</body>
</html>
""".trim()
}
