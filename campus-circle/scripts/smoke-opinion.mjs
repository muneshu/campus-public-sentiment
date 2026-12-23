// 舆情分析模块冒烟测试：需先启动 node server.js（默认 http://localhost:3000）。
// 仅使用 Node 内置 fetch / assert，遵循仓库“零第三方依赖”约定。
import assert from 'node:assert/strict';

const BASE = process.env.BASE_URL || 'http://localhost:3000';
let passed = 0;

async function call(path, options = {}) {
  const response = await fetch(`${BASE}${path}`, {
    ...options,
    headers: { 'Content-Type': 'application/json', ...(options.headers || {}) }
  });
  const body = await response.json();
  assert.equal(response.status, 200, `${path} 返回 ${response.status}: ${JSON.stringify(body)}`);
  return body;
}

function check(name, condition) {
  assert.ok(condition, name);
  passed += 1;
  console.log(`  ok - ${name}`);
}

const health = await call('/api/opinion/health');
check('health: windows 为 30m/24h/7d', health.windows.join(',') === '30m,24h,7d');
check('health: 区块 ID 符合定稿', health.zones.join(',') === 'dorm,teach,library,canteen,field');

const overview = await call('/api/opinion/overview?window=24h');
check('overview: KPI 四项', overview.kpi.length === 4);
check('overview: 24 个时间片', overview.trend.length === 24);
check('overview: 热度归一最高为 100', Math.max(...overview.zones.map((z) => z.heat)) === 100);
check('overview: 含数据延迟标注', overview.dataDelayNote === '数据延迟 12s');

const overview30 = await call('/api/opinion/overview?window=30m');
check('overview: 30m 切 6 个时间片', overview30.trend.length === 6);
const fallback = await call('/api/opinion/overview?window=bad');
check('overview: 非法窗口回退 24h', fallback.window === '24h');

const emotion = await call('/api/opinion/emotion?window=24h');
check('emotion: 占比之和为 1', emotion.distribution.sum === 1);
check('emotion: 保留 emotion_source 统计', typeof emotion.emotionSources.cpp === 'number');
check('emotion: 待关注列表不含非负面', emotion.attentionList.every((item) => item.riskLevel === 'L3' || item.riskLevel === 'L4'));

const hotspots = await call('/api/opinion/hotspots?window=24h');
check('hotspots: 双阈值参数符合 SRS', hotspots.criteria.growthMultiple === 3 && hotspots.criteria.weightedThreshold === 50);
check('hotspots: 榜单容量 20', hotspots.items.length <= 20);

const twin = await call('/api/opinion/twin?window=30m');
check('twin: 与现有孪生模块同源', twin.overview && Array.isArray(twin.overview.zones));
check('twin: 同步状态标识', twin.syncNote === '实时同步');

const trend = await call('/api/opinion/trend?zone=dorm&window=30m');
check('trend: 推算结果标注估算', trend.estimated === true && trend.note === '估算');
check('trend: 区间下界不超过上界', trend.low <= trend.high);

const event = await call('/api/opinion/events', {
  method: 'POST',
  body: JSON.stringify({
    eventId: `smoke-${Date.now()}`,
    zone: 'dorm',
    behaviorType: 'view',
    userId: 'smoke-user'
  })
});
check('events: 行为事件可入队', event.accepted === true);

const task = await call('/api/opinion/export', {
  method: 'POST',
  body: JSON.stringify({ window: '24h' })
});
check('export: 任务已创建', task.status === 'RUNNING' || task.status === 'DONE');
await new Promise((resolve) => setTimeout(resolve, 300));
const done = await call(`/api/opinion/export/${task.id}`);
check('export: 任务完成且行数一致', done.status === 'DONE' && done.rows === overview.zones.length);

console.log(`\n舆情分析模块冒烟测试通过：${passed} 项`);
