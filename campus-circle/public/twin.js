(() => {
const NS = 'http://www.w3.org/2000/svg';
const $ = (selector) => document.querySelector(selector);
const pad = (value) => String(value).padStart(2, '0');
const clamp = (value, min, max) => Math.min(max, Math.max(min, value));

const DOT_AREA = {
  dorm: { cx: 180, cy: 304, rx: 58, ry: 26 },
  teach: { cx: 262, cy: 148, rx: 66, ry: 30 },
  library: { cx: 500, cy: 112, rx: 58, ry: 27 },
  canteen: { cx: 366, cy: 306, rx: 58, ry: 25 },
  field: { cx: 548, cy: 262, rx: 72, ry: 26 }
};

const SENTIMENT_TEXT = { positive: '正向', neutral: '中性', negative: '负面' };

const state = {
  window: '24h',
  layer: 'heat',
  overview: null,
  zoneId: '',
  zoneDetail: null,
  bucketIndex: null,
  playing: false,
  timer: null,
  loading: false,
  camera: { x: 0, y: 0, w: 720, h: 480 }
};

const svg = $('#twinSvg');
const dotLayer = $('#dotLayer');
const tip = $('#twinTip');
const mapBox = $('#twinMap');
const syncTag = $('#syncTag');
const twinMeta = $('#twinMeta');
const replayTag = $('#replayTag');
const timeSlider = $('#timeSlider');
const timeLabel = $('#timeLabel');
const playBtn = $('#playBtn');
const projectionBox = $('#projection');
const postList = $('#zonePostList');
const projectBtn = $('#projectBtn');
const postsBtn = $('#zonePostsBtn');
const replayHint = $('#replayHint');
const zoneRail = $('#zoneRail');
const eventStream = $('#eventStream');
const alertList = $('#alertList');
const timeMarks = $('#timeMarks');
const mapEmpty = $('#mapEmpty');
const zoomInfo = $('#zoomInfo');

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text != null) node.textContent = text;
  return node;
}

function pct(ratio) {
  return `${Math.round((ratio || 0) * 1000) / 10}%`;
}

function fmtTime(iso) {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  const now = new Date();
  const sameDay = date.toDateString() === now.toDateString();
  const clock = `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return sameDay ? clock : `${date.getMonth() + 1}-${pad(date.getDate())} ${clock}`;
}

function deltaText(delta) {
  if (delta == null) return '新增';
  if (delta === 0) return '持平';
  return `${delta > 0 ? '+' : ''}${delta}%`;
}

function deltaClass(delta) {
  if (delta == null) return 'is-new';
  if (delta > 0) return 'is-up';
  if (delta < 0) return 'is-down';
  return 'is-flat';
}

function toast(message) {
  const node = $('#toast');
  node.textContent = message;
  node.classList.add('show');
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => node.classList.remove('show'), 2200);
}

async function api(path) {
  try {
    const response = await fetch(path);
    if (!response.ok) return null;
    return await response.json();
  } catch {
    return null;
  }
}

function isLive() {
  return Boolean(state.overview) && state.bucketIndex === state.overview.timeline.length - 1;
}

function currentBucket() {
  return state.overview?.timeline[state.bucketIndex] || null;
}

function currentMark() {
  return state.overview?.marks?.[state.bucketIndex] || null;
}

function bucketRank(zoneId) {
  const bucket = currentBucket();
  if (!bucket) return 0;
  const order = Object.entries(bucket.zones)
    .map(([id, value]) => ({ id, heat: value.heat }))
    .sort((a, b) => b.heat - a.heat);
  return order.findIndex((item) => item.id === zoneId) + 1;
}

function zoneView(zone) {
  if (isLive()) {
    return {
      heat: zone.heat,
      posts: zone.posts,
      sentiment: zone.sentiment,
      negativeRatio: zone.negativeRatio,
      rank: zone.rank,
      alert: zone.alert,
      delta: zone.delta
    };
  }
  const bucket = currentBucket();
  const data = bucket?.zones[zone.id] || { heat: 0, posts: 0, positive: 0, neutral: 0, negative: 0 };
  const negativeRatio = data.posts ? data.negative / data.posts : 0;
  const rank = bucketRank(zone.id);
  const alert =
    data.posts >= 2 && rank <= 2 && negativeRatio > 0.2
      ? {
          level: 'warn',
          title: '负面情绪偏高',
          text: `负面占比 ${pct(negativeRatio)}%，热度排名第 ${rank}`,
          advice: '回放时间片内的预警，仅作态势参考'
        }
      : null;
  return {
    heat: data.heat,
    posts: data.posts,
    sentiment: { positive: data.positive, neutral: data.neutral, negative: data.negative },
    negativeRatio,
    rank,
    alert,
    delta: null,
    replay: true
  };
}

function heatClass(heat, posts) {
  if (!posts) return 'is-idle';
  if (heat <= 20) return 'h1';
  if (heat <= 40) return 'h2';
  if (heat <= 60) return 'h3';
  if (heat <= 80) return 'h4';
  return 'h5';
}

function sentClass(ratio, posts) {
  if (!posts || ratio <= 0.01) return 's0';
  if (ratio <= 0.15) return 's1';
  if (ratio <= 0.3) return 's2';
  if (ratio <= 0.5) return 's3';
  return 's4';
}

/* ---------- 相机：缩放与平移 ---------- */

function applyCamera() {
  const { x, y, w, h } = state.camera;
  svg.setAttribute('viewBox', `${x.toFixed(1)} ${y.toFixed(1)} ${w.toFixed(1)} ${h.toFixed(1)}`);
  zoomInfo.textContent = `${Math.round((720 / w) * 100)}%`;
}

function zoomAt(factor, ratioX, ratioY) {
  const camera = state.camera;
  const nextW = clamp(camera.w * factor, 300, 720);
  const nextH = nextW * (480 / 720);
  const anchorX = camera.x + ratioX * camera.w;
  const anchorY = camera.y + ratioY * camera.h;
  camera.x = clamp(anchorX - ratioX * nextW, 0, 720 - nextW);
  camera.y = clamp(anchorY - ratioY * nextH, 0, 480 - nextH);
  camera.w = nextW;
  camera.h = nextH;
  applyCamera();
}

function resetCamera() {
  state.camera = { x: 0, y: 0, w: 720, h: 480 };
  applyCamera();
}

let drag = null;
let suppressClick = false;

svg.addEventListener('pointerdown', (event) => {
  if (event.button !== 0) return;
  drag = {
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    cameraX: state.camera.x,
    cameraY: state.camera.y,
    moved: false,
    captured: false
  };
});

svg.addEventListener('pointermove', (event) => {
  if (!drag || event.pointerId !== drag.pointerId) return;
  const rect = svg.getBoundingClientRect();
  const dx = event.clientX - drag.startX;
  const dy = event.clientY - drag.startY;
  if (!drag.moved && Math.hypot(dx, dy) > 4) {
    drag.moved = true;
    drag.captured = true;
    svg.setPointerCapture(event.pointerId);
  }
  if (!drag.moved) return;
  state.camera.x = clamp(drag.cameraX - (dx / rect.width) * state.camera.w, 0, 720 - state.camera.w);
  state.camera.y = clamp(drag.cameraY - (dy / rect.height) * state.camera.h, 0, 480 - state.camera.h);
  applyCamera();
  svg.classList.add('is-dragging');
});

function endDrag(event) {
  if (!drag || event.pointerId !== drag.pointerId) return;
  svg.classList.remove('is-dragging');
  if (drag.captured && svg.hasPointerCapture(event.pointerId)) {
    svg.releasePointerCapture(event.pointerId);
  }
  suppressClick = drag.moved;
  drag = null;
}

svg.addEventListener('pointerup', endDrag);
svg.addEventListener('pointercancel', endDrag);

svg.addEventListener(
  'wheel',
  (event) => {
    event.preventDefault();
    const rect = svg.getBoundingClientRect();
    const ratioX = (event.clientX - rect.left) / rect.width;
    const ratioY = (event.clientY - rect.top) / rect.height;
    zoomAt(event.deltaY > 0 ? 1.16 : 1 / 1.16, ratioX, ratioY);
  },
  { passive: false }
);

$('#zoomIn').addEventListener('click', () => zoomAt(0.8, 0.5, 0.5));
$('#zoomOut').addEventListener('click', () => zoomAt(1.25, 0.5, 0.5));
$('#zoomReset').addEventListener('click', resetCamera);

/* ---------- 渲染 ---------- */

function renderStats() {
  const summary = state.overview.summary;
  const windowLabel = state.overview.windows.find((item) => item.key === state.window)?.label || '';
  const cards = [
    {
      label: '窗口动态',
      value: summary.posts,
      hint: `${windowLabel} · 环比 ${deltaText(summary.delta)}`,
      tone: deltaClass(summary.delta)
    },
    { label: '活跃区块', value: `${summary.activeZones}/5`, hint: '窗口内有动态的区块' },
    {
      label: '最热区块',
      value: summary.hottest?.name || '—',
      hint: summary.hottest ? `热度指数 ${summary.hottest.heat}` : '暂无数据',
      compact: true
    },
    {
      label: '负面占比',
      value: pct(summary.negativeRatio),
      hint: summary.alerts ? `${summary.alerts} 个区块触发预警` : '暂无区块预警',
      warn: summary.alerts > 0
    }
  ];

  const row = $('#twinStats');
  row.replaceChildren(
    ...cards.map((card) => {
      const box = el('div', 'statcard');
      box.append(el('span', 'statcard__label', card.label));
      const value = el('span', 'statcard__value', String(card.value));
      if (card.compact) value.classList.add('statcard__value--sm');
      if (card.warn) value.style.color = 'var(--negative)';
      const hint = el('span', 'statcard__hint', card.hint);
      if (card.tone) hint.classList.add(card.tone);
      box.append(value, hint);
      return box;
    })
  );
}

function renderAlertsStrip() {
  const strip = $('#alertStrip');
  const alerts = state.overview.alerts || [];
  strip.hidden = alerts.length === 0;
  if (!alerts.length) {
    strip.replaceChildren();
    return;
  }
  strip.replaceChildren(
    el('span', 'twin-alertstrip__title', '预警'),
    ...alerts.map((alert) => {
      const chip = el('button', 'twin-alertchip');
      chip.type = 'button';
      chip.dataset.zone = alert.zoneId;
      chip.append(el('strong', '', alert.zoneName), el('span', '', alert.text));
      return chip;
    })
  );
}

function renderMap() {
  if (!state.overview) return;
  const live = isLive();
  const sentLayer = state.layer === 'sent';

  state.overview.zones.forEach((zone) => {
    const group = svg.querySelector(`[data-zone="${zone.id}"]`);
    if (!group) return;
    const view = zoneView(zone);

    group.classList.remove('h1', 'h2', 'h3', 'h4', 'h5', 's0', 's1', 's2', 's3', 's4', 'is-idle', 'is-selected', 'has-alert');
    group.classList.add(heatClass(view.heat, view.posts));
    if (sentLayer) group.classList.add(sentClass(view.negativeRatio, view.posts));
    if (zone.id === state.zoneId) group.classList.add('is-selected');
    if (view.alert) group.classList.add('has-alert');

    const heatLabel = group.querySelector('.twin-block__heat');
    if (heatLabel) {
      heatLabel.textContent = sentLayer
        ? (view.posts ? `${Math.round(view.negativeRatio * 100)}%` : '—')
        : String(view.heat);
    }
    group.setAttribute(
      'aria-label',
      `${zone.name}，热度 ${view.heat}，讨论 ${view.posts} 条，负面占比 ${pct(view.negativeRatio)}`
    );
  });

  dotLayer.replaceChildren();
  if (!live) return;

  state.overview.zones.forEach((zone) => {
    const area = DOT_AREA[zone.id];
    if (!area) return;
    zone.dots.forEach((dot) => {
      const circle = document.createElementNS(NS, 'circle');
      const cx = area.cx + (dot.x - 0.5) * area.rx * 2;
      const cy = area.cy + (dot.y - 0.5) * area.ry * 2;
      circle.setAttribute('cx', cx.toFixed(1));
      circle.setAttribute('cy', cy.toFixed(1));
      circle.setAttribute('r', String(dot.size));
      circle.setAttribute('class', `twin-dot twin-dot--${dot.sentiment}`);
      if (dot.sentiment === 'negative') circle.classList.add('is-pulse');
      dotLayer.append(circle);
    });
  });
}

function renderRail() {
  const live = isLive();
  zoneRail.replaceChildren(
    ...state.overview.zones.map((zone) => {
      const view = zoneView(zone);
      const row = el('button', 'twin-rail__row');
      row.type = 'button';
      row.dataset.zone = zone.id;
      if (zone.id === state.zoneId) row.classList.add('is-active');

      const top = el('span', 'twin-rail__top');
      top.append(el('b', '', zone.name));
      if (live) top.append(el('em', `twin-rail__delta ${deltaClass(view.delta)}`, deltaText(view.delta)));
      else top.append(el('em', 'twin-rail__delta is-muted', '回放'));

      const bar = el('span', 'twin-rail__bar');
      const fill = el('i', '');
      fill.style.width = `${view.heat}%`;
      bar.append(fill);

      const foot = el('span', 'twin-rail__foot');
      foot.append(el('strong', '', String(view.heat)), el('span', '', `热度 · ${view.posts} 条`));
      row.append(top, bar, foot);
      return row;
    })
  );
}

function renderPanel() {
  if (!state.overview) return;
  const zone = state.overview.zones.find((item) => item.id === state.zoneId);
  if (!zone) return;

  const live = isLive();
  const view = zoneView(zone);
  const detail = state.zoneDetail?.zone?.id === zone.id ? state.zoneDetail : null;
  const sentiment = view.sentiment;
  const windowLabel = state.overview.windows.find((item) => item.key === state.window)?.label || '';

  $('#zoneName').textContent = zone.name;
  $('#zoneMeta').textContent = live
    ? `最近更新 ${fmtTime(state.overview.generatedAt)} · ${windowLabel}窗口`
    : `回放 ${currentBucket()?.label || ''} · ${windowLabel}窗口`;
  $('#zoneRank').textContent = `#${view.rank}`;

  $('#zoneHeat').textContent = String(view.heat);
  $('#zonePosts').textContent = String(view.posts);
  $('#zoneNeg').textContent = pct(view.negativeRatio);
  $('#zoneNegHint').textContent = view.posts ? '' : '暂无讨论';

  const alertBox = $('#zoneAlert');
  if (view.alert) {
    alertBox.hidden = false;
    alertBox.replaceChildren(
      el('strong', '', view.alert.title),
      el('span', '', view.alert.text),
      el('em', '', view.alert.advice)
    );
  } else {
    alertBox.hidden = true;
    alertBox.replaceChildren();
  }

  const total = sentiment.positive + sentiment.neutral + sentiment.negative;
  const share = (value) => (total ? (value / total) * 100 : 0);
  const bar = $('#zoneSentBar');
  bar.replaceChildren();
  [
    ['positive', sentiment.positive, '#37B24D'],
    ['neutral', sentiment.neutral, '#93A5A0'],
    ['negative', sentiment.negative, '#F03E3E']
  ].forEach(([key, value, color]) => {
    const seg = el('span', `sentimentbar__seg sentimentbar__seg--${key}`);
    seg.style.width = `${share(value)}%`;
    seg.style.background = color;
    bar.append(seg);
  });
  $('#zoneSentText').textContent = `正 ${sentiment.positive} / 中 ${sentiment.neutral} / 负 ${sentiment.negative}`;

  const deltaNode = $('#zoneDelta');
  if (live && detail) {
    deltaNode.textContent = deltaText(detail.zone.delta);
    deltaNode.className = deltaClass(detail.zone.delta);
  } else {
    deltaNode.textContent = '—';
    deltaNode.className = '';
  }
  $('#zoneActive').textContent = detail ? `${detail.zone.activeBuckets}/${state.overview.timeline.length} 片` : '—';
  $('#zoneFirst').textContent = detail ? fmtTime(detail.zone.firstAt) : '—';
  $('#zoneListed').textContent = detail ? fmtTime(detail.zone.listedAt) : '—';
  $('#zonePeak').textContent = detail ? `${fmtTime(detail.zone.peakAt)} · ${detail.zone.peakHeat}` : '—';
  $('#zoneHot').textContent = live
    ? zone.hotspot?.content || '暂无动态'
    : '回放模式不展示动态正文';

  renderSpark(detail?.zone.trend || zone.trend, state.bucketIndex, live ? detail?.zone.projection : null);

  projectBtn.disabled = !live || !detail;
  postsBtn.disabled = !live || !detail;
  replayHint.hidden = live;
  if (!live || !detail) {
    projectionBox.hidden = true;
    postList.hidden = true;
  }
  if (live && detail) {
    if (!projectionBox.hidden) renderProjection(detail.zone.projection);
    if (!postList.hidden) renderPosts(detail.posts);
  }
}

function sparkPoint(index, value, width, height, padLeft, padTop) {
  const n = state.overview?.timeline.length || 1;
  const plotWidth = width - padLeft - 46;
  const plotHeight = height - padTop - 22;
  const x = padLeft + (index / Math.max(1, n - 1)) * plotWidth;
  const y = padTop + (1 - Math.max(0, Math.min(100, value)) / 100) * plotHeight;
  return { x, y, plotWidth, plotHeight };
}

function renderSpark(trend, markerIndex, projection) {
  const width = 300;
  const height = 96;
  const padLeft = 8;
  const padTop = 10;
  const points = trend.map((item, index) => sparkPoint(index, item.heat, width, height, padLeft, padTop));
  const line = points.map((point) => `${point.x.toFixed(1)},${point.y.toFixed(1)}`).join(' ');
  const area = points.length
    ? `M ${points[0].x.toFixed(1)} ${(height - 22).toFixed(1)} L ${line.replaceAll(',', ' ')} L ${points[points.length - 1].x.toFixed(1)} ${(height - 22).toFixed(1)} Z`
    : '';

  const last = points[points.length - 1];
  const marker = points[Math.max(0, Math.min(points.length - 1, markerIndex ?? points.length - 1))];
  const projectionMarkup = projection && last
    ? (() => {
        const endX = width - 10;
        const highY = padTop + (1 - projection.high / 100) * (height - padTop - 22);
        const lowY = padTop + (1 - projection.low / 100) * (height - padTop - 22);
        return `
          <path d="M ${last.x.toFixed(1)} ${last.y.toFixed(1)} L ${endX} ${highY.toFixed(1)}" class="spark-proj"></path>
          <path d="M ${last.x.toFixed(1)} ${last.y.toFixed(1)} L ${endX} ${lowY.toFixed(1)}" class="spark-proj"></path>
          <path d="M ${endX} ${highY.toFixed(1)} L ${endX} ${lowY.toFixed(1)}" class="spark-proj"></path>
          <text x="${endX - 2}" y="${(highY - 4).toFixed(1)}" text-anchor="end" class="spark-label">推演</text>
        `;
      })()
    : '';

  const firstLabel = trend[0]?.label || '';
  const lastLabel = trend[trend.length - 1]?.label || '';

  $('#zoneSpark').innerHTML = `
    <svg viewBox="0 0 ${width} ${height}" role="img" aria-label="区块热度曲线">
      <line x1="${padLeft}" y1="${height - 22}" x2="${width - 46}" y2="${height - 22}" class="spark-grid"></line>
      <line x1="${padLeft}" y1="${padTop + (height - padTop - 22) / 2}" x2="${width - 46}" y2="${padTop + (height - padTop - 22) / 2}" class="spark-grid spark-grid--dash"></line>
      <path d="${area}" class="spark-area"></path>
      <polyline points="${line}" class="spark-line"></polyline>
      ${projectionMarkup}
      <line x1="${marker.x.toFixed(1)}" y1="${padTop}" x2="${marker.x.toFixed(1)}" y2="${height - 22}" class="spark-cursor"></line>
      <circle cx="${marker.x.toFixed(1)}" cy="${marker.y.toFixed(1)}" r="3" class="spark-dot"></circle>
      <text x="${padLeft}" y="${height - 4}" class="spark-label">${firstLabel}</text>
      <text x="${width - 46}" y="${height - 4}" text-anchor="end" class="spark-label">${lastLabel}</text>
    </svg>
  `;
}

function renderProjection(projection) {
  const levelText = {
    high: '扩散风险较高',
    medium: '热度可能继续上升',
    cool: '热度正在回落',
    stable: '热度趋于平稳'
  };
  projectionBox.hidden = false;
  projectionBox.className = `twin-projection twin-projection--${projection.level}`;

  const range = el('div', 'twin-projection__bar');
  const band = el('i', 'twin-projection__band');
  band.style.left = `${projection.low}%`;
  band.style.width = `${Math.max(2, projection.high - projection.low)}%`;
  const now = el('b', 'twin-projection__now');
  now.style.left = `${projection.current}%`;
  range.append(band, now);

  projectionBox.replaceChildren(
    el('div', 'twin-projection__head', `态势推演 · ${levelText[projection.level] || projection.title}`),
    el('p', 'twin-projection__range', `${projection.horizon}预计 ${projection.low}—${projection.high}`),
    range,
    el('p', 'twin-projection__advice', projection.advice),
    el('span', 'twin-projection__tag', '估算值 · 基于最近 6 个采样点线性外推')
  );
}

function renderPosts(posts) {
  postList.hidden = false;
  postList.replaceChildren(
    ...posts.map((post) => {
      const item = el('li', 'twin-post');
      const head = el('div', 'twin-post__head');
      head.append(
        el('span', `emotion emotion--${post.sentiment}`, SENTIMENT_TEXT[post.sentiment] || '中性'),
        el('span', 'twin-post__score', `热度 ${post.score}`),
        post.isFirst ? el('span', 'twin-post__first', '首发') : el('span', '', '')
      );
      const body = el('p', 'twin-post__body', post.content);
      const meta = el(
        'div',
        'twin-post__meta',
        `${fmtTime(post.createdAt)} · 赞 ${post.likeCount} · 评 ${post.commentCount}`
      );
      item.append(head, body, meta);
      return item;
    })
  );
}

function renderEvents() {
  const events = state.overview.events || [];
  $('#eventMeta').textContent = events.length ? `Top ${events.length} · 按互动热度` : '窗口内暂无动态';
  if (!events.length) {
    eventStream.replaceChildren(el('li', 'twin-events__empty', '当前窗口暂无动态，发布一条试试'));
    return;
  }
  eventStream.replaceChildren(
    ...events.map((event) => {
      const item = el('li', 'twin-event');
      const button = el('button', 'twin-event__main');
      button.type = 'button';
      button.dataset.zone = event.zoneId;
      const head = el('div', 'twin-event__head');
      head.append(
        el('span', 'twin-event__zone', event.zoneName),
        el('span', `emotion emotion--${event.sentiment}`, SENTIMENT_TEXT[event.sentiment] || '中性'),
        el('span', 'twin-event__score', `热度 ${event.score}`)
      );
      const meta = el(
        'span',
        'twin-event__meta',
        `${fmtTime(event.createdAt)} · 赞 ${event.likeCount} · 评 ${event.commentCount}${event.topic ? ` · ${event.topic}` : ''}`
      );
      button.append(head, el('p', 'twin-event__body', event.content), meta);
      item.append(button);
      return item;
    })
  );
}

function renderAlertList() {
  const alerts = state.overview.alerts || [];
  $('#alertMeta').textContent = `${alerts.length} 条`;
  if (!alerts.length) {
    alertList.replaceChildren(el('p', 'twin-alertlist__empty', '当前窗口没有区块触发预警，态势平稳。'));
    return;
  }
  alertList.replaceChildren(
    ...alerts.map((alert) => {
      const card = el('button', 'twin-alertcard');
      card.type = 'button';
      card.dataset.zone = alert.zoneId;
      card.append(
        el('strong', '', `${alert.zoneName} · ${alert.title}`),
        el('span', '', alert.text),
        el('em', '', alert.advice)
      );
      return card;
    })
  );
}

function renderMarks() {
  const marks = state.overview.marks || [];
  timeMarks.replaceChildren(
    ...marks.map((mark) => {
      const button = el('button', `twin-mark${mark.alert ? ' is-alert' : ''}${mark.posts ? ' is-live' : ''}`);
      button.type = 'button';
      button.style.left = `${(mark.index / Math.max(1, marks.length - 1)) * 100}%`;
      button.title = `${mark.label} · ${mark.zoneName} ${mark.heat} · ${mark.posts} 条`;
      button.setAttribute('aria-label', button.title);
      button.dataset.index = String(mark.index);
      if (mark.index === state.bucketIndex) button.classList.add('is-current');
      return button;
    })
  );
}

function updateTimeline() {
  if (!state.overview) return;
  const last = state.overview.timeline.length - 1;
  timeSlider.max = String(last);
  timeSlider.value = String(state.bucketIndex);
  const live = isLive();
  timeLabel.textContent = live ? '实时' : `${currentBucket()?.label || ''} · 回放`;
  replayTag.hidden = live;
  syncTag.textContent = live ? '每 10 秒刷新' : '回放模式';
  twinMeta.textContent = live
    ? `更新于 ${fmtTime(state.overview.generatedAt)}`
    : `${currentBucket()?.label || ''} 时间片`;

  const mark = currentMark();
  if (!mark) {
    $('#bucketMeta').textContent = '';
  } else if (!mark.posts) {
    $('#bucketMeta').textContent = `${mark.label} · 该时间片暂无动态`;
  } else {
    $('#bucketMeta').textContent = `${mark.label} · ${mark.zoneName}最热 ${mark.heat} · ${mark.posts} 条${
      mark.negative ? ` · 负面 ${mark.negative}` : ''
    }`;
  }

  timeMarks.querySelectorAll('.twin-mark').forEach((button) => {
    button.classList.toggle('is-current', Number(button.dataset.index) === state.bucketIndex);
  });

  mapEmpty.hidden = state.overview.summary.posts > 0;
  if (!mapEmpty.hidden) {
    const button = $('#emptySwitch');
    button.textContent = state.window === '24h' ? '切到近 7 天' : '切到 24 小时';
  }
}

function applyLayer() {
  const sent = state.layer === 'sent';
  svg.classList.toggle('is-sent', sent);
  $('#legendHeat').hidden = sent;
  $('#legendSent').hidden = !sent;
  renderMap();
}

function selectZone(zoneId) {
  if (!state.overview) return;
  if (state.zoneId === zoneId && state.zoneDetail) {
    renderRail();
    return;
  }
  state.zoneId = zoneId;
  state.zoneDetail = null;
  renderMap();
  renderRail();
  renderPanel();
  loadZone(zoneId);
  if (window.matchMedia('(max-width: 900px)').matches) {
    $('#twinPanel').scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
}

async function loadZone(zoneId) {
  const data = await api(`/api/twin/zones/${encodeURIComponent(zoneId)}?window=${state.window}`);
  if (!data || data.zone?.id !== zoneId) return;
  state.zoneDetail = data;
  renderPanel();
}

async function loadOverview({ keepBucket = false } = {}) {
  const data = await api(`/api/twin/overview?window=${state.window}`);
  if (!data) {
    toast('孪生数据加载失败，稍后自动重试');
    return false;
  }
  state.overview = data;
  if (!keepBucket || state.bucketIndex == null) {
    state.bucketIndex = data.timeline.length - 1;
  }
  if (!state.zoneId || !data.zones.some((zone) => zone.id === state.zoneId)) {
    state.zoneId = data.summary.hottest?.id || data.zones[0]?.id || '';
  }
  renderStats();
  renderAlertsStrip();
  applyLayer();
  renderRail();
  renderPanel();
  renderEvents();
  renderAlertList();
  renderMarks();
  updateTimeline();
  return true;
}

async function refreshAll() {
  if (state.loading) return;
  state.loading = true;
  try {
    const ok = await loadOverview({ keepBucket: true });
    if (ok && state.zoneId) await loadZone(state.zoneId);
  } finally {
    state.loading = false;
  }
}

function stopPlay() {
  state.playing = false;
  playBtn.textContent = '播放';
  if (state.timer) {
    clearInterval(state.timer);
    state.timer = null;
  }
}

function jumpTo(index) {
  if (!state.overview) return;
  stopPlay();
  state.bucketIndex = clamp(index, 0, state.overview.timeline.length - 1);
  renderMap();
  renderRail();
  renderPanel();
  updateTimeline();
}

function startPlay() {
  if (!state.overview) return;
  const last = state.overview.timeline.length - 1;
  if (state.bucketIndex >= last) {
    state.bucketIndex = 0;
    renderMap();
    renderRail();
    renderPanel();
    updateTimeline();
  }
  state.playing = true;
  playBtn.textContent = '暂停';
  state.timer = setInterval(() => {
    if (!state.overview) return;
    if (state.bucketIndex >= state.overview.timeline.length - 1) {
      stopPlay();
      updateTimeline();
      return;
    }
    state.bucketIndex += 1;
    renderMap();
    renderRail();
    renderPanel();
    updateTimeline();
  }, 800);
}

/* ---------- 事件绑定 ---------- */

$('#twinWindowTabs').addEventListener('click', async (event) => {
  const button = event.target.closest('[data-window]');
  if (!button || button.dataset.window === state.window) return;
  stopPlay();
  state.window = button.dataset.window;
  state.bucketIndex = null;
  state.zoneDetail = null;
  $('#twinWindowTabs').querySelectorAll('.tab').forEach((tab) => {
    tab.classList.toggle('is-active', tab === button);
  });
  await refreshAll();
});

$('#layerTabs').addEventListener('click', (event) => {
  const button = event.target.closest('[data-layer]');
  if (!button || button.dataset.layer === state.layer) return;
  state.layer = button.dataset.layer;
  $('#layerTabs').querySelectorAll('.tab').forEach((tab) => {
    tab.classList.toggle('is-active', tab === button);
  });
  applyLayer();
});

svg.querySelectorAll('.twin-block').forEach((group) => {
  const zoneId = group.dataset.zone;
  group.addEventListener('click', () => {
    if (suppressClick) {
      suppressClick = false;
      return;
    }
    selectZone(zoneId);
  });
  group.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      selectZone(zoneId);
    }
  });
  group.addEventListener('mouseenter', (event) => {
    const zone = state.overview?.zones.find((item) => item.id === zoneId);
    if (!zone) return;
    const view = zoneView(zone);
    tip.replaceChildren(
      el('strong', '', zone.name),
      el('span', '', `热度 ${view.heat} · 讨论 ${view.posts} 条`),
      el('span', '', `负面占比 ${pct(view.negativeRatio)}`)
    );
    tip.hidden = false;
    moveTip(event);
  });
  group.addEventListener('mousemove', moveTip);
  group.addEventListener('mouseleave', () => {
    tip.hidden = true;
  });
});

function moveTip(event) {
  const rect = mapBox.getBoundingClientRect();
  const x = event.clientX - rect.left;
  const y = event.clientY - rect.top;
  tip.style.left = `${Math.min(rect.width - 160, Math.max(8, x + 14))}px`;
  tip.style.top = `${Math.max(8, y - 12)}px`;
}

zoneRail.addEventListener('click', (event) => {
  const row = event.target.closest('[data-zone]');
  if (row) selectZone(row.dataset.zone);
});

zoneRail.addEventListener('mouseover', (event) => {
  const row = event.target.closest('[data-zone]');
  if (!row) return;
  svg.querySelectorAll('.twin-block').forEach((group) => {
    group.classList.toggle('is-hover', group.dataset.zone === row.dataset.zone);
  });
});

zoneRail.addEventListener('mouseleave', () => {
  svg.querySelectorAll('.twin-block').forEach((group) => group.classList.remove('is-hover'));
});

$('#alertStrip').addEventListener('click', (event) => {
  const chip = event.target.closest('[data-zone]');
  if (chip) selectZone(chip.dataset.zone);
});

eventStream.addEventListener('click', (event) => {
  const button = event.target.closest('[data-zone]');
  if (button) selectZone(button.dataset.zone);
});

alertList.addEventListener('click', (event) => {
  const card = event.target.closest('[data-zone]');
  if (card) selectZone(card.dataset.zone);
});

timeMarks.addEventListener('click', (event) => {
  const mark = event.target.closest('[data-index]');
  if (mark) jumpTo(Number(mark.dataset.index));
});

timeSlider.addEventListener('input', () => {
  if (!state.overview) return;
  stopPlay();
  state.bucketIndex = Number(timeSlider.value);
  renderMap();
  renderRail();
  renderPanel();
  updateTimeline();
});

playBtn.addEventListener('click', () => {
  if (state.playing) stopPlay();
  else startPlay();
});

$('#liveBtn').addEventListener('click', async () => {
  stopPlay();
  if (!state.overview) return;
  state.bucketIndex = state.overview.timeline.length - 1;
  renderMap();
  renderRail();
  renderPanel();
  updateTimeline();
  await refreshAll();
});

$('#emptySwitch').addEventListener('click', async () => {
  state.window = state.window === '24h' ? '7d' : '24h';
  state.bucketIndex = null;
  state.zoneDetail = null;
  $('#twinWindowTabs').querySelectorAll('.tab').forEach((tab) => {
    tab.classList.toggle('is-active', tab.dataset.window === state.window);
  });
  await refreshAll();
});

projectBtn.addEventListener('click', () => {
  if (!state.zoneDetail || !isLive()) return;
  renderProjection(state.zoneDetail.zone.projection);
});

postsBtn.addEventListener('click', () => {
  if (!state.zoneDetail || !isLive()) return;
  if (postList.hidden) renderPosts(state.zoneDetail.posts);
  else postList.hidden = true;
});

setInterval(() => {
  if (document.hidden || state.playing || !isLive() || state.loading) return;
  if (window.CampusRouter?.current !== 'twin') return;
  refreshAll();
}, 10_000);

window.CampusViews = window.CampusViews || {};
window.CampusViews.twin = { refresh: refreshAll };

applyCamera();
refreshAll();
})();
