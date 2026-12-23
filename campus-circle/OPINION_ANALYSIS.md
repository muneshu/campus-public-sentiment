# 舆情分析模块（贡献说明）

本目录中的 `src/opinion.js`、`scripts/smoke-opinion.mjs` 与 `OPINION_ANALYSIS.md` 为本人负责的舆情分析子系统实现，对应 SRS-F-001~013。已按仓库《技术栈定稿》重写为 Node.js ESM + C++ 引擎 + SQLite 单库形态，不新增进程、端口或第三方依赖。

## 遵循的仓库约定

- 区块 ID 使用 `dorm / teach / library / canteen / field`，与孪生模块一致。
- 统计窗口固定 `30m / 24h / 7d`，分别切 `6 / 24 / 7` 个时间片；非法窗口回退 `24h`。
- 热度在同一窗口内归一化，最热区块恒为 100，不引入绝对量纲。
- 情绪保留 `emotion_source`（AI 优先、C++ 词典兜底），输出 `confidence` 与判定依据。
- 预警沿用仓库口径：排名 ≤2 且动态数 ≥2 且负面占比 >20%。
- 态势推演取最近 6 个时间片最小二乘外推，结果标注“估算”。
- 复用 `engine.js` / `rankings.js` / `twin.js` 已有能力，不重复造轮子；榜单与沙盘同源。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/opinion/health` | 模块健康、窗口与区块字典 |
| GET | `/api/opinion/overview?window=24h` | KPI、环比、时间片趋势、区块排行（F-001/002） |
| GET | `/api/opinion/emotion?window=24h` | 情绪分布、区域对比、待关注列表（F-004~006） |
| GET | `/api/opinion/hotspots?window=24h` | 双阈值热点、事件合并、榜单（F-007~009） |
| GET | `/api/opinion/twin?window=30m` | 复用孪生快照，保证同源（F-009） |
| GET | `/api/opinion/trend?zone=dorm&window=30m` | 态势推演，标注估算 |
| POST | `/api/opinion/events` | 行为事件入队，`event_id` 幂等（F-002 去重口径） |
| POST | `/api/opinion/export` | 异步 CSV 导出任务（F-003） |
| GET | `/api/opinion/export/{id}` | 导出任务状态 |

## 验证

启动主服务后执行：

```powershell
node scripts/smoke-opinion.mjs
```

共 20 项黑盒断言，覆盖窗口回退、时间片数量、热度归一、emotion_source、双阈值、同源孪生、推演标注、事件幂等与导出任务。
