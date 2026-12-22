import { TWIN_ZONES } from './twin-zones.js';

/**
 * 楼栋级孪生演示样本生成器（确定性）。
 * 内置 8 个自然日行为数据，覆盖 51 个楼栋级区块，并制造一个「松苑热水停供」的真实热点，
 * 使 91 样本历史基准热度、情绪占比、预警与推演都能跑出有意义的数值。
 * 相同种子与 now → 相同数据；仅用于孪生聚合，不写入全局 posts 表。
 */

const PROFILES = {
  'dorm-songyuan': {
    baseDaily: 64,
    negProb: 0.22,
    posProb: 0.42,
    topics: ['宿舍热水', '自习环境', '宿舍网速', '快递取件', '宿舍卫生', '熄灯时间']
  },
  'dorm-xingyuan': {
    baseDaily: 42,
    negProb: 0.11,
    posProb: 0.52,
    topics: ['杏苑热水', '宿舍网速', '快递取件', '宿舍卫生', '熄灯时间']
  },
  'canteen-1': {
    baseDaily: 32,
    negProb: 0.1,
    posProb: 0.52,
    topics: ['一食堂价格', '菜品口味', '排队时长', '窗口服务']
  },
  'sports-field': {
    baseDaily: 26,
    negProb: 0.05,
    posProb: 0.68,
    topics: ['夜跑活动', '运动会', '篮球场预约', '体测', '操场开放时间']
  },
  library: {
    baseDaily: 36,
    negProb: 0.07,
    posProb: 0.6,
    topics: ['占座问题', '图书馆闭馆', '空调温度', '考研自习', '借阅系统']
  },
  'boxue-2': {
    baseDaily: 46,
    negProb: 0.08,
    posProb: 0.58,
    topics: ['选课系统', '课程安排', '考试周', '教室设备', '调课通知']
  },
  'plaza-flag': {
    baseDaily: 22,
    negProb: 0.06,
    posProb: 0.62,
    topics: ['升旗仪式', '社团招新', '广场活动', '草坪维护']
  },
  'lake-jinghu': {
    baseDaily: 18,
    negProb: 0.04,
    posProb: 0.66,
    topics: ['镜湖夜景', '散步', '湖边长椅', '拍照打卡']
  }
};

/** 未单独配置的楼栋按类型生成画像，保证每个区块都有讨论数据 */
function profileForZone(zone) {
  const id = zone.id;
  if (id.startsWith('dorm-')) {
    return {
      baseDaily: 42,
      negProb: 0.1,
      posProb: 0.52,
      topics: ['宿舍热水', '宿舍网速', '快递取件', '熄灯时间', '宿舍卫生', '洗衣房']
    };
  }
  if (id.startsWith('canteen-')) {
    return {
      baseDaily: 32,
      negProb: 0.1,
      posProb: 0.52,
      topics: ['食堂价格', '菜品口味', '排队时长', '卫生状况', '窗口服务']
    };
  }
  if (id.startsWith('boxue-') || id === 'jinghu-lecture') {
    return {
      baseDaily: 40,
      negProb: 0.07,
      posProb: 0.58,
      topics: ['课程安排', '考试周', '教室设备', '调课通知', '自习占座']
    };
  }
  if (id.startsWith('col-') || ['museum', 'deep-lab', 'haoxue', 'lixing'].includes(id)) {
    return {
      baseDaily: 30,
      negProb: 0.06,
      posProb: 0.6,
      topics: ['科研讲座', '实验室安全', '竞赛组队', '导师双选', '学术通知']
    };
  }
  return {
    baseDaily: 22,
    negProb: 0.05,
    posProb: 0.62,
    topics: ['开放时间', '活动通知', '环境维护', '场地预约']
  };
}

/** mulberry32 确定性伪随机数发生器 */
function mulberry32(seed) {
  let a = seed >>> 0;
  return function next() {
    a |= 0;
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** 一天内各小时的活跃权重（覆盖早中晚高峰） */
const HOUR_WEIGHTS = [2, 1, 1, 1, 1, 2, 4, 7, 9, 8, 7, 7, 9, 7, 6, 6, 7, 8, 10, 9, 8, 10, 7, 4];
const HOUR_SUM = HOUR_WEIGHTS.reduce((sum, value) => sum + value, 0);

const DAY_MS = 24 * 60 * 60 * 1000;
const MINUTE_MS = 60 * 1000;

const CONTENT_TEMPLATES = {
  neg: [
    '{zone}的{topic}又出问题了，已经影响到正常使用，希望尽快处理。',
    '关于{topic}，{zone}这边的情况一直没解决，真的很影响心情。',
    '{topic}到底什么时候能好？{zone}的同学都在吐槽。',
    '今天在{zone}遇到{topic}，体验很差，忍不住来树洞说一句。'
  ],
  neu: [
    '{zone}{topic}的情况有人了解吗？想确认一下具体安排。',
    '路过{zone}，顺便记录一下{topic}，有同样关注的同学可以交流。',
    '关于{topic}，{zone}这边目前看起来还算正常，持续观察。'
  ],
  pos: [
    '{zone}的{topic}今天体验不错，给负责的老师和管理员点个赞。',
    '最近{zone}{topic}改善挺明显的，学习生活都方便了不少。',
    '分享一个{zone}{topic}的小确幸，现场秩序很好，氛围也很棒。'
  ]
};

function pickSentiment(r, profile) {
  if (r < profile.negProb) return 'neg';
  if (r < profile.negProb + (1 - profile.negProb - profile.posProb)) return 'neu';
  return 'pos';
}

function makeContent(rng, zone, sentiment, topic) {
  const pool = CONTENT_TEMPLATES[sentiment] || CONTENT_TEMPLATES.neu;
  const template = pool[Math.floor(rng() * pool.length)];
  return template.replaceAll('{zone}', zone.name).replaceAll('{topic}', topic);
}

export function buildSeedDataset(now) {
  const rng = mulberry32(20261216);
  const posts = [];
  const events = [];
  let postSeq = 0;

  const pushPost = (zone, createdAt, sentiment, topic, boostLikes = 0, preferNeutral = false) => {
    postSeq += 1;
    const postId = `s-${String(postSeq).padStart(6, '0')}`;
    const content = makeContent(rng, zone, sentiment, topic);
    const score =
      sentiment === 'pos' ? 0.6 + rng() * 0.4 : sentiment === 'neg' ? -(0.6 + rng() * 0.4) : (rng() - 0.5) * 0.2;
    const post = {
      id: postId,
      zoneId: zone.id,
      content,
      topic,
      sentiment,
      score: Number(score.toFixed(3)),
      createdAt,
      likeCount: 0,
      commentCount: 0,
      shareCount: 0,
      source: 'seed'
    };

    events.push({ postId, zoneId: zone.id, type: 'publish', at: createdAt, count: 1 });

    const likes = boostLikes > 0 ? boostLikes + Math.floor(rng() * 6) : Math.floor(rng() * 5);
    post.likeCount = likes;
    if (likes > 0) {
      const at = createdAt + Math.floor(rng() * 18 * MINUTE_MS);
      if (at <= now) events.push({ postId, zoneId: zone.id, type: 'like', at, count: likes });
    }

    const comments = rng() < 0.55 ? 1 + Math.floor(rng() * 3) : 0;
    post.commentCount = comments;
    if (comments > 0) {
      const at = createdAt + Math.floor(rng() * 20 * MINUTE_MS);
      if (at <= now) events.push({ postId, zoneId: zone.id, type: 'comment', at, count: comments });
    }

    if (rng() < 0.3) {
      const count = 1 + Math.floor(rng() * 2);
      post.shareCount = count;
      const at = createdAt + Math.floor(rng() * 25 * MINUTE_MS);
      if (at <= now) events.push({ postId, zoneId: zone.id, type: 'repost', at, count });
    }

    const views = preferNeutral ? 20 + Math.floor(rng() * 40) : 40 + Math.floor(rng() * 160);
    const viewAt = createdAt + Math.floor(rng() * 25 * MINUTE_MS);
    if (viewAt <= now) events.push({ postId, zoneId: zone.id, type: 'view', at: viewAt, count: views });

    posts.push(post);
  };

  for (const zone of TWIN_ZONES) {
    if (!zone.enabled) continue;
    const profile = PROFILES[zone.id] ?? profileForZone(zone);

    // 8 个自然日（0 = 今天，7 = 7 天前），保证「过去 7 天同时段」基准切片全部有数据
    for (let dayOffset = 7; dayOffset >= 0; dayOffset -= 1) {
      const dayStart = Math.floor((now - dayOffset * DAY_MS) / DAY_MS) * DAY_MS;
      const dailyNoise = 0.8 + rng() * 0.4;
      for (let hour = 0; hour < 24; hour += 1) {
        const expected = ((profile.baseDaily * HOUR_WEIGHTS[hour]) / HOUR_SUM) * dailyNoise;
        let count = Math.floor(expected);
        if (rng() < expected - count) count += 1;
        for (let i = 0; i < count; i += 1) {
          const createdAt = dayStart + hour * 60 * MINUTE_MS + Math.floor(rng() * 60 * MINUTE_MS);
          if (createdAt > now) continue;
          const topic = profile.topics[Math.floor(rng() * profile.topics.length)];
          pushPost(zone, createdAt, pickSentiment(rng(), profile), topic);
        }
      }
    }
  }

  // —— 真实热点：松苑「3 号楼热水停供」，最近 26 分钟内集中爆发负面 ——
  const songyuan = TWIN_ZONES.find((zone) => zone.id === 'dorm-songyuan');
  if (songyuan) {
    const hotTopic = '3号楼热水停供';
    for (let i = 0; i < 10; i += 1) {
      const createdAt = now - Math.floor(rng() * 26 * MINUTE_MS);
      pushPost(songyuan, createdAt, 'neg', hotTopic, 8 + Math.floor(rng() * 9));
    }
    const posTopics = ['热水恢复进展', '宿舍维修进度', '后勤响应速度'];
    for (let i = 0; i < 12; i += 1) {
      const createdAt = now - Math.floor(rng() * 28 * MINUTE_MS);
      pushPost(songyuan, createdAt, 'pos', posTopics[i % posTopics.length], 3 + Math.floor(rng() * 5));
    }
    const neuTopics = ['宿舍热水', '宿舍网速'];
    for (let i = 0; i < 8; i += 1) {
      const createdAt = now - Math.floor(rng() * 28 * MINUTE_MS);
      pushPost(songyuan, createdAt, 'neu', neuTopics[i % neuTopics.length], 0, true);
    }
  }

  // 教学区温和上升，作为陪衬
  const boxue2 = TWIN_ZONES.find((zone) => zone.id === 'boxue-2');
  if (boxue2) {
    for (let i = 0; i < 8; i += 1) {
      const createdAt = now - Math.floor(rng() * 28 * MINUTE_MS);
      pushPost(boxue2, createdAt, rng() < 0.15 ? 'neg' : 'pos', '期中考试安排', 4 + Math.floor(rng() * 6));
    }
  }

  return { posts, events };
}
