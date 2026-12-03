# 需求：度量服务导出 CSV，供基线工具直接消费

## 背景

`metrics-service` 已经能记录部署与缺陷、算出四个指标。但 `baseline-kit` 的 `compare.py` 只认 CSV，
现在要在服务里看一眼、再到脚本里对一遍，得手工导数据。

结果是两条数据线各自成立，却没法互相验证。而"两个来源必须对得上"正是这套基线方法的前提。

## 需求

服务提供两个导出端点，产出的文件列名与 `baseline-kit` 的要求**逐字一致**，下载后不改一行就能喂给 `compare.py`。

| 端点 | 列名 | 对应 baseline-kit 的文件 |
|---|---|---|
| `GET /api/export/failures.csv` | `promotion_id,service,failed` | `failures.csv` |
| `GET /api/export/defects.csv` | `defect_id,service,found_stage,first_seen` | `defects.csv` |

两个端点都支持 `days` 参数，默认 84，与 `/api/metrics` 保持同一时间窗。

## 验收判据

1. 两个端点的列名与上表**完全一致**，顺序也对，大小写不能变
2. `failed` 输出 `0` / `1`，不是 `true` / `false`；`found_stage` 输出 `pre` / `post`
3. 没有数据时返回只有表头的文件，HTTP 200，不是 404
4. 内容为 UTF-8，带 BOM（Excel 直接打开不乱码），Python 用 `utf-8-sig` 读无碍
5. `days` 越界（≤0 或 >3650）返回 400
6. 导出结果与 `/api/metrics` 的口径一致：同一窗口下，导出文件算出的数与接口给的数相同

## 明确不做

- 不做完整的数据库导出（只导这两个文件需要的列）
- 不做分页（一次导出整个窗口）
- 不做鉴权增强（当前服务只监听本机）

## 为什么这个功能值得先做

它把闭环补上了最后一段：服务写事件 → 导出 CSV → `compare.py` 交叉验证 → 差异超阈值就回查口径。

没有这段，服务和基线工具是两套东西；有了这段，服务产出的数可以直接进基线表。
