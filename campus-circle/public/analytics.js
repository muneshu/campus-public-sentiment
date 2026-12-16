(() => {
const SENTIMENT = {
  positive: { label: '正面', color: '#1F7A5C' },
  neutral: { label: '中性', color: '#C9C5B6' },
  negative: { label: '负面', color: '#B03A2E' }
};

const RISK = [
  ['high', '高风险', '#B03A2E'],
  ['medium', '中风险', '#B4693F'],
  ['low', '低风险', '#8B948D'],
  ['none', '无风险', '#D6D4C9']
];

const $ = (sel) => document.querySelector(sel);

const statRow = $('#statRow');
const sentimentBar = $('#sentimentBar');
const sentimentLegend = $('#sentimentLegend');
const sentimentNote = $('#sentimentNote');
const riskBars = $('#riskBars');
const trendChart = $('#trendChart');
const trendMeta = $('#trendMeta');
const zoneTable = $('#zoneTable');
const hotList = $('#hotList');
const hotMeta = $('#hotMeta');
const aiMeta = $('#aiMeta');
const aiStats = $('#aiStats');
const aiTopics = $('#aiTopics');
const aiNote = $('#aiNote');
const dashFoot = $('#dashFoot');
const engineTag = $('#engineTag');
const toastEl = $('#toast');

let toastTimer;

function toast(message) {
  toastEl.textContent = message;
  toastEl.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.remove('show'), 2400);
}

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text != null) node.textContent = text;
  return node;
}

const pct = (value, total) => (total ? Math.round((value / total) * 100) : 0);

function renderStats(totals, sentiment) {
  const total = sentiment.positive + sentiment.neutral + sentiment.negative;
  const cards = [
    ['已发布动态', totals.published, '信息流可见'],
    ['24 小时新增', totals.last24h, '含各校园区块'],
    ['负面占比', `${pct(sentiment.negative, total)}%`, `${sentiment.negative} 条负面动态`],
    ['待审核', totals.pending + totals.pendingComments, `动态 ${totals.pending} · 评论 ${totals.pendingComments}`]
  ];

  statRow.innerHTML = '';
  cards.forEach(([label, value, hint]) => {
    const card = el('div', 'statcard');
    card.appendChild(el('span', 'statcard__label', label));
    card.appendChild(el('strong', 'statcard__value', String(value)));
    card.appendChild(el('span', 'statcard__hint', hint));
    statRow.appendChild(card);
  });
}

function renderSentiment(sentiment) {
  const total = sentiment.positive + sentiment.neutral + sentiment.negative;
  sentimentBar.innerHTML = '';
  sentimentLegend.innerHTML = '';

  Object.entries(SENTIMENT).forEach(([key, meta]) => {
    const value = sentiment[key] || 0;
    const segment = el('i', 'sentimentbar__seg');
    segment.style.width = `${pct(value, total)}%`;
    segment.style.background = meta.color;
    segment.title = `${meta.label} ${value} 条`;
    sentimentBar.appendChild(segment);

    const item = el('div', 'sentimentlegend__item');
    const dot = el('i', 'sentimentlegend__dot');
    dot.style.background = meta.color;
    item.append(dot, el('span', null, meta.label), el('strong', null, String(value)));
    item.appendChild(el('span', 'sentimentlegend__pct', `${pct(value, total)}%`));
    sentimentLegend.appendChild(item);
  });

  const score = Number(sentiment.avgScore || 0);
  const mood = score >= 0.15 ? '整体偏正面' : score <= -0.15 ? '整体偏负面' : '整体情绪平稳';
  sentimentNote.textContent = `${mood}，平均情绪指数 ${score.toFixed(2)}（-1 负面 ~ +1 正面，由 C++ 引擎逐条判定）。`;
}

function renderRisk(risk) {
  const max = Math.max(1, ...RISK.map(([key]) => risk[key] || 0));
  riskBars.innerHTML = '';
  RISK.forEach(([key, label, color]) => {
    const value = risk[key] || 0;
    const row = el('div', 'riskbar');
    row.appendChild(el('span', 'riskbar__name', label));

    const track = el('div', 'riskbar__track');
    const fill = el('i', 'riskbar__fill');
    fill.style.width = `${Math.round((value / max) * 100)}%`;
    fill.style.background = color;
    track.appendChild(fill);
    row.appendChild(track);

    row.appendChild(el('span', 'riskbar__num', String(value)));
    riskBars.appendChild(row);
  });
}

function renderTrend(trend) {
  const width = 720;
  const height = 190;
  const padLeft = 30;
  const padRight = 12;
  const padTop = 14;
  const padBottom = 28;
  const plotW = width - padLeft - padRight;
  const plotH = height - padTop - padBottom;
  const max = Math.max(1, ...trend.map((item) => item.posts));
  const step = plotW / trend.length;
  const barW = Math.min(16, step - 8);

  const parts = [];
  parts.push(
    `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="24 小时发帖趋势">`
  );

  for (let g = 0; g <= 2; g += 1) {
    const value = Math.round((max * g) / 2);
    const y = padTop + plotH - (plotH * g) / 2;
    parts.push(
      `<line x1="${padLeft}" y1="${y}" x2="${width - padRight}" y2="${y}" stroke="#E4E2D9" stroke-width="1"/>`,
      `<text x="${padLeft - 8}" y="${y + 4}" text-anchor="end" font-size="10" fill="#8B948D">${value}</text>`
    );
  }

  trend.forEach((item, i) => {
    const cx = padLeft + step * i + step / 2;
    const totalH = (item.posts / max) * plotH;
    const negH = (item.negative / max) * plotH;
    const x = cx - barW / 2;

    if (item.posts > 0) {
      parts.push(
        `<rect x="${x}" y="${padTop + plotH - totalH}" width="${barW}" height="${totalH}" rx="3" fill="#CBE0D6"/>`
      );
      if (item.negative > 0) {
        parts.push(
          `<rect x="${x}" y="${padTop + plotH - negH}" width="${barW}" height="${negH}" rx="3" fill="#B03A2E" opacity="0.85"/>`
        );
      }
    } else {
      parts.push(
        `<rect x="${x}" y="${padTop + plotH - 2}" width="${barW}" height="2" rx="1" fill="#E4E2D9"/>`
      );
    }

    if (i % 4 === 0) {
      parts.push(
        `<text x="${cx}" y="${height - 8}" text-anchor="middle" font-size="10" fill="#8B948D">${item.label}</text>`
      );
    }
  });

  parts.push('</svg>');
  trendChart.innerHTML = parts.join('');

  const totalPosts = trend.reduce((sum, item) => sum + item.posts, 0);
  const totalNegative = trend.reduce((sum, item) => sum + item.negative, 0);
  trendMeta.textContent = `${totalPosts} 条动态 · 负面 ${totalNegative} 条`;
}

function renderZones(zones) {
  const maxHeat = Math.max(1, ...zones.map((zone) => zone.heat));
  zoneTable.innerHTML = '';

  const head = el('div', 'zonerow zonerow--head');
  ['区块', '动态', '赞', '评论', '负面占比', '热度'].forEach((label) =>
    head.appendChild(el('span', null, label))
  );
  zoneTable.appendChild(head);

  zones.forEach((zone) => {
    const row = el('div', 'zonerow');
    row.appendChild(el('span', 'zonerow__name', zone.name));
    row.appendChild(el('span', null, String(zone.posts)));
    row.appendChild(el('span', null, String(zone.likes)));
    row.appendChild(el('span', null, String(zone.comments)));

    const ratio = el('span', zone.negativeRatio >= 0.5 ? 'zonerow__ratio is-high' : 'zonerow__ratio');
    ratio.textContent = `${Math.round(zone.negativeRatio * 100)}%`;
    row.appendChild(ratio);

    const heat = el('span', 'zonerow__heat');
    const track = el('div', 'zonerow__track');
    const fill = el('i');
    fill.style.width = `${Math.round((zone.heat / maxHeat) * 100)}%`;
    track.appendChild(fill);
    heat.appendChild(track);
    row.appendChild(heat);

    zoneTable.appendChild(row);
  });
}

function renderHot(posts) {
  hotList.innerHTML = '';
  if (posts.length === 0) {
    hotList.appendChild(el('li', 'cempty', '暂无热点动态。'));
    hotMeta.textContent = '';
    return;
  }

  posts.forEach((post, index) => {
    const item = el('li', 'hotitem');
    item.appendChild(el('span', 'hotitem__rank', String(index + 1)));

    const body = el('div', 'hotitem__body');
    const text = post.content.length > 56 ? `${post.content.slice(0, 56)}…` : post.content;
    body.appendChild(el('p', 'hotitem__text', text));

    const meta = el('div', 'hotitem__meta');
    meta.appendChild(el('span', 'tag tag--zone', post.zone));
    meta.appendChild(el('span', `emotion emotion--${post.emotion}`, {
      positive: '正面',
      negative: '负面',
      neutral: '中性'
    }[post.emotion] || '中性'));
    meta.appendChild(el('span', null, `赞 ${post.likeCount} · 评 ${post.commentCount}`));
    body.appendChild(meta);

    item.appendChild(body);
    item.appendChild(el('span', 'hotitem__score', post.score.toFixed(1)));
    hotList.appendChild(item);
  });

  hotMeta.textContent = 'C++ 热度公式排序';
}

function renderAi(ai, published) {
  aiMeta.textContent = ai.ready ? `Python 服务在线 · :${ai.port}` : 'Python 服务离线';
  aiMeta.dataset.state = ai.ready ? 'ok' : 'down';

  const cards = [
    ['语义分析', ai.analyzed, '已打标动态'],
    ['反讽识别', ai.irony, '反语 / 讽刺表达'],
    ['语义修正', ai.corrected, '与词典法结论不同'],
    ['覆盖率', `${pct(ai.analyzed, published)}%`, `${published} 条已发布动态`]
  ];

  aiStats.innerHTML = '';
  cards.forEach(([label, value, hint]) => {
    const card = el('div', 'statcard');
    card.appendChild(el('span', 'statcard__label', label));
    card.appendChild(el('strong', 'statcard__value', String(value)));
    card.appendChild(el('span', 'statcard__hint', hint));
    aiStats.appendChild(card);
  });

  aiTopics.innerHTML = '';
  const topics = ai.topics || [];
  if (topics.length === 0) {
    aiTopics.appendChild(el('p', 'cempty', '暂无语义话题数据。'));
  } else {
    const max = Math.max(1, ...topics.map((topic) => topic.count));
    topics.forEach((topic) => {
      const row = el('div', 'riskbar riskbar--topic');
      row.appendChild(el('span', 'riskbar__name', topic.label));

      const track = el('div', 'riskbar__track');
      const fill = el('i', 'riskbar__fill');
      fill.style.width = `${Math.round((topic.count / max) * 100)}%`;
      fill.style.background = '#4C6B8A';
      track.appendChild(fill);
      row.appendChild(track);

      row.appendChild(el('span', 'riskbar__num', String(topic.count)));
      aiTopics.appendChild(row);
    });
  }

  aiNote.textContent = ai.ready
    ? `Python 语义服务按词典与规则识别反讽、话题和意图，置信度 ≥ 0.6 时接管情绪判定；当前覆盖 ${ai.analyzed} 条动态，修正 ${ai.corrected} 条词典法结论。`
    : `语义服务未启动（${ai.error || '未知原因'}），情绪判定自动回退到 C++ 词典法。`;
}

async function load() {
  try {
    const response = await fetch('/api/analytics/overview');
    const data = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(data.error || `请求失败（${response.status}）`);

    engineTag.textContent = data.engine.ready ? `C++ 引擎在线 · :${data.engine.port}` : 'C++ 引擎离线';
    engineTag.dataset.state = data.engine.ready ? 'ok' : 'down';

    renderStats(data.totals, data.sentiment);
    renderSentiment(data.sentiment);
    renderRisk(data.risk);
    renderTrend(data.trend);
    renderZones(data.zones);
    renderHot(data.hotPosts);
    renderAi(data.ai || { ready: false, analyzed: 0, irony: 0, corrected: 0, topics: [] }, data.totals.published);

    const time = new Date(data.generatedAt).toLocaleString('zh-CN');
    dashFoot.textContent = `数据生成于 ${time} · 情绪与热度由 C++ 引擎计算，语义识别由 Python 服务完成 · 每 30 秒自动刷新`;
  } catch (error) {
    toast(error.message);
  }
}

window.CampusViews = window.CampusViews || {};
window.CampusViews.analytics = { refresh: load };

load();
setInterval(() => {
  if (window.CampusRouter?.current !== 'analytics') return;
  load();
}, 30_000);
})();
