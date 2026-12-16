// 生成数字孪生模块需求分析 Word 文档
const {
  Document, Packer, Paragraph, TextRun, Table, TableRow, TableCell, ImageRun,
  AlignmentType, HeadingLevel, BorderStyle, WidthType, ShadingType,
  PageBreak, PageNumber, Header, Footer, VerticalAlign, LevelFormat
} = require('./docs/prd/word-build/node_modules/docx');
const fs = require('fs');
const path = require('path');

const OUT_DIR = path.join(__dirname, 'dfd_images');
const OUT_FILE = path.join(__dirname, 'docs', 'requirements', '数字孪生模块-需求分析-数据流图与数据字典.docx');

const cjkFont = 'Microsoft YaHei';

// 表格边框
const thinBorder = { style: BorderStyle.SINGLE, size: 1, color: '666666' };
const borders = { top: thinBorder, bottom: thinBorder, left: thinBorder, right: thinBorder };

// ====== 辅助函数 ======
function heading1(text) {
  return new Paragraph({
    heading: HeadingLevel.HEADING_1,
    spacing: { before: 360, after: 200 },
    children: [new TextRun({ text, bold: true, size: 32,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } })]
  });
}

function heading2(text) {
  return new Paragraph({
    heading: HeadingLevel.HEADING_2,
    spacing: { before: 280, after: 160 },
    children: [new TextRun({ text, bold: true, size: 28,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '1565C0' })]
  });
}

function heading3(text) {
  return new Paragraph({
    heading: HeadingLevel.HEADING_3,
    spacing: { before: 200, after: 120 },
    children: [new TextRun({ text, bold: true, size: 24,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '2E7D32' })]
  });
}

function bodyText(text, opts = {}) {
  return new Paragraph({
    spacing: { after: 100, line: 360 },
    indent: opts.indent ? { left: 360 } : undefined,
    children: [new TextRun({ text, size: 22,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } })]
  });
}

function boldText(text) {
  return new TextRun({ text, bold: true, size: 22,
    font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } });
}

function codeText(text) {
  return new TextRun({ text, size: 20, font: 'Consolas', color: '555555' });
}

function p(text, opts = {}) {
  const children = [];
  if (Array.isArray(text)) {
    text.forEach(t => {
      if (typeof t === 'string') children.push(new TextRun({ text: t, size: 22,
        font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } }));
      else children.push(t);
    });
  } else {
    children.push(new TextRun({ text, size: 22,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } }));
  }
  return new Paragraph({
    spacing: { after: 100, line: 360 },
    indent: opts.indent ? { left: opts.indent } : undefined,
    children
  });
}

// ====== 表格生成 ======
function makeCell(text, opts = {}) {
  const runProps = { size: opts.size || 20,
    font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont },
    bold: !!opts.bold, color: opts.color || '333333' };
  const children = [];
  if (Array.isArray(text)) {
    text.forEach(t => children.push(new TextRun({ ...runProps, text: t })));
  } else {
    children.push(new TextRun({ ...runProps, text }));
  }
  return new TableCell({
    borders,
    width: { size: opts.width || 2000, type: WidthType.DXA },
    shading: opts.header ? { fill: 'E3F2FD', type: ShadingType.CLEAR } : undefined,
    verticalAlign: VerticalAlign.CENTER,
    margins: { top: 60, bottom: 60, left: 100, right: 100 },
    children: [new Paragraph({ children, spacing: { after: 0 } })]
  });
}

function makeTable(headers, rows, colWidths) {
  const totalW = colWidths.reduce((a, b) => a + b, 0);
  return new Table({
    width: { size: totalW, type: WidthType.DXA },
    columnWidths: colWidths,
    rows: [
      new TableRow({
        cantSplit: true,
        children: headers.map((h, i) => makeCell(h, { width: colWidths[i], header: true, bold: true }))
      }),
      ...rows.map(row => new TableRow({
        cantSplit: true,
        children: row.map((cell, i) => makeCell(cell, { width: colWidths[i] }))
      }))
    ]
  });
}

// ====== 图片插入 ======
function insertImage(filename, w, h, caption) {
  const imgPath = path.join(OUT_DIR, filename);
  const data = fs.readFileSync(imgPath);
  return [
    new Paragraph({
      alignment: AlignmentType.CENTER,
      spacing: { before: 200, after: 80 },
      children: [new ImageRun({ type: 'png', data,
        transformation: { width: w, height: h },
        altText: { title: caption, description: caption, name: filename } })]
    }),
    new Paragraph({
      alignment: AlignmentType.CENTER,
      spacing: { after: 240 },
      children: [new TextRun({ text: caption, italics: true, size: 20,
        font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '555555' })]
    })
  ];
}

// ====== 文档构建 ======
function buildDocument() {
  const children = [];

  // === 封面 ===
  children.push(new Paragraph({ spacing: { before: 1200 } }));
  children.push(new Paragraph({
    alignment: AlignmentType.CENTER,
    spacing: { after: 200 },
    children: [new TextRun({ text: '数字孪生模块', bold: true, size: 56,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: 'C62828' })]
  }));
  children.push(new Paragraph({
    alignment: AlignmentType.CENTER,
    spacing: { after: 400 },
    children: [new TextRun({ text: '需求分析 — 数据流图·数据字典·处理描述', bold: true, size: 36,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '1565C0' })]
  }));
  children.push(new Paragraph({
    alignment: AlignmentType.CENTER,
    spacing: { after: 100 },
    children: [new TextRun({ text: '校园实时舆情与数字孪生动态圈子系统', size: 26,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '555555' })]
  }));
  children.push(new Paragraph({
    alignment: AlignmentType.CENTER,
    spacing: { before: 600 },
    children: [new TextRun({ text: '2026 年 11 月', size: 24,
      font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '888888' })]
  }));
  children.push(new Paragraph({ children: [new PageBreak()] }));

  // ============================================================
  // 一、分层数据流图（DFD）
  // ============================================================
  children.push(heading1('一、分层数据流图（DFD）'));

  children.push(heading2('1.1 系统说明'));
  children.push(bodyText('数字孪生模块是"校园实时舆情与数字孪生动态圈子系统"的核心分析子系统，负责从全校园帖子数据中按区域聚合、计算热度、推演趋势、生成预警，向管理员提供"校园沙盘"态势感知视图。其功能边界如下：'));
  children.push(p([boldText('外部实体'), ': 学生/用户（发帖）、管理员/审核员（查看）、规则引擎（风险标记）、AI 情绪分析（情绪标签）']));
  children.push(p([boldText('核心数据存储'), ': 帖子库 posts、评论库 comments、点赞库 likes、用户库 users']));

  children.push(heading2('1.2 上下文数据流图（Context Diagram）'));
  children.push(bodyText('展示系统与外部实体间的全局数据流关系。'));
  children.push(...insertImage('DFD_01_上下文图.png', 800, 400, '图 1 数字孪生模块上下文数据流图'));

  children.push(heading2('1.3 顶层数据流图（Level 0）'));
  children.push(bodyText('将系统分解为 7 个主要处理过程，展示它们之间的数据流和数据存储关系。'));
  children.push(...insertImage('DFD_02_顶层图_Level0.png', 800, 433, '图 2 数字孪生模块顶层数据流图（Level 0）'));

  children.push(heading2('1.4 第一层数据流图（Level 1）'));
  children.push(bodyText('选取三个关键处理过程进行内部展开：'));

  children.push(heading3('1.4.1 P4 热度计算 1 层展开'));
  children.push(bodyText('展示交互权重计算、时间衰减、归一化、热度百分比、排名、历史对比等子处理。'));
  children.push(...insertImage('DFD_03_P4热度计算_Level1.png', 800, 375, '图 3 P4 热度计算 1 层展开'));

  children.push(heading3('1.4.2 P6 预警与排序 1 层展开'));
  children.push(bodyText('展示区域预警触发条件、时间桶预警标记、事件流排序等子处理。'));
  children.push(...insertImage('DFD_04_P6预警排序_Level1.png', 800, 333, '图 4 P6 预警与排序 1 层展开'));

  children.push(heading3('1.4.3 P5 推演预测 1 层展开 + 判定树'));
  children.push(bodyText('展示线性回归斜率计算、波动率计算、风险分级判定的完整判定树。'));
  children.push(...insertImage('DFD_05_P5推演预测_Level1.png', 800, 455, '图 5 P5 推演预测 1 层展开与风险分级判定树'));

  children.push(new Paragraph({ children: [new PageBreak()] }));

  // ============================================================
  // 二、数据字典
  // ============================================================
  children.push(heading1('二、数据字典'));

  children.push(heading2('2.1 数据项（基本数据元素）'));
  children.push(bodyText('数据项是不可再分的最小数据单元。以下列出数字孪生模块涉及的核心数据项。'));

  children.push(makeTable(
    ['编号', '数据项名', '含义', '类型', '取值范围/格式', '示例'],
    [
      ['DI-01', 'post_id', '帖子唯一标识', 'Integer', '正整数，自增', '1024'],
      ['DI-02', 'user_id', '发帖用户标识', 'Integer', '正整数，外键', '4'],
      ['DI-03', 'content', '帖子/评论正文', 'Text', '≤2000 字符', '3号楼热水又停了…'],
      ['DI-04', 'zone', '校园区域标识', 'Enum', '宿舍区/教学楼A/图书馆/第三食堂/操场', '宿舍区'],
      ['DI-05', 'like_count', '帖子点赞数', 'Integer', '≥0', '126'],
      ['DI-06', 'comment_count', '帖子评论数', 'Integer', '≥0', '48'],
      ['DI-07', 'share_count', '帖子分享数', 'Integer', '≥0', '3'],
      ['DI-08', 'status', '帖子/评论状态', 'Enum', 'published/hidden/rejected', 'published'],
      ['DI-09', 'emotion', '情绪归类标签', 'Enum', 'positive/neutral/negative', 'negative'],
      ['DI-10', 'emotion_score', '情绪置信度', 'Real', '0.00 ~ 1.00', '0.92'],
      ['DI-11', 'risk_score', '风险分数', 'Integer', '0 ~ 100', '35'],
      ['DI-12', 'risk_level', '风险等级', 'Enum', 'none/low/medium/high', 'low'],
      ['DI-13', 'ai_topic', 'AI 识别的主题', 'Text', '自由文本', '后勤报修'],
      ['DI-14', 'ai_intent', 'AI 识别的意图', 'Text', '自由文本', '投诉'],
      ['DI-15', 'created_at', '创建时间', 'Timestamp', 'ISO 8601', '2026-11-30T09:25:00Z'],
      ['DI-16', 'window_key', '统计时间窗口', 'Enum', '30m/24h/7d', '24h'],
      ['DI-17', 'heat', '区域热度值', 'Integer', '0 ~ 100', '87'],
      ['DI-18', 'negative_ratio', '负面情绪比例', 'Real', '0.000 ~ 1.000', '0.342'],
      ['DI-19', 'delta_pct', '热度环比变化', 'Integer/null', '-100 ~ +∞ 或 null', '+42'],
      ['DI-20', 'rank', '热度排名', 'Integer', '1 ~ 5（五大区域）', '2'],
      ['DI-21', 'alert_level', '预警等级', 'Enum/null', 'warn/info/null', 'warn'],
      ['DI-22', 'project_level', '推演风险分级', 'Enum', 'high/medium/cool/stable', 'medium'],
      ['DI-23', 'project_horizon', '推演时间跨度', 'Text', '未来 30/60 分钟 或 1/2 天', '未来 30 / 60 分钟'],
    ],
    [700, 1600, 2400, 1000, 1800, 1860]
  ));

  children.push(heading2('2.2 数据结构（数据组合）'));
  children.push(bodyText('数据结构由若干数据项按特定规则组合而成。'));

  children.push(makeTable(
    ['编号', '结构名', '组成', '简要说明'],
    [
      ['DS-01', '帖子 Post', 'post_id + user_id + content + anonymous + zone + like_count + comment_count + share_count + status + emotion + risk_level + ai_topic + ai_intent + created_at', '论坛上的一条动态，数字孪生模块的核心原子'],
      ['DS-02', '区域聚合 ZoneAgg', 'zone_id + posts + likes + comments + shares + weight + sentiment{positive,neutral,negative} + items[]', '某校园区域在统计窗口内的聚合数据'],
      ['DS-03', '时间桶 TimeBucket', 'index + label + start + end + total + negative + zones{各区域聚合}', '按窗口配置切分的时间段聚合单元'],
      ['DS-04', '推演结果 Projection', 'current + low + high + level + title + advice + slope + horizon', '对某区域未来热度区间的预测'],
      ['DS-05', '预警 Alert', 'zone_id + level + title + text + advice', '触发预警的区域及处置建议'],
      ['DS-06', '事件 EventItem', 'post_id + zone_id + content + sentiment + topic + score + likeCount + commentCount + createdAt', '按热度排序的 Top N 动态'],
      ['DS-07', '沙盘总览 TwinOverview', 'generatedAt + window + summary + zones[] + timeline[] + marks[] + events[] + alerts[] + engine + ai', '数字孪生模块对外返回的完整视图'],
    ],
    [700, 1600, 3200, 2860]
  ));

  children.push(heading2('2.3 数据流'));
  children.push(bodyText('数据流描述在处理过程之间流动的数据。'));

  children.push(makeTable(
    ['编号', '数据流名', '源', '目标', '数据组成', '说明'],
    [
      ['DF-01', '帖子/评论/点赞', '学生用户', 'P1 数据采集', 'DS-01 + 点赞事件', '用户发帖互动实时写入数据库'],
      ['DF-02', '风险标记', '规则引擎', 'D1 帖子库', 'risk_score + risk_level', '规则引擎审核后写回帖子记录'],
      ['DF-03', '情绪标签', 'AI 情绪分析', 'D1 帖子库', 'emotion + emotion_score + ai_topic', 'AI 分析结果写回帖子记录'],
      ['DF-04', '帖子数据', 'D1 帖子库', 'P2 区域聚合', 'SELECT * FROM posts WHERE status!=rejected AND created_at>=?', '按时间窗口读取有效帖子'],
      ['DF-05', '按区域聚合', 'P2', 'P3/P4', 'zone_id + posts + sentiment{}', '区域分组后的基础统计'],
      ['DF-06', '时间桶数据', 'P3', 'P4', 'TimeBucket[]', '按时间桶对齐的区域统计'],
      ['DF-07', '热度权重', 'P4.1', 'P4.2', 'interactionWeight = f(L,C,S)', '单帖交互权重计算结果'],
      ['DF-08', '归一化热度', 'P4.4', 'P4.5', 'heat = W/maxW * 100', '区域热度百分比'],
      ['DF-09', '推演请求', 'P5', 'P5.1', 'trend[] + currentHeat + negativeRatio', '对某区域做未来推演的输入'],
      ['DF-10', '风险分级结果', 'P5.3', 'P6', 'Projection{level,low,high}', '推演得到的分级和区间'],
      ['DF-11', '预警列表', 'P6', 'P7', 'Alert[]', '所有触发的区域预警'],
      ['DF-12', '事件流 Top12', 'P6.3', 'P7', 'EventItem[]', '全局热度最高的 12 条帖子'],
      ['DF-13', '沙盘视图', 'P7 视图生成', '管理员', 'DS-07 TwinOverview', '完整的校园态势感知 JSON 数据'],
    ],
    [650, 1300, 1300, 1300, 2200, 1850]
  ));

  children.push(heading2('2.4 数据存储'));
  children.push(bodyText('数据存储对应 DFD 中的双横线开口矩形，描述文件/数据库表。'));

  children.push(makeTable(
    ['编号', '存储名', '表/文件名', '关键字', '主要数据项', '容量估算', '说明'],
    [
      ['D1', '帖子库', 'posts', 'id', 'content, zone, like_count, comment_count, share_count, status, emotion, risk_level, ai_topic, ai_intent', '≈ 5000 条/周', '数字孪生的核心数据源，状态!=rejected 的帖子参与聚合'],
      ['D2', '评论库', 'comments', 'id', 'post_id, content, status, risk_score, risk_level', '≈ 20000 条/周', '评论状态影响帖子 comment_count'],
      ['D3', '点赞库', 'likes', '(user_id, post_id)', 'user_id, post_id, created_at', '≈ 50000 条/周', '点赞记录聚合到帖子 like_count'],
      ['D4', '用户库', 'users', 'id', 'student_no, name, created_at', '≤ 20000 人', '外键关联帖子和评论'],
      ['D5', '规则引擎配置', 'engine/rules/rules.txt', '规则名', '关键词、阈值、风险等级映射', '约 100 条规则', '影响 risk_score/risk_level 的判定逻辑'],
      ['D6', 'AI 知识库', 'ai/kb/*.md', '文件名', '各话题分类知识（后勤、图书馆、食堂…）', '8 份知识文档', '用于 topic 归类和 AI 回答'],
    ],
    [550, 1300, 1500, 1000, 2400, 1100, 1350]
  ));

  children.push(new Paragraph({ children: [new PageBreak()] }));

  // ============================================================
  // 三、关键处理结构化描述
  // ============================================================
  children.push(heading1('三、关键处理的结构化描述'));

  children.push(heading2('3.1 P4 热度计算（结构化伪代码）'));
  children.push(p('输入：帖子列表 rows[]（含 like_count, comment_count, share_count, created_at）、时间窗口 windowKey'));
  children.push(p('输出：各区域 heat、rank、delta_pct、timeline 热度曲线'));

  children.push(new Paragraph({
    shading: { fill: 'F5F5F5', type: ShadingType.CLEAR },
    indent: { left: 360, right: 360 },
    spacing: { after: 120 },
    children: [
      codeText(`// P4 热度计算核心逻辑\n`),
      codeText(`FUNCTION interactionWeight(row):\n`),
      codeText(`  RETURN 3 + 3*row.comment_count + row.like_count + 5*row.share_count\n\n`),
      codeText(`FOR each row IN rows:\n`),
      codeText(`  ageMinutes = (NOW - row.created_at) / 60000\n`),
      codeText(`  decay = (windowKey == "30m") ? 0.5^(ageMinutes/30) : 1.0\n`),
      codeText(`  row.weight = interactionWeight(row) * decay\n\n`),
      codeText(`maxWeight = MAX(zone.weight FOR each zone)\n\n`),
      codeText(`FOR each zone:\n`),
      codeText(`  zone.heat = (zone.weight / maxWeight) * 100  // 归一化百分比\n`),
      codeText(`  zone.rank = 按 heat 降序排列的索引 + 1\n`),
      codeText(`  zone.delta_pct = (currentWeight - previousWeight) / previousWeight * 100\n`),
      codeText(`                   // previousWeight 来自同窗口上一个时间跨度的 totals\n`)
    ]
  }));

  children.push(heading2('3.2 P5 推演预测（结构化伪代码）'));
  children.push(p('输入：某区域的 trend[]（各时间桶 heat）、currentHeat、windowKey、negativeRatio'));
  children.push(p('输出：Projection{level, low, high, slope, horizon, advice}'));

  children.push(new Paragraph({
    shading: { fill: 'F5F5F5', type: ShadingType.CLEAR },
    indent: { left: 360, right: 360 },
    spacing: { after: 120 },
    children: [
      codeText(`// P5.1 线性回归求 slope\n`),
      codeText(`recent = trend 最后 6 个点的 heat\n`),
      codeText(`slope = LINREG_SLOPE(recent, 索引 0..5)\n\n`),
      codeText(`// P5.2 计算波动率\n`),
      codeText(`deltas = [recent[i]-recent[i-1] FOR i=1..n]\n`),
      codeText(`volatility = MAX(4, ROOT_MEAN_SQUARE(deltas))\n\n`),
      codeText(`// 预测未来 30 / 60 分钟热度\n`),
      codeText(`at30 = CLAMP(currentHeat + slope*steps30, 0, 100)\n`),
      codeText(`at60 = CLAMP(currentHeat + slope*steps60, 0, 100)\n`),
      codeText(`low = MIN(at30, at60) - volatility\n`),
      codeText(`high = MAX(at30, at60) + volatility\n\n`),
      codeText(`// P5.3 风险分级判定 → 见第四节判定树/判定表\n`)
    ]
  }));

  children.push(heading2('3.3 P6 预警触发（结构化伪代码）'));
  children.push(p('输入：各区域 zone{rank, posts, negativeRatio, heat}、时间桶 bucket{posts, negativeRatio}'));
  children.push(p('输出：alerts[] 预警列表、events[] Top12 事件流'));

  children.push(new Paragraph({
    shading: { fill: 'F5F5F5', type: ShadingType.CLEAR },
    indent: { left: 360, right: 360 },
    spacing: { after: 120 },
    children: [
      codeText(`// P6.1 区域级预警\n`),
      codeText(`FOR each zone:\n`),
      codeText(`  IF zone.rank <= 2 AND zone.posts >= 2 AND zone.negativeRatio > 0.20:\n`),
      codeText(`    TRIGGER alert: level="warn", title="负面情绪偏高"\n\n`),
      codeText(`// P6.2 时间桶级预警\n`),
      codeText(`FOR each bucket IN timeline:\n`),
      codeText(`  IF bucket.posts >= 2 AND bucket.negativeRatio >= 0.25:\n`),
      codeText(`    bucket.alert = TRUE  // 在时间轴上标记\n\n`),
      codeText(`// P6.3 事件流排序\n`),
      codeText(`allItems = FLATTEN(each zone.items)\n`),
      codeText(`events = SORT_BY(allItems, weight DESC).TAKE(12)\n`)
    ]
  }));

  children.push(heading2('3.4 P4.1 交互权重计算（判定表）'));
  children.push(bodyText('每条帖子的"热度权重"由点赞、评论、分享共同决定，30 分钟窗口还需乘以时间衰减。该计算逻辑可用判定表描述：'));

  children.push(makeTable(
    ['条件 / 行动', '规则 1', '规则 2', '规则 3', '规则 4', '规则 5'],
    [
      ['C1: 时间窗口', '30m', '30m', '24h / 7d', '24h / 7d', '任意'],
      ['C2: 帖子发布时间', '≤ 30min 前', '30~60min 前', '≤ 24h 前', '24~7d 前', '> 7d 前'],
      ['A1: 衰减系数 decay', '1.0', '0.5', '1.0', '1.0', '不参与聚合'],
      ['A2: 基础权重', '3', '3', '3', '3', '—'],
      ['A3: 评论系数', '3 × comment_count', '3 × comment_count', '3 × comment_count', '3 × comment_count', '—'],
      ['A4: 点赞系数', '+ like_count', '+ like_count', '+ like_count', '+ like_count', '—'],
      ['A5: 分享系数', '+ 5 × share_count', '+ 5 × share_count', '+ 5 × share_count', '+ 5 × share_count', '—'],
      ['A6: 最终权重', '(A2+A3+A4+A5)×A1', '(A2+A3+A4+A5)×A1', 'A2+A3+A4+A5', 'A2+A3+A4+A5', '—'],
    ],
    [2000, 1200, 1200, 1500, 1500, 1600]
  ));

  children.push(new Paragraph({ children: [new PageBreak()] }));

  // ============================================================
  // 四、判定树与判定表
  // ============================================================
  children.push(heading1('四、判定树与判定表'));

  children.push(heading2('4.1 判定树 — P5.3 风险分级'));
  children.push(bodyText('该判定树已在 DFD 1 层展开图中以图形形式给出，这里用文字 + 判定表再次呈现。判定优先级：先判 HIGH，再判 MEDIUM，再判 COOL，都不满足则 STABLE。'));

  children.push(...insertImage('DFD_05_P5推演预测_Level1.png', 750, 426, '图 6 风险分级判定树（复用 DFD 1 层图）'));

  children.push(heading2('4.2 判定表 — P5.3 风险分级'));
  children.push(bodyText('将判定树转换为标准判定表，覆盖所有条件组合：'));

  children.push(makeTable(
    ['条件桩', '规则 1', '规则 2', '规则 3', '规则 4', '规则 5', '规则 6', '规则 7', '规则 8'],
    [
      ['C1: high > 85', 'Y', 'Y', 'N', 'N', 'N', 'N', 'N', 'N'],
      ['C2: negativeRatio > 15%', 'Y', 'N', 'Y', 'Y', 'N', 'N', 'Y', 'N'],
      ['C3: high >= 60', '-', '-', 'Y', 'N', 'Y', 'N', 'N', 'N'],
      ['C4: low < currentHeat - 10', '-', '-', '-', '-', '-', '-', 'Y', 'N'],
      [],
      ['A1: 分级结果', 'HIGH', 'STABLE', 'MEDIUM', 'STABLE', 'MEDIUM', 'STABLE', 'COOL', 'STABLE'],
      ['A2: 处置建议', '通知部门统一回应', '按常规处理', '持续观察 30min', '按常规处理', '持续观察 30min', '按常规处理', '转入复盘', '按常规处理'],
      ['A3: 状态标题', '扩散风险较高', '热度趋于平稳', '热度可能继续上升', '热度趋于平稳', '热度可能继续上升', '热度趋于平稳', '热度正在回落', '热度趋于平稳'],
    ],
    [2000, 850, 850, 850, 850, 850, 850, 850, 850]
  ));

  children.push(new Paragraph({ spacing: { before: 120 } }));

  children.push(heading2('4.3 判定表 — P6.1 区域预警触发'));
  children.push(bodyText('区域级预警根据排名、帖子数、负面比例三个条件组合判定：'));

  children.push(makeTable(
    ['条件桩', '规则 1', '规则 2', '规则 3', '规则 4', '规则 5', '规则 6', '规则 7', '规则 8'],
    [
      ['C1: rank <= 2', 'Y', 'Y', 'Y', 'Y', 'N', 'N', 'N', 'N'],
      ['C2: posts >= 2', 'Y', 'Y', 'N', 'N', 'Y', 'Y', 'N', 'N'],
      ['C3: negativeRatio > 20%', 'Y', 'N', 'Y', 'N', 'Y', 'N', 'Y', 'N'],
      [],
      ['A1: 触发预警 warn', '✓', '—', '—', '—', '—', '—', '—', '—'],
      ['A2: 不触发预警', '—', '✓', '✓', '✓', '✓', '✓', '✓', '✓'],
    ],
    [2400, 850, 850, 850, 850, 850, 850, 850, 850]
  ));

  children.push(new Paragraph({ spacing: { before: 120 } }));

  children.push(heading2('4.4 判定表 — P6.2 时间桶预警标记'));
  children.push(bodyText('时间轴上每个桶的预警标记使用 2 条件判定：'));

  children.push(makeTable(
    ['条件桩', '规则 1', '规则 2', '规则 3', '规则 4'],
    [
      ['C1: bucket.posts >= 2', 'Y', 'Y', 'N', 'N'],
      ['C2: bucket.negativeRatio >= 25%', 'Y', 'N', 'Y', 'N'],
      [],
      ['A1: 标记 alert = TRUE', '✓', '—', '—', '—'],
      ['A2: 不标记', '—', '✓', '✓', '✓'],
    ],
    [2600, 1400, 1400, 1400, 1400]
  ));

  children.push(new Paragraph({ spacing: { before: 120 } }));

  children.push(heading2('4.5 判定表 — 处置建议 adviceFor'));
  children.push(bodyText('根据区域类型和热点 topic 文本，返回对应的处置建议：'));

  children.push(makeTable(
    ['条件桩', '规则 1', '规则 2', '规则 3', '规则 4', '规则 5'],
    [
      ['C1: topic == "后勤报修"', 'Y', 'N', 'N', 'N', 'N'],
      ['C2: zone_id ∈ {dorm, library, teach}', '—', 'Y', 'N', 'N', 'N'],
      ['C3: zone_id == "canteen"', 'N', 'N', 'Y', 'N', 'N'],
      ['C4: zone_id == "field"', 'N', 'N', 'N', 'Y', 'N'],
      [],
      ['A1: 返回建议', '联系后勤确认恢复时间', '联系后勤确认处理进度', '核对菜品价格分量反馈', '关注夜间秩序场地安全', '安排专人跟进高互动动态'],
    ],
    [2200, 1200, 1200, 1200, 1200, 1200]
  ));

  // ====== 页脚 ======
  const doc = new Document({
    styles: {
      default: {
        document: {
          run: { font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, size: 22 }
        }
      },
      paragraphStyles: [
        { id: 'Heading1', name: 'Heading 1', basedOn: 'Normal', next: 'Normal', quickFormat: true,
          run: { size: 32, bold: true, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } },
          paragraph: { spacing: { before: 360, after: 200 }, outlineLevel: 0, keepNext: false, keepLines: false } },
        { id: 'Heading2', name: 'Heading 2', basedOn: 'Normal', next: 'Normal', quickFormat: true,
          run: { size: 28, bold: true, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } },
          paragraph: { spacing: { before: 280, after: 160 }, outlineLevel: 1, keepNext: false, keepLines: false } },
        { id: 'Heading3', name: 'Heading 3', basedOn: 'Normal', next: 'Normal', quickFormat: true,
          run: { size: 24, bold: true, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont } },
          paragraph: { spacing: { before: 200, after: 120 }, outlineLevel: 2, keepNext: false, keepLines: false } },
      ]
    },
    sections: [{
      properties: {
        page: { size: { width: 11906, height: 16838 },
                margin: { top: 1440, right: 1440, bottom: 1440, left: 1440 } }
      },
      headers: {
        default: new Header({ children: [new Paragraph({
          alignment: AlignmentType.RIGHT,
          children: [new TextRun({ text: '数字孪生模块 · 需求分析', size: 18,
            font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' })]
        })] })
      },
      footers: {
        default: new Footer({ children: [new Paragraph({
          alignment: AlignmentType.CENTER,
          children: [
            new TextRun({ text: '第 ', size: 18, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' }),
            new TextRun({ children: [PageNumber.CURRENT], size: 18, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' }),
            new TextRun({ text: ' 页 / 共 ', size: 18, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' }),
            new TextRun({ children: [PageNumber.TOTAL_PAGES], size: 18, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' }),
            new TextRun({ text: ' 页', size: 18, font: { ascii: 'Arial', hAnsi: 'Arial', eastAsia: cjkFont }, color: '999999' }),
          ]
        })] })
      },
      children
    }]
  });

  return doc;
}

// ====== 输出 ======
(async () => {
  const doc = buildDocument();
  const buffer = await Packer.toBuffer(doc);
  fs.writeFileSync(OUT_FILE, buffer);
  console.log(`Document saved: ${OUT_FILE}`);
})();
