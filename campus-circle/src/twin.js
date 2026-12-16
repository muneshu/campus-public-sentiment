import { db } from './db.js';
import { engineStatus } from './engine.js';
import { aiStatus } from './ai.js';

const WINDOWS = {
  '30m': { ms: 30 * 60 * 1000, buckets: 6, label: '30 分钟', horizon: '未来 30 / 60 分钟' },
  '24h': { ms: 24 * 3600 * 1000, buckets: 24, label: '24 小时', horizon: '未来 30 / 60 分钟' },
  '7d': { ms: 7 * 24 * 3600 * 1000, buckets: 7, label: '7 天', horizon: '未来 1 / 2 天' }
};

export const TWIN_WINDOWS = Object.keys(WINDOWS);
export const normalizeTwinWindow = (value) => (value in WINDOWS ? value : '24h');

export const TWIN_ZONES = [
  { id: 'dorm', name: '宿舍区', short: '宿舍' },
  { id: 'teach', name: '教学楼 A', short: '教学' },
  { id: 'library', name: '图书馆', short: '图书馆' },
  { id: 'canteen', name: '第三食堂', short: '食堂' },
  { id: 'field', name: '操场', short: '操场' }
];

const ZONE_BY_NAME = new Map(TWIN_ZONES.map((zone) => [zone.name, zone]));
const ZONE_BY_ID = new Map(TWIN_ZONES.map((zone) => [zone.id, zone]));

const pad = (value) => String(value).padStart(2, '0');
const pct = (value) => Math.round(value * 1000) / 10;

const interactionWeight = (row) =>
  3 + 3 * Number(row.comment_count || 0) + Number(row.like_count || 0) + 5 * Number(row.share_count || 0);

function sentimentOf(row) {
  return row.emotion === 'positive' || row.emotion === 'negative' ? row.emotion : 'neutral';
}

function labelFor(stamp, windowKey) {
  const date = new Date(stamp);
  if (windowKey === '7d') return `${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
  if (windowKey === '24h') return `${pad(date.getHours())}:00`;
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function alignCurrentStart(now, windowKey) {
  if (windowKey === '30m') {
    const step = 5 * 60 * 1000;
    return Math.floor(now / step) * step;
  }
  const date = new Date(now);
  if (windowKey === '24h') date.setMinutes(0, 0, 0);
  else date.setHours(0, 0, 0, 0);
  return date.getTime();
}

function windowStart(now, windowKey) {
  const cfg = WINDOWS[windowKey];
  const bucketMs = cfg.ms / cfg.buckets;
  return alignCurrentStart(now, windowKey) - (cfg.buckets - 1) * bucketMs;
}

function previousTotals(windowKey) {
  const cfg = WINDOWS[windowKey];
  const bucketMs = cfg.ms / cfg.buckets;
  const currentStart = windowStart(Date.now(), windowKey);
  const rows = db
    .prepare(
      `SELECT zone, like_count, comment_count, share_count
       FROM posts
       WHERE status != 'rejected' AND created_at >= ? AND created_at < ?`
    )
    .all(new Date(currentStart - cfg.buckets * bucketMs).toISOString(), new Date(currentStart).toISOString());

  const totals = new Map(TWIN_ZONES.map((zone) => [zone.id, 0]));
  rows.forEach((row) => {
    const zone = ZONE_BY_NAME.get(row.zone);
    if (!zone) return;
    totals.set(zone.id, totals.get(zone.id) + interactionWeight(row));
  });
  return totals;
}

function deltaPct(current, previous) {
  if (previous <= 0) return current > 0 ? null : 0;
  return Math.round(((current - previous) / previous) * 100);
}

function emptyZoneBucket() {
  return { posts: 0, weight: 0, sentiment: { positive: 0, neutral: 0, negative: 0 } };
}

function dotOffset(id) {
  const fx = Math.abs(Math.sin(id * 12.9898) * 43758.5453) % 1;
  const fy = Math.abs(Math.sin(id * 78.233) * 12345.6789) % 1;
  return { x: 0.22 + fx * 0.56, y: 0.26 + fy * 0.48 };
}

function adviceFor(zone, hotspot) {
  const topic = hotspot?.topic || '';
  if (topic === '后勤报修' || ['dorm', 'library', 'teach'].includes(zone.id)) {
    return '建议联系后勤确认恢复时间与处理进度';
  }
  if (zone.id === 'canteen') return '建议核对菜品价格与分量反馈，给出统一说明';
  if (zone.id === 'field') return '建议关注夜间活动秩序与场地安全';
  return '建议安排专人跟进高互动动态';
}

function bucketRank(bucket, zoneId) {
  const order = TWIN_ZONES.map((zone) => ({
    id: zone.id,
    heat: bucket.zones[zone.id]?.heat || 0
  })).sort((a, b) => b.heat - a.heat);
  return order.findIndex((item) => item.id === zoneId) + 1;
}

function project(trend, currentHeat, windowKey, negativeRatio) {
  const cfg = WINDOWS[windowKey];
  const recent = trend.slice(-6).map((item) => item.heat);
  const count = recent.length;
  let slope = 0;

  if (count >= 2) {
    const meanX = (count - 1) / 2;
    const meanY = recent.reduce((sum, value) => sum + value, 0) / count;
    let numerator = 0;
    let denominator = 0;
    recent.forEach((value, index) => {
      numerator += (index - meanX) * (value - meanY);
      denominator += (index - meanX) ** 2;
    });
    slope = denominator ? numerator / denominator : 0;
  }

  const steps30 = windowKey === '30m' ? 6 : windowKey === '24h' ? 0.5 : 1;
  const steps60 = steps30 * 2;
  const at30 = Math.max(0, Math.min(100, currentHeat + slope * steps30));
  const at60 = Math.max(0, Math.min(100, currentHeat + slope * steps60));
  const deltas = recent.slice(1).map((value, index) => value - recent[index]);
  const variance = deltas.reduce((sum, value) => sum + value * value, 0) / Math.max(1, deltas.length);
  const volatility = Math.max(4, Math.round(Math.sqrt(variance)));
  const low = Math.max(0, Math.round(Math.min(at30, at60) - volatility));
  const high = Math.min(100, Math.round(Math.max(at30, at60) + volatility));

  let level = 'stable';
  let title = '热度趋于平稳';
  let advice = '按常规节奏处理';
  if (high > 85 && negativeRatio > 0.15) {
    level = 'high';
    title = '扩散风险较高';
    advice = '通知对应部门，准备统一回应';
  } else if (high >= 60) {
    level = 'medium';
    title = '热度可能继续上升';
    advice = '持续观察，30 分钟后复看';
  } else if (low < currentHeat - 10) {
    level = 'cool';
    title = '热度正在回落';
    advice = '转入常规回应，整理复盘';
  }

  return {
    current: currentHeat,
    low,
    high,
    level,
    title,
    advice,
    slope: Number(slope.toFixed(2)),
    horizon: cfg.horizon,
    estimated: true
  };
}

export function buildTwinOverview(windowKey) {
  const cfg = WINDOWS[windowKey];
  const now = Date.now();
  const bucketMs = cfg.ms / cfg.buckets;
  const start = windowStart(now, windowKey);
  const previous = previousTotals(windowKey);

  const timeline = Array.from({ length: cfg.buckets }, (_, index) => {
    const stamp = start + index * bucketMs;
    return {
      index,
      label: labelFor(stamp, windowKey),
      start: new Date(stamp).toISOString(),
      end: new Date(stamp + bucketMs).toISOString(),
      total: 0,
      negative: 0,
      zones: Object.fromEntries(TWIN_ZONES.map((zone) => [zone.id, emptyZoneBucket()]))
    };
  });

  const aggregates = new Map(
    TWIN_ZONES.map((zone) => [
      zone.id,
      {
        posts: 0,
        likes: 0,
        comments: 0,
        shares: 0,
        weight: 0,
        sentiment: { positive: 0, neutral: 0, negative: 0 },
        items: []
      }
    ])
  );

  const rows = db
    .prepare(
      `SELECT id, content, zone, like_count, comment_count, share_count, emotion, ai_topic, risk_level, status, created_at
       FROM posts
       WHERE status != 'rejected' AND created_at >= ?
       ORDER BY created_at DESC
       LIMIT 500`
    )
    .all(new Date(start).toISOString());

  rows.forEach((row) => {
    const zone = ZONE_BY_NAME.get(row.zone);
    if (!zone) return;

    const created = new Date(row.created_at).getTime();
    const ageMinutes = Math.max(0, (now - created) / 60000);
    const decay = windowKey === '30m' ? 0.5 ** (ageMinutes / 30) : 1;
    const weight = interactionWeight(row) * decay;
    const sentiment = sentimentOf(row);

    const aggregate = aggregates.get(zone.id);
    aggregate.posts += 1;
    aggregate.likes += Number(row.like_count || 0);
    aggregate.comments += Number(row.comment_count || 0);
    aggregate.shares += Number(row.share_count || 0);
    aggregate.weight += weight;
    aggregate.sentiment[sentiment] += 1;
    aggregate.items.push({ row, weight, sentiment });

    const bucketIndex = Math.min(
      cfg.buckets - 1,
      Math.max(0, Math.floor((created - start) / bucketMs))
    );
    const bucket = timeline[bucketIndex];
    bucket.total += 1;
    if (sentiment === 'negative') bucket.negative += 1;
    const zoneBucket = bucket.zones[zone.id];
    zoneBucket.posts += 1;
    zoneBucket.weight += weight;
    zoneBucket.sentiment[sentiment] += 1;
  });

  timeline.forEach((bucket) => {
    const maxWeight = Math.max(
      0,
      ...TWIN_ZONES.map((zone) => bucket.zones[zone.id]?.weight || 0)
    );
    TWIN_ZONES.forEach((zone) => {
      const zoneBucket = bucket.zones[zone.id];
      bucket.zones[zone.id] = {
        posts: zoneBucket.posts,
        heat: maxWeight > 0 ? Math.round((zoneBucket.weight / maxWeight) * 100) : 0,
        positive: zoneBucket.sentiment.positive,
        neutral: zoneBucket.sentiment.neutral,
        negative: zoneBucket.sentiment.negative
      };
    });
  });

  const maxWeight = Math.max(0, ...[...aggregates.values()].map((item) => item.weight));

  const zones = TWIN_ZONES.map((zone) => {
    const aggregate = aggregates.get(zone.id);
    const sentiment = aggregate.sentiment;
    const negativeRatio = aggregate.posts ? sentiment.negative / aggregate.posts : 0;
    const topItem = aggregate.items.slice().sort((a, b) => b.weight - a.weight)[0] || null;

    const dots = aggregate.items
      .slice()
      .sort((a, b) => {
        const aNeg = a.sentiment === 'negative' ? 1 : 0;
        const bNeg = b.sentiment === 'negative' ? 1 : 0;
        return bNeg - aNeg || b.weight - a.weight;
      })
      .slice(0, 6)
      .map((item) => {
        const position = dotOffset(item.row.id);
        return {
          postId: item.row.id,
          sentiment: item.sentiment,
          size: 3 + Math.min(3, Math.round(item.weight / 90)),
          x: Number(position.x.toFixed(3)),
          y: Number(position.y.toFixed(3))
        };
      });

    return {
      id: zone.id,
      name: zone.name,
      short: zone.short,
      posts: aggregate.posts,
      likes: aggregate.likes,
      comments: aggregate.comments,
      shares: aggregate.shares,
      heat: maxWeight > 0 ? Math.round((aggregate.weight / maxWeight) * 100) : 0,
      rank: 0,
      delta: deltaPct(aggregate.weight, previous.get(zone.id) || 0),
      activeBuckets: timeline.filter((bucket) => bucket.zones[zone.id].posts > 0).length,
      avgHeat: Math.round(
        timeline.reduce((sum, bucket) => sum + bucket.zones[zone.id].heat, 0) / timeline.length
      ),
      sentiment,
      negativeRatio: Number(negativeRatio.toFixed(3)),
      hotspot: topItem
        ? {
            id: topItem.row.id,
            content: topItem.row.content.slice(0, 48),
            emotion: topItem.sentiment,
            topic: topItem.row.ai_topic || '',
            createdAt: topItem.row.created_at
          }
        : null,
      dots,
      alert: null,
      trend: timeline.map((bucket) => ({
        label: bucket.label,
        heat: bucket.zones[zone.id].heat,
        posts: bucket.zones[zone.id].posts,
        negative: bucket.zones[zone.id].negative
      }))
    };
  });

  zones
    .slice()
    .sort((a, b) => b.heat - a.heat)
    .forEach((zone, index) => {
      zone.rank = index + 1;
    });

  zones.forEach((zone) => {
    if (zone.rank <= 2 && zone.posts >= 2 && zone.negativeRatio > 0.2) {
      zone.alert = {
        level: 'warn',
        title: '负面情绪偏高',
        text: `负面占比 ${pct(zone.negativeRatio)}%，热度排名第 ${zone.rank}`,
        advice: adviceFor(zone, zone.hotspot)
      };
    }
  });

  const totalPosts = zones.reduce((sum, zone) => sum + zone.posts, 0);
  const totalNegative = zones.reduce((sum, zone) => sum + zone.sentiment.negative, 0);
  const hottest = totalPosts > 0 ? zones.slice().sort((a, b) => b.heat - a.heat)[0] : null;
  const totalWeight = [...aggregates.values()].reduce((sum, item) => sum + item.weight, 0);
  const previousWeight = [...previous.values()].reduce((sum, value) => sum + value, 0);

  const events = [...aggregates.entries()]
    .flatMap(([zoneId, aggregate]) => aggregate.items.map((item) => ({ zoneId, item })))
    .sort((a, b) => b.item.weight - a.item.weight)
    .slice(0, 12)
    .map(({ zoneId, item }) => ({
      id: item.row.id,
      zoneId,
      zoneName: ZONE_BY_ID.get(zoneId).name,
      content: item.row.content.slice(0, 64),
      sentiment: item.sentiment,
      topic: item.row.ai_topic || '',
      score: Math.round(item.weight),
      likeCount: Number(item.row.like_count || 0),
      commentCount: Number(item.row.comment_count || 0),
      createdAt: item.row.created_at
    }));

  const marks = timeline.map((bucket) => {
    const top = TWIN_ZONES.map((zone) => ({
      id: zone.id,
      name: zone.name,
      heat: bucket.zones[zone.id].heat
    })).sort((a, b) => b.heat - a.heat)[0];
    const negativeRatio = bucket.total ? bucket.negative / bucket.total : 0;
    return {
      index: bucket.index,
      label: bucket.label,
      posts: bucket.total,
      negative: bucket.negative,
      zoneId: top.id,
      zoneName: top.name,
      heat: top.heat,
      alert: bucket.total >= 2 && negativeRatio >= 0.25
    };
  });
  const peakMark = marks.slice().sort((a, b) => b.heat - a.heat || b.posts - a.posts)[0] || null;

  const alerts = zones
    .filter((zone) => zone.alert)
    .map((zone) => ({ zoneId: zone.id, zoneName: zone.name, ...zone.alert }));

  return {
    generatedAt: new Date().toISOString(),
    window: windowKey,
    windows: TWIN_WINDOWS.map((key) => ({ key, label: WINDOWS[key].label })),
    summary: {
      posts: totalPosts,
      activeZones: zones.filter((zone) => zone.posts > 0).length,
      hottest: hottest ? { id: hottest.id, name: hottest.name, heat: hottest.heat } : null,
      negativeRatio: totalPosts ? Number((totalNegative / totalPosts).toFixed(3)) : 0,
      alerts: alerts.length,
      delta: deltaPct(totalWeight, previousWeight),
      peak: totalPosts > 0 && peakMark
        ? { label: peakMark.label, heat: peakMark.heat, zoneName: peakMark.zoneName }
        : null
    },
    zones: zones.slice().sort((a, b) => a.rank - b.rank),
    timeline,
    marks,
    events,
    alerts,
    engine: engineStatus(),
    ai: aiStatus()
  };
}

export function getTwinZone(idOrName, windowKey) {
  const zone = ZONE_BY_ID.get(idOrName) || ZONE_BY_NAME.get(idOrName);
  if (!zone) return null;

  const overview = buildTwinOverview(windowKey);
  const summary = overview.zones.find((item) => item.id === zone.id);
  const start = windowStart(Date.now(), windowKey);

  const rows = db
    .prepare(
      `SELECT id, content, like_count, comment_count, share_count, emotion, ai_topic, risk_level, status, created_at
       FROM posts
       WHERE status != 'rejected' AND zone = ? AND created_at >= ?
       ORDER BY created_at ASC
       LIMIT 200`
    )
    .all(zone.name, new Date(start).toISOString());

  const weighted = rows.map((row) => ({
    row,
    weight: interactionWeight(row),
    sentiment: sentimentOf(row)
  }));
  const firstAt = rows[0]?.created_at || null;
  const firstId = rows[0]?.id || null;

  const posts = weighted
    .slice()
    .sort((a, b) => b.weight - a.weight)
    .slice(0, 8)
    .map((item) => ({
      id: item.row.id,
      content: item.row.content,
      sentiment: item.sentiment,
      topic: item.row.ai_topic || '',
      riskLevel: item.row.risk_level,
      status: item.row.status,
      likeCount: Number(item.row.like_count || 0),
      commentCount: Number(item.row.comment_count || 0),
      score: Math.round(item.weight),
      createdAt: item.row.created_at,
      isFirst: item.row.id === firstId
    }));

  let listedAt = null;
  for (const bucket of overview.timeline) {
    if (bucket.zones[zone.id].posts > 0 && bucketRank(bucket, zone.id) <= 2) {
      listedAt = bucket.start;
      break;
    }
  }

  let peakAt = null;
  let peakHeat = -1;
  overview.timeline.forEach((bucket) => {
    const heat = bucket.zones[zone.id].heat;
    if (bucket.zones[zone.id].posts > 0 && heat > peakHeat) {
      peakHeat = heat;
      peakAt = bucket.start;
    }
  });

  return {
    generatedAt: overview.generatedAt,
    window: windowKey,
    zone: {
      ...summary,
      firstAt,
      listedAt,
      peakAt,
      peakHeat: peakHeat < 0 ? 0 : peakHeat,
      projection: project(summary.trend, summary.heat, windowKey, summary.negativeRatio)
    },
    posts,
    summary: overview.summary,
    engine: overview.engine,
    ai: overview.ai
  };
}
