/**
 * 数字孪生领域逻辑（纯函数，无 IO）：
 * - 行为权重、时间衰减、91 样本历史基准热度
 * - 情绪聚合、聚类点位、预警判定
 * - trend-v2 多因子态势推演
 * 口径与 docs/技术栈.md 第 4 节保持一致。
 */

export const BEHAVIOR_WEIGHT = {
  publish: 3,
  comment: 3,
  like: 1,
  repost: 5,
  view: 0.05
};

/** 时间衰减半衰期：30 分钟 */
export const HALF_LIFE_MS = 30 * 60 * 1000;

export const NEGATIVE_RATIO_THRESHOLD = 0.2;
export const HEATING_DELTA = 15;
export const MAX_WINDOW_ITEMS = 500;
export const PROJECTION_MODEL_VERSION = 'trend-v2';

export const HEAT_COLORS = ['#dbeafe', '#bae6fd', '#fde047', '#fb923c', '#ef4444'];
export const NEGATIVE_RATIO_COLORS = ['#DCE4DF', '#CFE9D6', '#E9D8B2', '#E6B3A2', '#DC857A'];
export const EMOTION_COLORS = { pos: '#10b981', neu: '#94a3b8', neg: '#ef4444' };
export const EMOTION_TEXT = { pos: '正向', neu: '中性', neg: '负面' };

export const PROJECTION_ADVICE = {
  heating: '通知对应部门，准备统一回应',
  rising: '持续观察，30 分钟后复看',
  stable: '按常规节奏处理',
  cooling: '转入常规回应，整理复盘'
};

export const PROJECTION_LEVEL_TEXT = {
  heating: '扩散风险较高',
  rising: '热度可能继续上升',
  stable: '热度趋于平稳',
  cooling: '热度正在回落'
};

export function decay(at, ref) {
  const dt = Math.max(0, ref - at);
  return 0.5 ** (dt / HALF_LIFE_MS);
}

export function heatBand(heat) {
  if (heat >= 80) return 4;
  if (heat >= 60) return 3;
  if (heat >= 40) return 2;
  if (heat >= 20) return 1;
  return 0;
}

export function negativeRatioBand(ratio) {
  if (ratio > 0.5) return 4;
  if (ratio > 0.3) return 3;
  if (ratio > 0.15) return 2;
  if (ratio > 0.01) return 1;
  return 0;
}

export function heatColor(band) {
  return HEAT_COLORS[band] ?? HEAT_COLORS[0];
}

export function negativeRatioColor(ratio) {
  return NEGATIVE_RATIO_COLORS[negativeRatioBand(ratio)];
}

/** p 分位（0-100），线性插值，避免小样本退化为低阶次序统计量 */
export function percentile(values, p) {
  if (!values.length) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const rank = (Math.max(0, Math.min(100, p)) / 100) * (sorted.length - 1);
  const lo = Math.floor(rank);
  const hi = Math.ceil(rank);
  if (lo === hi) return sorted[lo];
  return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
}

export function stddev(values) {
  if (!values.length) return 0;
  const mean = values.reduce((sum, v) => sum + v, 0) / values.length;
  const variance = values.reduce((sum, v) => sum + (v - mean) ** 2, 0) / values.length;
  return Math.sqrt(variance);
}

export function slope(values) {
  const n = values.length;
  if (n < 2) return 0;
  const meanX = (n - 1) / 2;
  const meanY = values.reduce((sum, v) => sum + v, 0) / n;
  let numerator = 0;
  let denominator = 0;
  for (let i = 0; i < n; i += 1) {
    numerator += (i - meanX) * (values[i] - meanY);
    denominator += (i - meanX) ** 2;
  }
  return denominator ? numerator / denominator : 0;
}

/* ---------- 热度 ---------- */

/** 区间内加权互动量（按 ref 时刻做时间衰减） */
export function weightedSum(events, start, end, ref) {
  let sum = 0;
  for (const event of events) {
    if (event.at < start || event.at > end) continue;
    const weight = (BEHAVIOR_WEIGHT[event.type] ?? 0) * (event.count ?? 1);
    sum += weight * decay(event.at, ref);
  }
  return sum;
}

/** 区间内原始加权互动量（不做衰减，用于时间片归一化与增速） */
export function rawWeight(events, start, end) {
  let sum = 0;
  for (const event of events) {
    if (event.at < start || event.at > end) continue;
    sum += (BEHAVIOR_WEIGHT[event.type] ?? 0) * (event.count ?? 1);
  }
  return sum;
}

export function windowWeight(events, windowMs, now) {
  return weightedSum(events, now - windowMs, now, now);
}

const DAY_MS = 24 * 60 * 60 * 1000;
const MINUTE_MS = 60 * 1000;

/**
 * 热度基准：过去 7 天「同时段」加权互动量的 95 分位。
 * 同时段 = 以每天当前时刻为中心、长度等于统计窗口、左右各偏移 30 分钟的历史切片；
 * 每天 13 个采样（5 分钟步长）共 7×13=91 个样本。
 */
export function baseline(events, windowMs, now) {
  const samples = [];
  for (let d = 1; d <= 7; d += 1) {
    const centerEnd = now - d * DAY_MS;
    for (let offsetMin = -30; offsetMin <= 30; offsetMin += 5) {
      const sliceEnd = centerEnd + offsetMin * MINUTE_MS;
      samples.push(weightedSum(events, sliceEnd - windowMs, sliceEnd, sliceEnd));
    }
  }
  return percentile(samples, 95);
}

/** 区块热度（0-100，历史基准为 0 时记为 0） */
export function computeHeat(events, windowMs, now) {
  const weight = windowWeight(events, windowMs, now);
  const base = baseline(events, windowMs, now);
  const heat = base > 0 ? Math.min(100, Math.round((weight / base) * 100)) : 0;
  return { heat, weight, base };
}

/** 指定区间热度（统一用当前基准，用于时间片曲线与推演采样） */
export function bucketHeat(events, start, end, base) {
  if (base <= 0) return 0;
  const w = weightedSum(events, start, end, end);
  return Math.min(100, Math.round((w / base) * 100));
}

/* ---------- 情绪与预警 ---------- */

export function sentimentCounts(posts, start, end) {
  let pos = 0;
  let neu = 0;
  let neg = 0;
  for (const post of posts) {
    if (post.createdAt < start || post.createdAt > end) continue;
    if (post.sentiment === 'pos') pos += 1;
    else if (post.sentiment === 'neg') neg += 1;
    else neu += 1;
  }
  return { pos, neu, neg, total: pos + neu + neg };
}

/** 确定性散列，用于生成稳定的情绪聚类点位 */
function hashUnit(text) {
  let h = 2166136261;
  for (let i = 0; i < text.length; i += 1) {
    h ^= text.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return (h >>> 0) / 4294967296;
}

/** 按区块内相对坐标（0-1）生成情绪聚类点位，避免一条爆帖铺满红点 */
export function buildPoints(zoneId, counts) {
  const points = [];
  for (const label of ['neg', 'neu', 'pos']) {
    const total = counts[label];
    if (!total) continue;
    const clusters = Math.min(3, Math.max(1, Math.ceil(total / 12)));
    for (let i = 0; i < clusters; i += 1) {
      points.push({
        localX: Number((0.18 + hashUnit(`${zoneId}:${label}:${i}:x`) * 0.64).toFixed(3)),
        localY: Number((0.18 + hashUnit(`${zoneId}:${label}:${i}:y`) * 0.64).toFixed(3)),
        sentiment: label,
        count: Math.max(1, Math.round(total / clusters))
      });
    }
  }
  return points;
}

/** 当前热点：窗口内动态数最多的主题词 */
export function hotspotTopic(posts, start, end) {
  const map = new Map();
  for (const post of posts) {
    if (post.createdAt < start || post.createdAt > end) continue;
    const topic = post.topic || '校园动态';
    map.set(topic, (map.get(topic) ?? 0) + 1);
  }
  let best = '';
  let bestCount = -1;
  for (const [topic, count] of map) {
    if (count > bestCount) {
      best = topic;
      bestCount = count;
    }
  }
  return best || '校园动态';
}

export function adviceFor(topic = '') {
  if (/热水|停供|供电|断网|网速/.test(topic)) return '建议联系后勤确认恢复时间与处理进度';
  if (/食堂|菜品|价格|卫生|排队/.test(topic)) return '建议联系后勤餐饮中心核实并公示处理结果';
  if (/占座|自习|闭馆|空调/.test(topic)) return '建议图书馆加强现场管理并发布服务提示';
  if (/选课|考试|课程|调课/.test(topic)) return '建议教务处发布说明并延长相关服务时间';
  if (/维修|宿舍|洗衣/.test(topic)) return '建议后勤维修班组优先处理并反馈进度';
  return '建议相关责任部门核实情况并准备统一回应';
}

/** 全局预警：排名 ≤2、动态数 ≥2、负面占比严格 >20%，按排名升序 */
export function checkAlerts(zones) {
  const alerts = [];
  for (const zone of zones) {
    if (zone.rank <= 2 && zone.posts >= 2 && zone.negativeRatio > NEGATIVE_RATIO_THRESHOLD) {
      const topic = zone.hotTopic || zone.hotspot?.topic || '校园动态';
      alerts.push({
        zoneId: zone.id,
        zoneName: zone.name,
        level: zone.heat >= 80 ? 'high' : 'warn',
        title: `${zone.name} 负面情绪偏高`,
        text: `负面占比 ${Math.round(zone.negativeRatio * 100)}%，热度排名第 ${zone.rank}，当前热点「${topic}」。`,
        advice: adviceFor(topic)
      });
    }
  }
  return alerts.sort((a, b) => {
    const rankA = zones.find((zone) => zone.id === a.zoneId)?.rank ?? 99;
    const rankB = zones.find((zone) => zone.id === b.zoneId)?.rank ?? 99;
    return rankA - rankB;
  });
}

/* ---------- 态势推演 trend-v2 ---------- */

function clampHeat(value) {
  return Math.max(0, Math.min(100, value));
}

/** 近端加权线性回归：越近的采样点权重越高（w = i + 1） */
function weightedRegression(values) {
  const n = values.length;
  if (n === 0) return { slope: 0, intercept: 0, r2: 1, rmse: 0 };
  if (n === 1) return { slope: 0, intercept: values[0], r2: 1, rmse: 0 };
  const weights = values.map((_, i) => i + 1);
  const wSum = weights.reduce((sum, w) => sum + w, 0);
  const meanX = weights.reduce((sum, w, i) => sum + w * i, 0) / wSum;
  const meanY = weights.reduce((sum, w, i) => sum + w * values[i], 0) / wSum;
  let sxx = 0;
  let sxy = 0;
  for (let i = 0; i < n; i += 1) {
    const dx = i - meanX;
    sxx += weights[i] * dx * dx;
    sxy += weights[i] * dx * (values[i] - meanY);
  }
  const fitSlope = sxx > 0 ? sxy / sxx : 0;
  const intercept = meanY - fitSlope * meanX;
  let ssRes = 0;
  let ssTot = 0;
  for (let i = 0; i < n; i += 1) {
    const predict = intercept + fitSlope * i;
    ssRes += weights[i] * (values[i] - predict) ** 2;
    ssTot += weights[i] * (values[i] - meanY) ** 2;
  }
  const rmse = Math.sqrt(ssRes / wSum);
  const r2 = ssTot > 0 ? Math.max(0, 1 - ssRes / ssTot) : 1;
  return { slope: fitSlope, intercept, r2, rmse };
}

function momentumOf(values) {
  if (values.length < 4) return 0;
  const half = Math.floor(values.length / 2);
  return slope(values.slice(half)) - slope(values.slice(0, half));
}

function confidenceLabelOf(confidence) {
  if (confidence >= 0.75) return '高';
  if (confidence >= 0.55) return '中';
  return '低';
}

function buildTrajectory(current, adjustedSlope, steps, horizon, damping) {
  const points = [];
  const count = 5;
  for (let i = 0; i < count; i += 1) {
    const frac = i / (count - 1);
    const minutes = Math.round(horizon * frac);
    const heat = clampHeat(current + adjustedSlope * steps * frac * damping);
    points.push({ minutes, heat: Number(heat.toFixed(1)) });
  }
  return points;
}

function buildDrivers({ slopePerBucket, momentum, negativeRatio, growthRate, r2 }) {
  const trendTone = slopePerBucket > 0.5 ? 'up' : slopePerBucket < -0.5 ? 'down' : 'neutral';
  const momTone = momentum > 0.3 ? 'up' : momentum < -0.3 ? 'down' : 'neutral';
  const negTone = negativeRatio > NEGATIVE_RATIO_THRESHOLD ? 'warn' : 'neutral';
  const growthTone = growthRate >= 2 ? 'warn' : growthRate >= 1 ? 'up' : 'neutral';
  return [
    {
      key: 'trend',
      label: '近期趋势',
      value: `${slopePerBucket > 0 ? '+' : ''}${slopePerBucket.toFixed(1)} 分/桶`,
      tone: trendTone
    },
    {
      key: 'momentum',
      label: '趋势动能',
      value: `${momentum > 0 ? '+' : ''}${momentum.toFixed(1)}`,
      tone: momTone
    },
    {
      key: 'growth',
      label: '互动增速',
      value: `${growthRate.toFixed(1)}×`,
      tone: growthTone
    },
    {
      key: 'negative',
      label: '负面情绪',
      value: `${Math.round(negativeRatio * 100)}%`,
      tone: negTone
    },
    {
      key: 'fit',
      label: '拟合优度',
      value: `R² ${r2.toFixed(2)}`,
      tone: r2 >= 0.7 ? 'up' : r2 >= 0.4 ? 'neutral' : 'warn'
    }
  ];
}

/**
 * 态势推演 v2：
 * 1. 对最近最多 8 个采样点做近端加权线性回归；
 * 2. 叠加前后半段斜率差（动能）与斜率阻尼；
 * 3. 以回归残差、样本波动与负面占比估计不确定性，输出置信区间；
 * 4. 给出轨迹点、置信度、因子拆解与建议动作，结果标注为估算。
 */
export function project(input) {
  const samples = (input.samples || []).slice(-8);
  const current = Math.round(clampHeat(input.current));
  const horizon = Math.max(1, Math.round(input.horizon));
  const bucketMinutes = Math.max(0.01, input.bucketMinutes);
  const growthRate = Number.isFinite(input.growthRate) ? input.growthRate : 1;
  const negativeRatio = Number.isFinite(input.negativeRatio) ? input.negativeRatio : 0;

  if (samples.length < 2) {
    return {
      current,
      expected: current,
      low: current,
      high: current,
      level: 'stable',
      advice: PROJECTION_ADVICE.stable,
      confidence: 0.3,
      confidenceLabel: '低',
      trajectory: [
        { minutes: 0, heat: current },
        { minutes: Math.round(horizon / 2), heat: current },
        { minutes: horizon, heat: current }
      ],
      drivers: [],
      modelVersion: PROJECTION_MODEL_VERSION,
      inputs: {
        slope: 0,
        volatility: 0,
        samples,
        slopePerMinute: 0,
        r2: 1,
        rmse: 0,
        momentum: 0,
        growthRate,
        horizon,
        bucketMinutes,
        modelVersion: PROJECTION_MODEL_VERSION
      }
    };
  }

  const reg = weightedRegression(samples);
  const momentum = momentumOf(samples);
  const adjustedSlope = reg.slope + 0.2 * momentum;
  const damping = 0.85;
  const steps = horizon / bucketMinutes;
  const expectedHeat = clampHeat(current + adjustedSlope * steps * damping);
  const expected = Math.round(expectedHeat);

  const baseVol = Math.max(2, stddev(samples) * 0.45);
  const sigma = Math.max(baseVol, reg.rmse) * (1 + Math.min(0.6, negativeRatio) * 0.5);
  const halfWidth = Math.max(2, sigma * Math.sqrt(Math.max(0.2, steps)) * 1.35 + 1);
  const low = clampHeat(Math.round(expectedHeat - halfWidth));
  const high = clampHeat(Math.round(expectedHeat + halfWidth));

  const delta = expectedHeat - current;
  let level;
  if (expectedHeat >= 85 && negativeRatio > 0.15 && (delta >= 2 || adjustedSlope > 1)) level = 'heating';
  else if (delta <= -8 || high < current - 5) level = 'cooling';
  else if (delta >= 3 || (adjustedSlope > 0.8 && expectedHeat > current + 1)) level = 'rising';
  else level = 'stable';

  const confidenceRaw = 0.42 + 0.38 * reg.r2 + 0.18 * Math.min(1, samples.length / 8);
  const confidence = Number(Math.max(0.25, Math.min(0.95, confidenceRaw)).toFixed(2));

  return {
    current,
    expected,
    low,
    high,
    level,
    advice: PROJECTION_ADVICE[level],
    confidence,
    confidenceLabel: confidenceLabelOf(confidence),
    trajectory: buildTrajectory(input.current, adjustedSlope, steps, horizon, damping),
    drivers: buildDrivers({
      slopePerBucket: reg.slope,
      momentum,
      negativeRatio,
      growthRate,
      r2: reg.r2
    }),
    modelVersion: PROJECTION_MODEL_VERSION,
    inputs: {
      slope: Number(reg.slope.toFixed(2)),
      volatility: Number(stddev(samples).toFixed(2)),
      samples,
      slopePerMinute: Number((reg.slope / bucketMinutes).toFixed(3)),
      r2: Number(reg.r2.toFixed(3)),
      rmse: Number(reg.rmse.toFixed(2)),
      momentum: Number(momentum.toFixed(2)),
      growthRate: Number(growthRate.toFixed(2)),
      horizon,
      bucketMinutes,
      modelVersion: PROJECTION_MODEL_VERSION
    }
  };
}
