// 生成数字孪生模块分层 DFD 图（SVG → PNG）
const sharp = require('./docs/prd/word-build/node_modules/sharp');
const fs = require('fs');
const path = require('path');

const OUT = path.join(__dirname, 'dfd_images');

// ============================================================
// 辅助函数：画矩形、椭圆、箭头等
// ============================================================
function rect(x, y, w, h, fill, stroke, label, labelYOffset = h/2+5) {
  return `
    <rect x="${x}" y="${y}" width="${w}" height="${h}" rx="6" ry="6"
          fill="${fill}" stroke="${stroke}" stroke-width="2"/>
    ${label ? `<text x="${x+w/2}" y="${y+labelYOffset}" text-anchor="middle"
              font-family="Microsoft YaHei, Arial" font-size="14" font-weight="bold"
              fill="#333">${label}</text>` : ''}
  `;
}

function ellipse(cx, cy, rx, ry, fill, stroke, label) {
  return `
    <ellipse cx="${cx}" cy="${cy}" rx="${rx}" ry="${ry}"
             fill="${fill}" stroke="${stroke}" stroke-width="2"/>
    ${label ? `<text x="${cx}" y="${cy+5}" text-anchor="middle"
              font-family="Microsoft YaHei, Arial" font-size="14" font-weight="bold"
              fill="#333">${label}</text>` : ''}
  `;
}

// 数据存储：双横线开口矩形
function datastore(x, y, w, h, label, num) {
  return `
    <rect x="${x}" y="${y}" width="${w}" height="${h}"
          fill="#FFF3E0" stroke="#E65100" stroke-width="2"/>
    <line x1="${x}" y1="${y+4}" x2="${x+w}" y2="${y+4}" stroke="#E65100" stroke-width="2"/>
    <line x1="${x}" y1="${y+h-4}" x2="${x+w}" y2="${y+h-4}" stroke="#E65100" stroke-width="2"/>
    <text x="${x+w/2}" y="${y+h/2+5}" text-anchor="middle"
          font-family="Microsoft YaHei, Arial" font-size="13"
          fill="#E65100">${label}</text>
    <text x="${x+8}" y="${y+14}" font-family="Arial" font-size="11"
          fill="#E65100" font-weight="bold">${num}</text>
  `;
}

// 箭头线
function arrow(x1, y1, x2, y2, label, labelOffset = {dx:0, dy:-10}) {
  const markerId = 'arr';
  return `
    <defs>
      <marker id="${markerId}" markerWidth="10" markerHeight="7"
              refX="10" refY="3.5" orient="auto">
        <polygon points="0 0, 10 3.5, 0 7" fill="#555"/>
      </marker>
    </defs>
    <line x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}"
          stroke="#555" stroke-width="1.8" marker-end="url(#${markerId})"/>
    ${label ? `<text x="${(x1+x2)/2+labelOffset.dx}" y="${(y1+y2)/2+labelOffset.dy}"
              text-anchor="middle" font-family="Microsoft YaHei, Arial"
              font-size="11" fill="#555" font-weight="500">${label}</text>` : ''}
  `;
}

// 双向箭头（数据流双向）
function biarrow(x1, y1, x2, y2, label, labelOffset = {dx:0, dy:-10}) {
  return `
    ${arrow(x1, y1, x2, y2, null)}
    <defs>
      <marker id="arrL" markerWidth="10" markerHeight="7"
              refX="0" refY="3.5" orient="auto">
        <polygon points="10 0, 0 3.5, 10 7" fill="#555"/>
      </marker>
    </defs>
    <line x1="${x2}" y1="${y2}" x2="${x1}" y2="${y1}"
          stroke="#555" stroke-width="1.8" marker-end="url(#arrL)"/>
    ${label ? `<text x="${(x1+x2)/2+labelOffset.dx}" y="${(y1+y2)/2+labelOffset.dy}"
              text-anchor="middle" font-family="Microsoft YaHei, Arial"
              font-size="11" fill="#555" font-weight="500">${label}</text>` : ''}
  `;
}

function wrapSvg(w, h, body) {
  return `<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">
  <rect width="${w}" height="${h}" fill="#FAFAFA"/>
  ${body}
</svg>`;
}

async function save(name, svg, scale = 2) {
  const w = svg.match(/width="(\d+)"/)[1];
  const h = svg.match(/height="(\d+)"/)[1];
  await sharp(Buffer.from(svg)).resize({ width: w * scale, height: h * scale }).png().toFile(path.join(OUT, name));
  console.log(`Saved ${name}`);
}

// ============================================================
// 图 1：上下文图 (Context Diagram)
// ============================================================
function contextDiagram() {
  let body = '';

  // 外部实体：学生/用户
  body += rect(60, 120, 120, 60, '#E3F2FD', '#1565C0', '学生 / 用户');
  // 外部实体：管理员 / 审核员
  body += rect(60, 340, 120, 60, '#E8F5E9', '#2E7D32', '管理员 / 审核员');
  // 外部实体：规则引擎
  body += rect(780, 120, 120, 60, '#FFF3E0', '#E65100', '规则引擎');
  // 外部实体：AI 情绪分析
  body += rect(780, 340, 120, 60, '#F3E5F5', '#6A1B9A', 'AI 情绪分析');

  // 核心处理：数字孪生系统
  body += ellipse(450, 230, 140, 70, '#FFEBEE', '#C62828', 'P0 校园舆情数字孪生');

  // 数据流
  body += arrow(180, 150, 310, 200, '帖子/评论/点赞');
  body += arrow(310, 260, 180, 370, '沙盘视图 / 预警');
  body += arrow(310, 200, 180, 150, '舆情趋势反馈', {dx:0, dy:14});

  body += arrow(780, 150, 590, 200, '风险评分/等级');
  body += arrow(590, 260, 780, 370, '情绪标签/得分');
  body += arrow(590, 200, 780, 150, '待审核文本', {dx:0, dy:14});

  // 标题
  body += `<text x="450" y="40" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="20" font-weight="bold" fill="#1a237e">
          图1 数字孪生模块 — 上下文数据流图（Context Diagram）</text>`;

  return wrapSvg(960, 480, body);
}

// ============================================================
// 图 2：顶层图 Level 0
// ============================================================
function level0() {
  let body = '';

  // 外部实体
  body += rect(30, 80, 110, 50, '#E3F2FD', '#1565C0', '学生/用户');
  body += rect(30, 420, 110, 50, '#E8F5E9', '#2E7D32', '管理员');
  body += rect(820, 80, 110, 50, '#FFF3E0', '#E65100', '规则引擎');
  body += rect(820, 420, 110, 50, '#F3E5F5', '#6A1B9A', 'AI情绪');

  // 处理过程
  const procs = [
    { x: 200, y: 80,  label: 'P1 数据采集', w: 140, h: 50 },
    { x: 400, y: 80,  label: 'P2 区域聚合', w: 140, h: 50 },
    { x: 600, y: 80,  label: 'P3 时间序列', w: 140, h: 50 },
    { x: 200, y: 240, label: 'P4 热度计算', w: 140, h: 50 },
    { x: 400, y: 240, label: 'P5 推演预测', w: 140, h: 50 },
    { x: 600, y: 240, label: 'P6 预警排序', w: 140, h: 50 },
    { x: 400, y: 380, label: 'P7 视图生成', w: 140, h: 50 },
  ];
  procs.forEach(p => {
    body += ellipse(p.x + p.w/2, p.y + p.h/2, p.w/2, p.h/2, '#FFEBEE', '#C62828', p.label);
  });

  // 数据存储
  body += datastore(200, 160, 100, 40, '帖子库 posts', 'D1');
  body += datastore(400, 160, 100, 40, '评论库 comments', 'D2');
  body += datastore(600, 160, 100, 40, '点赞库 likes', 'D3');
  body += datastore(760, 260, 100, 40, '用户库 users', 'D4');

  // 数据流（外部 → P1）
  body += arrow(140, 105, 200, 105, '发帖/评论/点赞');
  body += arrow(720, 105, 820, 105, '待审核文本');
  body += arrow(820, 110, 720, 110, '风险标记');
  body += arrow(720, 120, 820, 120, '文本内容', {dx:0, dy:6});
  body += arrow(820, 445, 720, 445, '情绪分析请求', {dx:0, dy:-8});
  body += arrow(720, 445, 820, 445, '情绪标签');

  // P1 → 数据存储
  body += arrow(270, 130, 250, 160);
  body += arrow(300, 105, 400, 105, '聚合请求');
  body += arrow(470, 130, 450, 160);
  body += arrow(670, 130, 650, 160);

  // P2 区域聚合 ↔ 数据存储
  body += biarrow(250, 200, 270, 160, '帖子/评论数据');
  body += biarrow(450, 200, 450, 160);
  body += biarrow(650, 200, 650, 160);

  // P2 → P3 → P4 → P5 → P6
  body += arrow(470, 105, 600, 105, '按区域聚合数据');
  body += arrow(670, 105, 270, 240, '时间桶数据', {dx:30, dy:-20});
  body += arrow(340, 265, 400, 265, '权重/热度');
  body += arrow(540, 265, 600, 265, '当前热度');
  body += arrow(670, 265, 470, 380, '排名/预警/事件');

  // P7 → 管理员
  body += arrow(300, 405, 140, 445, '沙盘视图/预警/事件流');

  // 用户库关联
  body += biarrow(700, 265, 760, 280, '用户信息');

  // 标题
  body += `<text x="470" y="30" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="20" font-weight="bold" fill="#1a237e">
          图2 数字孪生模块 — 顶层数据流图（Level 0）</text>`;

  return wrapSvg(960, 520, body);
}

// ============================================================
// 图 3：P4 热度计算 的 1 层展开
// ============================================================
function level1() {
  let body = '';

  // 外部数据来源（数据存储）
  body += datastore(60, 60, 120, 40, '帖子库 posts', 'D1');
  body += datastore(60, 160, 120, 40, '评论库 comments', 'D2');
  body += datastore(60, 260, 120, 40, '点赞库 likes', 'D3');
  body += datastore(60, 360, 120, 40, '分享计数', 'D5');

  // P4 的子处理
  body += ellipse(380, 80, 90, 35, '#FFCDD2', '#C62828', 'P4.1 交互权重');
  body += ellipse(600, 80, 90, 35, '#FFCDD2', '#C62828', 'P4.2 时间衰减');
  body += ellipse(380, 200, 90, 35, '#FFCDD2', '#C62828', 'P4.3 归一化');
  body += ellipse(600, 200, 90, 35, '#FFCDD2', '#C62828', 'P4.4 热度百分比');
  body += ellipse(380, 320, 90, 35, '#FFCDD2', '#C62828', 'P4.5 排名计算');
  body += ellipse(600, 320, 90, 35, '#FFCDD2', '#C62828', 'P4.6 历史对比');

  // 输出
  body += rect(820, 200, 110, 50, '#E8F5E9', '#2E7D32', '热度/排名/Δ');

  // 数据流
  body += biarrow(180, 80, 290, 80, 'content/emotion');
  body += biarrow(180, 180, 290, 80, 'comment_count', {dx:0, dy:-30});
  body += biarrow(180, 280, 290, 80, 'like_count', {dx:0, dy:-60});
  body += biarrow(180, 380, 290, 80, 'share_count', {dx:0, dy:-90});

  body += arrow(470, 80, 510, 80, '权重 W');
  body += arrow(470, 80, 380, 200, '权重 W 原始值', {dx:-20, dy:0});
  body += arrow(690, 80, 600, 200, '衰减后权重');

  body += arrow(470, 200, 510, 200, 'maxWeight');
  body += arrow(470, 200, 380, 320, '归一化权重', {dx:-20, dy:0});
  body += arrow(690, 200, 600, 320, '热度%');

  body += arrow(470, 320, 510, 320, '排名');
  body += arrow(690, 320, 820, 225, '热度/排名/Δ%');

  // 时间衰减的依据
  body += rect(820, 60, 110, 50, '#FFF9C4', '#F57F17', '时间窗口');
  body += arrow(820, 110, 690, 80, '窗口配置');

  // 历史数据来源
  body += rect(820, 360, 110, 50, '#D1C4E9', '#4527A0', '上一窗口权重');
  body += arrow(820, 360, 690, 320, 'previousTotals', {dx:0, dy:20});

  // 标题
  body += `<text x="470" y="30" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="18" font-weight="bold" fill="#1a237e">
          图3 P4 热度计算 — 1层展开数据流图</text>`;

  // 公式标注
  body += `<text x="380" y="130" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            W = 3 + 3·C + L + 5·S</text>`;
  body += `<text x="600" y="130" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            decay = 0.5^(t/30)  (30m窗口)</text>`;
  body += `<text x="600" y="250" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            heat = W/max(W) × 100</text>`;

  return wrapSvg(960, 450, body);
}

// ============================================================
// 图 4：P6 预警与排序 的 1 层展开（判定表图）
// ============================================================
function level1Alert() {
  let body = '';

  // 输入数据
  body += rect(60, 60, 140, 40, '#E3F2FD', '#1565C0', '区域热度/排名');
  body += rect(60, 140, 140, 40, '#E3F2FD', '#1565C0', '区域负面比例');
  body += rect(60, 220, 140, 40, '#E3F2FD', '#1565C0', '区域帖子数');
  body += rect(60, 300, 140, 40, '#E3F2FD', '#1565C0', '桶负面比例');

  // 子处理
  body += ellipse(400, 80, 100, 38, '#FFCDD2', '#C62828', 'P6.1 区域预警');
  body += ellipse(400, 180, 100, 38, '#FFCDD2', '#C62828', 'P6.2 桶预警标记');
  body += ellipse(400, 280, 100, 38, '#FFCDD2', '#C62828', 'P6.3 事件流排序');
  body += ellipse(700, 180, 100, 38, '#FFCDD2', '#C62828', 'P6.4 总预警生成');

  // 输出
  body += rect(880, 180, 80, 50, '#E8F5E9', '#2E7D32', '预警列表');
  body += rect(880, 260, 80, 50, '#E8F5E9', '#2E7D32', '事件流 Top12');

  // 数据流
  body += arrow(200, 80, 300, 80, 'rank');
  body += arrow(200, 160, 300, 180, 'negativeRatio', {dx:-20, dy:0});
  body += arrow(200, 240, 300, 180, 'posts', {dx:-20, dy:0});
  body += arrow(200, 320, 300, 280, 'bucket.negRatio');

  body += arrow(500, 80, 600, 180, 'warn');
  body += arrow(500, 180, 600, 180, 'bucket.alert');
  body += arrow(500, 280, 600, 180, 'events.top');

  body += arrow(800, 180, 880, 205, 'alerts[]');
  body += arrow(700, 218, 880, 285, 'sorted events');

  // 判定条件标注
  body += `<text x="400" y="130" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            rank LE 2 AND posts GE 2 AND negRatio GT 20%</text>`;
  body += `<text x="400" y="230" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            bucket.posts GE 2 AND negRatio GE 25%</text>`;
  body += `<text x="400" y="330" text-anchor="middle" font-family="Arial"
            font-size="11" fill="#555" font-style="italic">
            按 weight 降序 Top12</text>`;

  // 标题
  body += `<text x="480" y="30" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="18" font-weight="bold" fill="#1a237e">
          图4 P6 预警与排序 — 1层展开数据流图</text>`;

  return wrapSvg(980, 400, body);
}

// ============================================================
// 图 5：P5 推演预测（判定树 + 风险分级）
// ============================================================
function level1Project() {
  let body = '';

  // 子处理
  body += ellipse(300, 60, 90, 35, '#FFCDD2', '#C62828', 'P5.1 线性回归');
  body += ellipse(550, 60, 90, 35, '#FFCDD2', '#C62828', 'P5.2 波动率计算');
  body += ellipse(425, 180, 100, 35, '#FFCDD2', '#C62828', 'P5.3 分级判定');

  // 判定树图
  body += `<g transform="translate(80, 280)">`;
  body += `<rect x="0" y="0" width="820" height="230" fill="white" stroke="#999" stroke-width="1.5" rx="4"/>`;
  body += `<text x="410" y="25" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="14" font-weight="bold" fill="#C62828">判定树 — 风险分级（P5.3）</text>`;

  // 根节点
  body += `<ellipse cx="410" cy="60" rx="120" ry="28" fill="#FFF9C4" stroke="#F57F17" stroke-width="2"/>`;
  body += `<text x="410" y="65" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="12" fill="#F57F17" font-weight="bold">预测热度区间 [low, high]</text>`;

  // 分支 1：high > 85 AND negRatio > 15%
  body += `<line x1="340" y1="85" x2="180" y2="130" stroke="#C62828" stroke-width="1.8"/>`;
  body += `<rect x="40" y="100" width="280" height="50" rx="6" fill="#FFEBEE" stroke="#C62828" stroke-width="1.8"/>`;
  body += `<text x="180" y="120" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="11" fill="#C62828" font-weight="bold">high 大于 85 且 negRatio 大于 15%</text>`;
  body += `<text x="180" y="140" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="12" fill="#C62828" font-weight="bold">HIGH：扩散风险较高</text>`;

  // 分支 2：high >= 60
  body += `<line x1="410" y1="88" x2="410" y2="130" stroke="#FB8C00" stroke-width="1.8"/>`;
  body += `<rect x="310" y="100" width="200" height="50" rx="6" fill="#FFF3E0" stroke="#FB8C00" stroke-width="1.8"/>`;
  body += `<text x="410" y="120" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="11" fill="#FB8C00" font-weight="bold">high >= 60</text>`;
  body += `<text x="410" y="140" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="12" fill="#FB8C00" font-weight="bold">MEDIUM：热度上升中</text>`;

  // 分支 3：low < currentHeat - 10
  body += `<line x1="480" y1="85" x2="640" y2="130" stroke="#43A047" stroke-width="1.8"/>`;
  body += `<rect x="530" y="100" width="260" height="50" rx="6" fill="#E8F5E9" stroke="#43A047" stroke-width="1.8"/>`;
  body += `<text x="660" y="120" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="11" fill="#43A047" font-weight="bold">low 小于 currentHeat-10</text>`;
  body += `<text x="660" y="140" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="12" fill="#43A047" font-weight="bold">COOL：热度正在回落</text>`;

  // 默认分支
  body += `<rect x="280" y="180" width="260" height="40" rx="6" fill="#ECEFF1" stroke="#546E7A" stroke-width="1.5"/>`;
  body += `<text x="410" y="205" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="12" fill="#546E7A" font-weight="bold">其他情况 → STABLE：热度平稳</text>`;
  body += `<line x1="410" y1="100" x2="410" y2="180" stroke="#90A4AE" stroke-width="1.2" stroke-dasharray="4 2"/>`;

  body += `</g>`;

  // 输入输出箭头
  body += `<rect x="80" y="50" width="110" height="30" fill="#E3F2FD" stroke="#1565C0"/>
           <text x="135" y="70" text-anchor="middle" font-size="11" font-family="Microsoft YaHei">最近6桶热度</text>`;
  body += `<line x1="190" y1="65" x2="210" y2="65" stroke="#555" marker-end="url(#arr)"/>`;

  body += `<rect x="680" y="50" width="110" height="30" fill="#E3F2FD" stroke="#1565C0"/>
           <text x="735" y="70" text-anchor="middle" font-size="11" font-family="Microsoft YaHei">负面比例</text>`;
  body += `<line x1="680" y1="65" x2="640" y2="65" stroke="#555" marker-end="url(#arr)"/>`;

  body += `<line x1="425" y1="95" x2="425" y2="145" stroke="#555" marker-end="url(#arr)"/>`;

  // 标题
  body += `<text x="450" y="25" text-anchor="middle" font-family="Microsoft YaHei, Arial"
            font-size="18" font-weight="bold" fill="#1a237e">
          图5 P5 推演预测 — 1层展开 + 判定树</text>`;

  return wrapSvg(980, 560, body);
}

// ============================================================
// 生成所有图片
// ============================================================
async function main() {
  await save('DFD_01_上下文图.png', contextDiagram());
  await save('DFD_02_顶层图_Level0.png', level0());
  await save('DFD_03_P4热度计算_Level1.png', level1());
  await save('DFD_04_P6预警排序_Level1.png', level1Alert());
  await save('DFD_05_P5推演预测_Level1.png', level1Project());
  console.log('All DFD images generated.');
}

main().catch(e => { console.error(e); process.exit(1); });
