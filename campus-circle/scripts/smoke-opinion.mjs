// 舆情分析模块冒烟测试：需先启动 node server.js（默认 http://localhost:3000）。
// 仅使用 Node 内置 fetch / assert，遵循仓库“零第三方依赖”约定。
// 建议先执行 node scripts/seed-opinion-demo.mjs 生成近 24 小时演示数据，再运行本脚本。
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
check(
  'health: 五区块已映射到孪生楼栋',
  health.twinZones?.dorm?.id === 'dorm-songyuan' &&
    health.twinZones?.teach?.id === 'boxue-1' &&
    health.twinZones?.library?.id === 'library' &&
    health.twinZones?.canteen?.id === 'canteen-3' &&
    health.twinZones?.field?.id === 'sports-field'
);
check('health: 模块版本与引擎状态', health.module === 'opinion-analysis' && health.engine.ready === true);

const overview = await call('/api/opinion/overview?window=24h');
check('overview: KPI 四项', overview.kpi.length === 4);
check('overview: KPI 含环比字段', overview.kpi.every((item) => item.delta === null || typeof item.delta === 'number'));
check('overview: 24 个时间片', overview.trend.length === 24);
check('overview: 热度归一最高为 100', Math.max(...overview.allZones.map((z) => z.heat)) === 100);
check('overview: 含数据延迟标注', overview.dataDelayNote === '数据延迟 12s');
check('overview: 分区合计与总数一致', overview.zones.reduce((sum, z) => sum + z.posts, 0) === overview.totals.posts);
check('overview: 峰值字段结构', overview.peak === null || (typeof overview.peak.posts === 'number' && typeof overview.peak.label === 'string'));

const overviewDorm = await call('/api/opinion/overview?window=24h&zone=dorm');
check('overview: 区域筛选只返回目标区块', overviewDorm.zones.length === 1 && overviewDorm.zones[0].id === 'dorm');
check('overview: 区域筛选不影响全局口径', overviewDorm.totals.posts === overview.totals.posts && overviewDorm.allZones.length === 5);
check('overview: 区域筛选作用于趋势', overviewDorm.trend.reduce((sum, b) => sum + b.posts, 0) === overviewDorm.zones[0].posts);

const overview30 = await call('/api/opinion/overview?window=30m');
check('overview: 30m 切 6 个时间片', overview30.trend.length === 6);
const fallback = await call('/api/opinion/overview?window=bad');
check('overview: 非法窗口回退 24h', fallback.window === '24h');

const emotion = await call('/api/opinion/emotion?window=24h');
check('emotion: 占比之和为 1', emotion.distribution.sum === 1);
check('emotion: 保留 emotion_source 统计', typeof emotion.emotionSources.cpp === 'number');
check('emotion: 区域对比覆盖五个区块', emotion.regionCompare.length === 5);
check(
  'emotion: 待关注列表只含负面内容（L2~L4）',
  emotion.attentionList.every((item) => ['L2', 'L3', 'L4'].includes(item.riskLevel) && typeof item.content === 'string')
);
check(
  'emotion: 待关注条目含判定依据与建议处置',
  emotion.attentionList.every((item) => item.basis && typeof item.basis.ruleRisk === 'string' && typeof item.suggestedAction === 'string')
);
check('emotion: AI 语义统计结构完整', Array.isArray(emotion.ai.topics) && typeof emotion.ai.coverage === 'number');

const hotspots = await call('/api/opinion/hotspots?window=24h');
check('hotspots: 双阈值参数符合 SRS', hotspots.criteria.growthMultiple === 3 && hotspots.criteria.weightedThreshold === 50);
check('hotspots: 冷却合并与容量参数', hotspots.criteria.mergeWindowMinutes === 30 && hotspots.criteria.capacity === 20);
check('hotspots: 榜单容量 20', hotspots.items.length <= 20);
check(
  'hotspots: 入榜事件均满足双阈值',
  hotspots.items.every((item) => item.posts >= 2 && item.weighted >= 50 && item.growthMultiple >= 3)
);
check(
  'hotspots: 条目含热度/风险/处置与时间线',
  hotspots.items.every(
    (item) =>
      item.heat >= 1 &&
      item.heat <= 100 &&
      ['L1', 'L2', 'L3', 'L4'].includes(item.riskLevel) &&
      typeof item.suggestedAction === 'string' &&
      Boolean(item.firstAt && item.listedAt && item.peakAt)
  )
);
check('hotspots: 按排名与热度降序', hotspots.items.every((item, index) => item.rank === index + 1 && (index === 0 || hotspots.items[index - 1].heat >= item.heat)));
check(
  'hotspots: 条目携带孪生楼栋与热点定位深链',
  hotspots.items.every(
    (item) =>
      Boolean(item.twinZoneId && item.twinZoneName && item.twinHref) &&
      item.twinHref.startsWith('#twin?') &&
      item.twinHref.includes(`zone=${encodeURIComponent(item.twinZoneId)}`) &&
      item.twinHref.includes(`topic=${encodeURIComponent(item.word)}`)
  )
);

const zoneDetail = await call('/api/opinion/zone/dorm?window=24h');
check('zone: 区块切片含热度与趋势', zoneDetail.zone.id === 'dorm' && zoneDetail.trend.length === 24 && typeof zoneDetail.zone.heat === 'number');
check('zone: 切片携带孪生代表楼栋', zoneDetail.zone.twinZoneId === 'dorm-songyuan' && zoneDetail.zone.twinZoneName === '松苑宿舍楼');
const twinZone = await call('/api/twin/zones/dorm-songyuan?window=24h');
check('zone: 孪生楼栋详情接口可联动定位', twinZone.zone?.id === 'dorm-songyuan' && Array.isArray(twinZone.posts));
check('zone: 切片包含高互动动态与热点', Array.isArray(zoneDetail.posts) && Array.isArray(zoneDetail.hotspots) && Array.isArray(zoneDetail.attentionList));
const zoneMissing = await fetch(`${BASE}/api/opinion/zone/unknown?window=24h`);
check('zone: 未知区块返回 404', zoneMissing.status === 404);

const twin = await call('/api/opinion/twin?window=30m');
check('twin: 与现有孪生模块同源', twin.overview && Array.isArray(twin.overview.zones));
check('twin: 同步状态标识', twin.syncNote === '实时同步');
check('twin: 返回五区块到楼栋的桥接映射', twin.zoneBridge?.canteen?.twinZoneId === 'canteen-3');

const trend = await call('/api/opinion/trend?zone=dorm&window=30m');
check('trend: 推算结果标注估算', trend.estimated === true && trend.note === '估算');
check('trend: 区间下界不超过上界', trend.low <= trend.high);

const eventId = `smoke-${Date.now()}`;
const event = await call('/api/opinion/events', {
  method: 'POST',
  body: JSON.stringify({ eventId, zone: 'dorm', behaviorType: 'view', userId: 'smoke-user' })
});
check('events: 行为事件可入队', event.accepted === true);
const duplicate = await call('/api/opinion/events', {
  method: 'POST',
  body: JSON.stringify({ eventId, zone: 'dorm', behaviorType: 'view', userId: 'smoke-user' })
});
check('events: eventId 幂等去重', duplicate.accepted === false);
const badEvent = await fetch(`${BASE}/api/opinion/events`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ eventId: `bad-${Date.now()}`, zone: 'dorm', behaviorType: 'unknown' })
});
check('events: 非法行为类型返回 400', badEvent.status === 400);

const task = await call('/api/opinion/export', {
  method: 'POST',
  body: JSON.stringify({ window: '24h' })
});
check('export: 任务已创建', task.status === 'RUNNING' || task.status === 'DONE');
await new Promise((resolve) => setTimeout(resolve, 300));
const done = await call(`/api/opinion/export/${task.id}`);
check('export: 任务完成且行数一致', done.status === 'DONE' && done.rows === overview.zones.length);
check('export: 返回下载地址且不暴露本地路径', typeof done.downloadUrl === 'string' && done.downloadUrl.includes('/download') && done.file === undefined);
const csvResponse = await fetch(`${BASE}${done.downloadUrl}`);
const csvText = await csvResponse.text();
check('export: CSV 可下载且含表头', csvResponse.status === 200 && csvResponse.headers.get('content-type')?.includes('text/csv') && csvText.includes('统计窗口,区块,发布量'));
const zoneTask = await call('/api/opinion/export', {
  method: 'POST',
  body: JSON.stringify({ window: '7d', zone: 'dorm' })
});
await new Promise((resolve) => setTimeout(resolve, 300));
const zoneDone = await call(`/api/opinion/export/${zoneTask.id}`);
check('export: 区域筛选导出只含一个区块', zoneDone.status === 'DONE' && zoneDone.rows === 1);

const html = await (await fetch(`${BASE}/`)).text();
const js = await (await fetch(`${BASE}/analytics.js`)).text();
check('frontend: 舆情分析视图已挂载', html.includes('data-view="analytics"') && html.includes('op-kpis') && html.includes('舆情分析'));
check('frontend: 前端调用舆情分析接口', js.includes('/api/opinion/overview') && js.includes('/api/opinion/emotion') && js.includes('/api/opinion/hotspots'));
check('frontend: 含区块下钻与导出交互', js.includes('/api/opinion/zone/') && js.includes('/api/opinion/export'));
const twinJs = await (await fetch(`${BASE}/twin.js`)).text();
const routerJs = await (await fetch(`${BASE}/router.js`)).text();
check(
  'frontend: 热点榜单深链携带楼栋与热点参数',
  js.includes('twinHref') && js.includes("params.set('zone'") && js.includes("params.set('topic'")
);
check(
  'frontend: 路由把参数交给孪生视图并定位楼栋',
  routerJs.includes('applyQuery') && twinJs.includes('twFocusBar') && twinJs.includes('applyPendingFocus') && twinJs.includes('LEGACY_ZONE_IDS')
);
const redirect = await (await fetch(`${BASE}/analytics.html`)).text();
check('frontend: analytics.html 兼容跳转保留', redirect.includes('/#analytics'));

console.log(`\n舆情分析模块冒烟测试通过：${passed} 项`);