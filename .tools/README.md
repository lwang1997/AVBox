# 本地门禁脚本

2026-11-30 按 AGENTS.md / SKILL.md 的口径重建（原作者未入库原版，数字以本仓库当前状态为准）。

交付前手动运行：

| 脚本 | 作用 | 基线 |
|---|---|---|
| `ui_layer_gate.py` | `ui/**` 里含 `@Composable` 的文件禁止 import `api/base/data/sourcedata/net` | `ui_layer_baseline.json`：19 文件 / 32 处，只降不升 |
| `null_assert_gate.py` | 禁止裸 `!!`（判定域 `src/main` + Chaquopy，测试不在域内） | 0 |
| `i18n_gate.py` | `ui/**` 禁止中文字符串字面量（`// i18n: keep` 行级豁免） | 0 |
| `udf_gate.py` | UDF 硬禁令：EventBus、`@Suppress("UNUSED_EXPRESSION")`、`override var`、`App.setVodInfo/getVodInfo`、ui 内 `scheduler.set*/mark*` | 0 |
| `pkg_cycles.py` | 包级 import 环（只看 import 行，FQN 调用不可见） | `pkg_cycles_baseline.json`：5 个环簇 |
| `compose_percent_gate.py` | compose 资源里含 `%%` 的 key 不得被裸 `stringResource(...)` 调用（CMP 不还原 `%%`，须走 `stringResourceEscaped`） | 0 |

```bash
python3 .tools/ui_layer_gate.py
python3 .tools/null_assert_gate.py
python3 .tools/i18n_gate.py
python3 .tools/udf_gate.py
python3 .tools/pkg_cycles.py
python3 .tools/compose_percent_gate.py
```

维护：

- 修完存量问题后执行 `python3 .tools/<gate>.py --update` 下调基线；`ui_layer_gate` / `pkg_cycles` 默认拒绝上调。
- 新增命中或新增包环即失败。
- `playstate_gate`（PlayState 单一真源）尚未重建，判据缺失；`scc_full`（FQN 口径）同样未建。
