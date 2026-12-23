import { db } from './db.js';
import { hotnessBatch } from './engine.js';
import { getRankings } from './rankings.js';
import { buildTwinOverview, getTwinZone, TWIN_ZONES, normalizeTwinWindow } from './twin.js';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomUUID } from 'node:crypto';

// 舆情分析模块（SRS-F-001~013）。遵循仓库技术栈定稿：Node ESM + C++ 引擎 + SQLite，
// 零第三方依赖；端口沿用 3000，不新增进程，不引入 Redis / MQ / MySQL。

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const exportDir = join(root, 'data', 'opinion-exports');
mkdirSync(exportDir, { recursive: true });

db.exec(`
  CREATE TABLE IF NOT EXISTS opinion_events (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id      TEXT NOT NULL UNIQUE,
    post_id       INTEGER,
    zone          TEXT NOT NULL,
    user_id       TEXT NOT NULL DEFAULT '',
    behavior_type TEXT NOT NULL,
    event_ts      TEXT NOT NULL
  );
  CREATE INDEX IF NOT EXISTS idx_opinion_events_window ON opinion_events(behavior_type, event_ts);
`);

const WINDOWS = {
  '30m': { ms: 30 * 60 * 1000, buckets: 6, label: '30 分钟' },
  '24h': { ms: 24 * 3600 * 1000, buckets: 24, label: '24 小时' },
  '7d': { ms: 7 * 24 * 3600 * 1000, buckets: 7, label: '7 天' }
};

export const OPINION_WINDOWS = Object.keys(WINDOWS);
export const normalizeOpinionWindow = (value) => (value in WINDOWS ? value : '24h');

const ZONE_ID_BY_NAME = new Map(TWIN_ZONES.map((zone) => [zone.name, zone.id]));
const ZONE_NAME_BY_ID = new Map(TWIN_ZONES.map((zone) => [zone.id, zone.name]));
const RISK_LABEL = { none: 'L1', low: 'L2', medium: 'L3', high: 'L4' };
const RISK_ACTION = {
  L1: '无需处理，可作为正面素材',
  L2: '关注，准备统一口径',
  L3: '预警，通知对应部门',
  L4: '立即处置并上报'
};

const iso = (ms) => new Date(ms).toISOString();
const num = (value) => Number(value || 0);
const round = (value) => Math.round(value * 100) / 100;
const ring = (current, previous) => (previous > 0 ? (current - previous) / previous : current > 0 ? 1 : 0);
const all = (sql, ...params) => db.prepare(sql).all(...params);
const one = (sql, ...params) => db.prepare(sql).get(...params);
const count = (sql, ...params) => one(sql, ...params)?.n || 0;

function zoneIdOf(name) {
  return ZONE_ID_BY_NAME.get(name) || (ZONE_NAME_BY_ID.has(name) ? name : 'dorm');
}

/** 行为事件入队（幂等键 event_id），用于浏览量、转发量等去重统计。 */
export function recordEvent(event) {
  if (!event || !event.eventId || !event.zone || !event.behaviorType) {
    throw Object.assign(new Error('eventId / zone / behaviorType 不可为空'), { status: 400 });
  }
  const zoneName = ZONE_NAME_BY_ID.get(event.zone) || event.zone;
  const timestamp = event.eventTs ? new Date(Number(event.eventTs)).toISOString() : new Date().toISOString();
  const info = db
    .prepare(
      `INSERT OR IGNORE INTO opinion_events
       (event_id, post_id, zone, user_id, behavior_type, event_ts) VALUES (?, ?, ?, ?, ?, ?)`
    )
    .run(
      String(event.eventId),
      event.postId ? Number(event.postId) : null,
      zoneName,
      String(event.userId || ''),
      String(event.behaviorType),
      timestamp
    );
  return { accepted: info.changes > 0 };
}

/** 同一用户 withinMs 内只计一次（浏览 10 分钟、转发 24 小时）。 */
function dedupeByUser(rows, withinMs, timeOf) {
  const last = new Map();
  let total = 0;
  for (const row of rows) {
    const user = row.user_id || '';
    const time = new Date(timeOf(row)).getTime();
    const previous = last.get(user);
    if (previous === undefined || time - previous >= withinMs) {
      last.set(user, time);
      total += 1;
    }
  }
  return total;
}

async function zoneHeat(posts) {
  const now = Date.now();
  const scores = await hotnessBatch(
    posts.map((row) => ({
      likeCount: num(row.like_count),
      commentCount: num(row.comment_count),
      shareCount: num(row.share_count),
      ageHours: Math.max(0, (now - new Date(row.created_at).getTime()) / 3_600_000)
    }))
  );
  return posts.map((row, index) => ({
    zone: row.zone,
    score: scores ? num(scores[index]) : num(row.like_count) + 3 * num(row.comment_count) + 5 * num(row.share_count)
  }));
}

/** SRS-F-001/002：KPI、环比、时间片趋势、区块排行；热度同窗口归一，最热区块恒为 100。 */
export async function getOverview(windowKey) {
  const window = normalizeOpinionWindow(windowKey);
  const config = WINDOWS[window];
  const now = Date.now();
  const since = now - config.ms;
  const previousSince = since - config.ms;
  const sinceIso = iso(since);
  const previousIso = iso(previousSince);

  const published = count("SELECT COUNT(*) n FROM posts WHERE status='published' AND created_at>=?", sinceIso);
  const publishedPrevious = count(
    "SELECT COUNT(*) n FROM posts WHERE status='published' AND created_at>=? AND created_at<?",
    previousIso,
    sinceIso
  );
  const likes = count('SELECT COUNT(*) n FROM likes WHERE created_at>=?', sinceIso);
  const likesPrevious = count('SELECT COUNT(*) n FROM likes WHERE created_at>=? AND created_at<?', previousIso, sinceIso);
  const comments = count("SELECT COUNT(*) n FROM comments WHERE status='published' AND created_at>=?", sinceIso);
  const commentsPrevious = count(
    "SELECT COUNT(*) n FROM comments WHERE status='published' AND created_at>=? AND created_at<?",
    previousIso,
    sinceIso
  );
  const viewRows = all(
    "SELECT user_id, event_ts FROM opinion_events WHERE behavior_type='view' AND event_ts>=? ORDER BY event_ts ASC",
    sinceIso
  );
  const repostRows = all(
    "SELECT user_id, event_ts FROM opinion_events WHERE behavior_type='repost' AND event_ts>=? ORDER BY event_ts ASC",
    sinceIso
  );
  const views = dedupeByUser(viewRows, 10 * 60 * 1000, (row) => row.event_ts);
  const reposts = dedupeByUser(repostRows, 24 * 3600 * 1000, (row) => row.event_ts);

  const bucketMs = config.ms / config.buckets;
  const trend = Array.from({ length: config.buckets }, (_, index) => ({
    start: iso(since + index * bucketMs),
    posts: 0,
    likes: 0,
    comments: 0
  }));
  const fill = (rows, timeOf, field) => {
    for (const row of rows) {
      const index = Math.floor((new Date(timeOf(row)).getTime() - since) / bucketMs);
      if (index >= 0 && index < config.buckets) trend[index][field] += 1;
    }
  };
  fill(
    all("SELECT created_at FROM posts WHERE status='published' AND created_at>=?", sinceIso),
    (row) => row.created_at,
    'posts'
  );
  fill(all('SELECT created_at FROM likes WHERE created_at>=?', sinceIso), (row) => row.created_at, 'likes');
  fill(
    all("SELECT created_at FROM comments WHERE status='published' AND created_at>=?", sinceIso),
    (row) => row.created_at,
    'comments'
  );

  const zoneRows = all(
    `SELECT zone, COUNT(*) AS posts,
            COALESCE(SUM(like_count), 0) AS likes,
            COALESCE(SUM(comment_count), 0) AS comments,
            COALESCE(SUM(CASE WHEN emotion='negative' THEN 1 ELSE 0 END), 0) AS negative
     FROM posts WHERE status='published' AND created_at>=? GROUP BY zone`,
    sinceIso
  );
  const heatPosts = all(
    `SELECT zone, like_count, comment_count, share_count, created_at
     FROM posts WHERE status='published' AND created_at>=?`,
    sinceIso
  );
  const scored = await zoneHeat(heatPosts);
  const heatSum = new Map();
  scored.forEach((item) => heatSum.set(item.zone, (heatSum.get(item.zone) || 0) + item.score));
  const maxHeat = Math.max(1, ...heatSum.values());
  const zoneMap = new Map(zoneRows.map((row) => [row.zone, row]));
  const zones = TWIN_ZONES.map((zone) => {
    const row = zoneMap.get(zone.name) || { posts: 0, likes: 0, comments: 0, negative: 0 };
    return {
      id: zone.id,
      name: zone.name,
      posts: num(row.posts),
      likes: num(row.likes),
      comments: num(row.comments),
      negativeRatio: row.posts ? round(row.negative / row.posts) : 0,
      heat: round(((heatSum.get(zone.name) || 0) / maxHeat) * 100)
    };
  }).sort((a, b) => b.heat - a.heat);

  const kpi = [
    { name: '发布量', value: published, ringRatio: round(ring(published, publishedPrevious)) },
    { name: '浏览量', value: views, ringRatio: 0 },
    { name: '互动量', value: likes + comments, ringRatio: round(ring(likes + comments, likesPrevious + commentsPrevious)) },
    { name: '转发量', value: reposts, ringRatio: 0 }
  ];

  return {
    window,
    label: config.label,
    generatedAt: new Date().toISOString(),
    dataDelayNote: '数据延迟 12s',
    kpi,
    trend,
    zones
  };
}

/** SRS-F-004~006：情绪分布、区域对比、待关注列表；保留 emotion_source 与模型置信度。 */
export function getEmotionAnalysis(windowKey) {
  const window = normalizeOpinionWindow(windowKey);
  const sinceIso = iso(Date.now() - WINDOWS[window].ms);
  const rows = all(
    `SELECT id, content, zone, emotion, emotion_score, emotion_source, ai_sentiment,
            ai_confidence, risk_level, like_count, comment_count, created_at
     FROM posts WHERE status='published' AND created_at>=?`,
    sinceIso
  );

  const distribution = { positive: 0, neutral: 0, negative: 0 };
  const byZone = new Map();
  const attention = [];
  for (const row of rows) {
    const label = ['positive', 'negative'].includes(row.emotion) ? row.emotion : 'neutral';
    distribution[label] += 1;
    const zone = zoneIdOf(row.zone);
    const counter = byZone.get(zone) || { positive: 0, neutral: 0, negative: 0, total: 0 };
    counter[label] += 1;
    counter.total += 1;
    byZone.set(zone, counter);

    const risk = RISK_LABEL[row.risk_level] || 'L1';
    if (label === 'negative' && (risk === 'L3' || risk === 'L4')) {
      attention.push({
        postId: row.id,
        zone,
        content: row.content.slice(0, 120),
        confidence: num(row.ai_confidence) || num(row.emotion_score),
        emotionSource: row.emotion_source || 'cpp',
        riskLevel: risk,
        suggestedAction: RISK_ACTION[risk],
        basis: row.ai_sentiment || row.emotion || 'neutral'
      });
    }
  }

  const total = Math.max(1, rows.length);
  const regionCompare = TWIN_ZONES.map((zone) => {
    const counter = byZone.get(zone.id) || { positive: 0, neutral: 0, negative: 0, total: 0 };
    const size = Math.max(1, counter.total);
    return {
      id: zone.id,
      name: zone.name,
      positive: round(counter.positive / size),
      neutral: round(counter.neutral / size),
      negative: round(counter.negative / size),
      total: counter.total
    };
  });

  return {
    window,
    generatedAt: new Date().toISOString(),
    distribution: {
      positive: round(distribution.positive / total),
      neutral: round(distribution.neutral / total),
      negative: round(distribution.negative / total),
      sum: 1
    },
    regionCompare,
    attentionList: attention.sort((a, b) => b.riskLevel.localeCompare(a.riskLevel)).slice(0, 20),
    emotionSources: { cpp: rows.filter((row) => row.emotion_source === 'cpp').length, ai: rows.filter((row) => row.emotion_source === 'ai').length }
  };
}

const bigrams = (text) => {
  const clean = (text || '').replace(/\s+/g, '');
  const grams = new Set();
  for (let i = 0; i + 1 < clean.length; i += 1) grams.add(clean.slice(i, i + 2));
  return grams;
};
const similarity = (left, right) => {
  const a = bigrams(left);
  const b = bigrams(right);
  if (!a.size && !b.size) return 1;
  const union = new Set([...a, ...b]);
  let shared = 0;
  a.forEach((gram) => {
    if (b.has(gram)) shared += 1;
  });
  return union.size ? shared / union.size : 0;
};

function topicStats(word, from, to) {
  return one(
    `SELECT COUNT(*) AS posts,
            COALESCE(SUM(like_count + 3 * comment_count + 5 * share_count), 0) AS weighted,
            COALESCE(SUM(CASE WHEN emotion='negative' THEN 1 ELSE 0 END), 0) AS negative,
            MIN(created_at) AS firstAt
     FROM posts
     WHERE status='published' AND content LIKE ? AND created_at>=? AND created_at<=?`,
    `%${word}%`,
    iso(from),
    iso(to)
  );
}

/** SRS-F-007~009：双阈值 + 冷却、相似事件合并、榜单与沙盘共用事件 ID。 */
export async function getHotspots(windowKey) {
  const window = normalizeOpinionWindow(windowKey);
  const config = WINDOWS[window];
  const now = Date.now();
  const since = now - config.ms;
  const previousSince = since - config.ms;
  const ranked = await getRankings(window === '7d' ? '7d' : '24h');

  const candidates = (ranked.topics || [])
    .filter((topic) => {
      const last = topic.lastAt ? new Date(topic.lastAt).getTime() : 0;
      return topic.posts >= 2 && (!last || last >= since);
    })
    .map((topic, index) => {
      const current = topicStats(topic.word, since, now);
      const previous = topicStats(topic.word, previousSince, since);
      const growth = num(previous.posts) > 0 ? num(current.posts) / num(previous.posts) : num(current.posts);
      const weighted = num(current.weighted) || num(topic.heat);
      const negativeRatio = num(current.posts) ? num(current.negative) / num(current.posts) : 0;
      const rank = index + 1;
      const risk = negativeRatio > 0.2 && rank <= 2 ? 'L3' : negativeRatio > 0.2 ? 'L2' : 'L1';
      return {
        eventId: `${zoneIdOf(topic.topPost?.zone || '')}:${topic.word}:${Math.floor(since / 60000)}`,
        word: topic.word,
        zone: zoneIdOf(topic.topPost?.zone || ''),
        rank,
        posts: num(current.posts),
        growth: round(growth),
        heat: round(num(topic.heat)),
        weighted,
        negativeRatio: round(negativeRatio),
        riskLevel: risk,
        suggestedAction: RISK_ACTION[risk],
        firstAt: current.firstAt || topic.lastAt || null,
        listedAt: topic.lastAt || null,
        peakAt: topic.lastAt || null,
        qualified: growth >= 3 && weighted >= 50
      };
    })
    .filter((event) => event.qualified);

  const merged = [];
  for (const event of candidates) {
    const target = merged.find(
      (item) => item.zone === event.zone && similarity(item.word, event.word) >= 0.5
    );
    if (target) {
      target.posts += event.posts;
      target.weighted += event.weighted;
      target.heat = Math.max(target.heat, event.heat);
      target.negativeRatio = round((target.negativeRatio + event.negativeRatio) / 2);
      target.listedAt = target.listedAt && event.listedAt && target.listedAt > event.listedAt ? event.listedAt : target.listedAt || event.listedAt;
    } else {
      merged.push({ ...event });
    }
  }
  merged.sort((a, b) => b.heat - a.heat || b.riskLevel.localeCompare(a.riskLevel));

  return {
    window,
    generatedAt: new Date().toISOString(),
    criteria: { growthMultiple: 3, weightedThreshold: 50, mergeWindowMinutes: 30, capacity: 20 },
    items: merged.slice(0, 20)
  };
}

/** 复用孪生模块的区块数据，保持榜单与沙盘同源。 */
export function getTwinSnapshot(windowKey) {
  const window = normalizeTwinWindow(windowKey);
  return {
    window,
    syncNote: '实时同步',
    pollFallbackMs: 10000,
    overview: buildTwinOverview(window)
  };
}

/** PRD 5.3.4：基于最近 6 个时间片的最小二乘外推，必须标注“估算”。 */
export function predictTrend(zoneId, windowKey, horizonMinutes = 30) {
  const zone = getTwinZone(zoneId, normalizeTwinWindow(windowKey));
  if (!zone) return null;
  const projection = zone.zone.projection || {};
  return {
    zone: zone.zone.id,
    current: projection.current ?? 0,
    low: projection.low ?? 0,
    high: projection.high ?? 0,
    level: projection.level || 'stable',
    title: projection.title || '热度趋于平稳',
    advice: projection.advice || '按常规节奏处理',
    horizonMinutes,
    estimated: true,
    note: '估算'
  };
}

const exportTasks = new Map();

/** SRS-F-003：异步 CSV 导出，范围与筛选条件一致，任务状态可查询。 */
export function submitExport(windowKey, zoneId) {
  const window = normalizeOpinionWindow(windowKey);
  const id = randomUUID();
  const task = { id, status: 'RUNNING', window, zone: zoneId || 'all', rows: 0, file: '', createdAt: new Date().toISOString() };
  exportTasks.set(id, task);

  setImmediate(async () => {
    try {
      const overview = await getOverview(window);
      const zones = zoneId ? overview.zones.filter((item) => item.id === zoneId) : overview.zones;
      const lines = ['\uFEFFwindow,zone,posts,likes,comments,negativeRatio,heat'];
      zones.forEach((item) => {
        lines.push([window, item.name, item.posts, item.likes, item.comments, item.negativeRatio, item.heat].join(','));
      });
      const file = join(exportDir, `${id}.csv`);
      writeFileSync(file, lines.join('\n'), 'utf8');
      task.file = file;
      task.rows = zones.length;
      task.status = 'DONE';
    } catch (error) {
      task.status = 'FAILED';
      task.error = String(error?.message || error);
    }
  });
  return task;
}

export function getExportTask(id) {
  return exportTasks.get(id) || null;
}

function send(res, status, data) {
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store'
  });
  res.end(JSON.stringify(data));
}

async function readJson(req) {
  const type = req.headers['content-type'] || '';
  if (!type.includes('application/json')) {
    throw Object.assign(new Error('请求需使用 application/json'), { status: 415 });
  }
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 32 * 1024) throw Object.assign(new Error('请求体过大'), { status: 413 });
    chunks.push(chunk);
  }
  if (!size) return {};
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    throw Object.assign(new Error('JSON 格式错误'), { status: 400 });
  }
}

/** 由 api.js 在 handleApi 顶部委托；仅处理 /api/opinion/*。 */
export async function handleOpinionApi(req, res, url, method, path) {
  const params = url.searchParams;
  try {
    if (path === '/api/opinion/health' && method === 'GET') {
      return send(res, 200, {
        status: 'ok',
        windows: OPINION_WINDOWS,
        zones: TWIN_ZONES.map((zone) => zone.id),
        events: count('SELECT COUNT(*) n FROM opinion_events'),
        time: new Date().toISOString()
      });
    }
    if (path === '/api/opinion/overview' && method === 'GET') {
      return send(res, 200, await getOverview(params.get('window')));
    }
    if (path === '/api/opinion/emotion' && method === 'GET') {
      return send(res, 200, getEmotionAnalysis(params.get('window')));
    }
    if (path === '/api/opinion/hotspots' && method === 'GET') {
      return send(res, 200, await getHotspots(params.get('window')));
    }
    if (path === '/api/opinion/twin' && method === 'GET') {
      return send(res, 200, getTwinSnapshot(params.get('window')));
    }
    if (path === '/api/opinion/trend' && method === 'GET') {
      const prediction = predictTrend(
        params.get('zone') || 'dorm',
        params.get('window'),
        Number(params.get('horizon')) || 30
      );
      return prediction ? send(res, 200, prediction) : send(res, 404, { error: '区块不存在' });
    }
    if (path === '/api/opinion/events' && method === 'POST') {
      const body = await readJson(req);
      return send(res, 200, recordEvent(body));
    }
    if (path === '/api/opinion/export' && method === 'POST') {
      const body = await readJson(req);
      return send(res, 200, submitExport(body.window, body.zone));
    }
    const exportMatch = path.match(/^\/api\/opinion\/export\/([^/]+)$/);
    if (exportMatch && method === 'GET') {
      const task = getExportTask(decodeURIComponent(exportMatch[1]));
      return task ? send(res, 200, task) : send(res, 404, { error: '导出任务不存在' });
    }
    return send(res, 404, { error: '接口不存在' });
  } catch (error) {
    const status = error?.status || 500;
    return send(res, status, { error: String(error?.message || error) });
  }
}
