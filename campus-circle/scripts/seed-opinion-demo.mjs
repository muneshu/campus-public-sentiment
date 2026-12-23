// 舆情分析演示数据脚本：生成最近 30 分钟 / 24 小时 / 7 天内的校园动态、点赞、评论、
// 浏览与转发行为事件，供数据概览、情绪分析、热点榜单三个视图演示。
// 用法：node scripts/seed-opinion-demo.mjs   （可重复执行，会先清理上次生成的演示动态）
// 说明：脚本只删除自己登记在 opinion_demo_posts 表中的演示动态，不影响用户真实数据。

import { db } from '../src/db.js';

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
  CREATE TABLE IF NOT EXISTS opinion_demo_posts (
    post_id    INTEGER PRIMARY KEY,
    created_at TEXT NOT NULL
  );
`);

const now = Date.now();
const stamp = now;
const iso = (ms) => new Date(ms).toISOString();
const minutesAgo = (minutes) => now - minutes * 60 * 1000;

// ---------- 1. 清理上次生成的演示动态 ----------
const previous = db.prepare('SELECT post_id FROM opinion_demo_posts').all();
if (previous.length > 0) {
  const ids = previous.map((row) => row.post_id);
  const placeholders = ids.map(() => '?').join(',');
  db.prepare(`DELETE FROM opinion_events WHERE post_id IN (${placeholders})`).run(...ids);
  db.prepare(`DELETE FROM posts WHERE id IN (${placeholders})`).run(...ids);
  db.prepare('DELETE FROM opinion_demo_posts').run();
}

// ---------- 2. 准备演示用户（用于生成真实的点赞 / 评论明细）----------
const names = [
  '林知夏', '陈屿', '周念', '许闻', '苏禾', '顾北', '沈清', '陆遥',
  '江晚', '温言', '夏至', '白露', '乔木', '南星', '叶青', '程野',
  '宋词', '唐果', '秦川', '何夕', '云舒', '方圆', '季风', '余温'
];
const ensureUser = db.prepare('INSERT OR IGNORE INTO users (student_no, name, created_at) VALUES (?, ?, ?)');
names.forEach((name, index) => {
  ensureUser.run(`2026${String(101000 + index)}`, name, iso(minutesAgo(60 * 24 * 30)));
});
const users = db.prepare('SELECT id FROM users ORDER BY id').all().map((row) => row.id);
if (users.length < 4) throw new Error('用户不足，无法生成演示数据');

// ---------- 3. 演示动态定义（minutesAgo 相对当前时间，覆盖三个统计窗口）----------
const posts = [
  // —— 30 分钟窗口内：宿舍区热水热点 + 图书馆 + 教学楼 ——
  {
    minutes: 10, zone: '宿舍区', emotion: 'negative', score: -0.86,
    content: '3 号楼热水又停了，已经第三天。阿姨说管道在修，但没人知道什么时候好，晚上回来连脸都洗不了，后勤到底在干什么。',
    likes: 18, comments: 12, shares: 4, views: 36
  },
  {
    minutes: 6, zone: '图书馆', emotion: 'positive', score: 0.72,
    content: '期末占座攻略：早上七点前到图书馆基本都有位置，四楼靠窗最安静，中午十二点半到两点是空座高峰可以捡漏。',
    likes: 14, comments: 5, shares: 3, views: 28
  },
  {
    minutes: 18, zone: '教学楼 A', emotion: 'negative', score: -0.62,
    content: '教学楼 A 的空调到底谁在调？上午冷得像冰窖，下午又闷得不行，能不能有个固定温度。',
    likes: 10, comments: 4, shares: 1, views: 16
  },
  {
    minutes: 24, zone: '第三食堂', emotion: 'negative', score: -0.58,
    content: '第三食堂二楼窗口又涨价了，一份番茄牛腩比上周贵了两块，分量还变少了。',
    likes: 9, comments: 5, shares: 2, views: 15
  },
  // —— 24 小时窗口内 ——
  {
    minutes: 20, zone: '宿舍区', emotion: 'negative', score: -0.74,
    content: '宿舍楼的热水从昨晚停到现在，群里问了好几次也没人回复，到底什么时候能修好？',
    likes: 12, comments: 8, shares: 2, views: 22
  },
  {
    minutes: 180, zone: '宿舍区', emotion: 'negative', score: -0.66,
    content: '又是热水问题，这周已经停第二次了，报修电话打不通，后勤能不能给个准信。',
    likes: 9, comments: 5, shares: 1, views: 15
  },
  {
    minutes: 360, zone: '宿舍区', emotion: 'negative', score: -0.6,
    content: '晚上十点回宿舍发现热水停了，楼道里全是抱怨，希望明天能恢复。',
    likes: 7, comments: 4, shares: 1, views: 12
  },
  {
    minutes: 120, zone: '第三食堂', emotion: 'negative', score: -0.55,
    content: '有没有同学发现第三食堂悄悄调价了？同样一份套餐比上学期贵了不少。',
    likes: 8, comments: 5, shares: 1, views: 13
  },
  {
    minutes: 420, zone: '第三食堂', emotion: 'neutral', score: 0.08,
    content: '第三食堂新开了一个窗口，价格还没贴出来，排队的人挺多，有去过的同学说说味道吗？',
    likes: 4, comments: 2, shares: 0, views: 9
  },
  {
    minutes: 60, zone: '图书馆', emotion: 'positive', score: 0.78,
    content: '图书馆四楼靠窗的位置今天能看到晚霞，写题写累了抬头看一眼，真的值了。',
    likes: 15, comments: 3, shares: 2, views: 24
  },
  {
    minutes: 240, zone: '图书馆', emotion: 'neutral', score: 0.05,
    content: '图书馆现在需要预约座位吗？看到一楼贴了通知但没看明白，有知道的同学吗。',
    likes: 3, comments: 2, shares: 0, views: 8
  },
  {
    minutes: 90, zone: '教学楼 A', emotion: 'negative', score: -0.52,
    content: '三教 402 的空调又坏了，上课热得根本听不进去，报修了两次还没人来修。',
    likes: 7, comments: 4, shares: 0, views: 11
  },
  {
    minutes: 540, zone: '教学楼 A', emotion: 'neutral', score: 0.06,
    content: '教学楼 A 空调温度好像调高了，下午上课终于不那么冷了，希望能保持。',
    likes: 5, comments: 2, shares: 0, views: 8
  },
  {
    minutes: 150, zone: '操场', emotion: 'positive', score: 0.8,
    content: '晚上十点的操场真的很治愈，跑完五圈躺在草坪上看天，白天的烦心事好像也没那么大了。',
    likes: 11, comments: 3, shares: 1, views: 18
  },
  {
    minutes: 300, zone: '操场', emotion: 'positive', score: 0.72,
    content: '夜跑打卡第 12 天，今天配速比上周快了 20 秒，操场跑步的人越来越多了。',
    likes: 8, comments: 2, shares: 1, views: 12
  },
  {
    minutes: 660, zone: '操场', emotion: 'positive', score: 0.68,
    content: '傍晚的操场有很多社团在排练，气氛特别好，路过都忍不住多看一会儿。',
    likes: 6, comments: 1, shares: 0, views: 9
  },
  {
    minutes: 540, zone: '宿舍区', emotion: 'neutral', score: 0.02,
    content: '求推荐学校附近靠谱的自行车维修点，后刹车有点问题，最好周末能开门。',
    likes: 3, comments: 2, shares: 0, views: 7
  },
  {
    minutes: 600, zone: '教学楼 A', emotion: 'neutral', score: 0.04,
    content: '今天在三教 402 捡到一个黑色 U 盘，已经交到教学楼一楼值班室，失主可以带着描述去认领。',
    likes: 4, comments: 1, shares: 0, views: 7
  },
  {
    minutes: 780, zone: '第三食堂', emotion: 'positive', score: 0.62,
    content: '第三食堂一楼新出的麻辣香锅味道不错，分量足，中午排队的人很多。',
    likes: 7, comments: 2, shares: 1, views: 10
  },
  {
    minutes: 960, zone: '教学楼 A', emotion: 'positive', score: 0.56,
    content: '教学楼 A 一楼的共享自习区新加了插座，晚上自习终于不用抢位置了。',
    likes: 6, comments: 1, shares: 0, views: 8
  },
  // —— 7 天窗口内（24 小时之外）——
  {
    minutes: 60 * 50, zone: '宿舍区', emotion: 'positive', score: 0.6,
    content: '宿舍区楼下新装了快递柜，取件方便多了，再也不用跑到校门口。',
    likes: 9, comments: 2, shares: 1, views: 12
  },
  {
    minutes: 60 * 74, zone: '图书馆', emotion: 'positive', score: 0.66,
    content: '图书馆新增了静音自习舱，可以预约使用，期末复习终于有安静的地方了。',
    likes: 10, comments: 3, shares: 1, views: 14
  },
  {
    minutes: 60 * 98, zone: '第三食堂', emotion: 'neutral', score: 0.05,
    content: '第三食堂周末营业时间调整了，中午和晚上都延后半小时，周末留校的同学注意一下。',
    likes: 4, comments: 1, shares: 0, views: 8
  },
  {
    minutes: 60 * 120, zone: '操场', emotion: 'positive', score: 0.64,
    content: '操场看台重新刷漆了，晚上灯光也更亮了，跑步的时候心情都变好了。',
    likes: 6, comments: 2, shares: 1, views: 9
  },
  // —— 7–14 天（供 7 天窗口计算环比）——
  {
    minutes: 60 * 24 * 8, zone: '宿舍区', emotion: 'neutral', score: 0.0,
    content: '宿舍区停水通知：周六上午九点到十一点检修水管，请同学们提前储水。',
    likes: 5, comments: 2, shares: 2, views: 10
  },
  {
    minutes: 60 * 24 * 9, zone: '图书馆', emotion: 'positive', score: 0.6,
    content: '图书馆一楼书吧上新了一批考研资料，可以现场借阅，需要的同学可以去看。',
    likes: 7, comments: 1, shares: 1, views: 9
  }
];

const commentPool = [
  '同感，昨天晚上也是这样，希望尽快处理。',
  '已经在后勤公众号报修了，说是明天上午来。',
  '谢谢同学分享，下午去看看。',
  '四楼靠窗确实安静，就是插座有点少。',
  '那个窗口我也去了，分量给得挺实在。',
  '跑完步吹吹风真的很解压，明天继续。',
  '这事反映过两次了，一直没人回复。',
  '晚霞那张我也拍了，今天天气是真的好。',
  '确实涨了，分量好像还少了一点。',
  '求个训练计划，配速进步好快。'
];

const insertPost = db.prepare(
  `INSERT INTO posts
   (user_id, content, anonymous, zone, like_count, comment_count, share_count, status,
    created_at, emotion, emotion_score, cpp_emotion, emotion_source, risk_level, risk_score)
   VALUES (?, ?, ?, ?, 0, 0, 0, 'published', ?, ?, ?, ?, 'cpp', 'none', 0)`
);
const insertLike = db.prepare('INSERT OR IGNORE INTO likes (user_id, post_id, created_at) VALUES (?, ?, ?)');
const insertComment = db.prepare(
  `INSERT INTO comments (post_id, user_id, content, status, created_at)
   VALUES (?, ?, ?, 'published', ?)`
);
const insertEvent = db.prepare(
  `INSERT OR IGNORE INTO opinion_events (event_id, post_id, zone, user_id, behavior_type, event_ts)
   VALUES (?, ?, ?, ?, ?, ?)`
);
const trackPost = db.prepare('INSERT INTO opinion_demo_posts (post_id, created_at) VALUES (?, ?)');

let postCount = 0;
let likeCount = 0;
let commentCount = 0;
let eventCount = 0;

db.exec('BEGIN');
try {
  posts.forEach((item, index) => {
    const createdMs = minutesAgo(item.minutes);
    const user = users[index % users.length];
    const info = insertPost.run(
      user,
      item.content,
      index % 3 === 0 ? 1 : 0,
      item.zone,
      iso(createdMs),
      item.emotion,
      item.score,
      item.emotion
    );
    const postId = Number(info.lastInsertRowid);
    trackPost.run(postId, iso(now));
    postCount += 1;

    // 点赞明细
    const likeTotal = Math.min(item.likes, users.length);
    for (let i = 0; i < likeTotal; i += 1) {
      const liker = users[(index + i + 1) % users.length];
      const likeTime = Math.min(now - 1000, createdMs + (i + 1) * 2 * 60 * 1000);
      const result = insertLike.run(liker, postId, iso(likeTime));
      if (result.changes > 0) likeCount += 1;
    }

    // 评论明细
    for (let i = 0; i < item.comments; i += 1) {
      const commenter = users[(index + i + 2) % users.length];
      const commentTime = Math.min(now - 1000, createdMs + (i + 1) * 4 * 60 * 1000);
      insertComment.run(
        postId,
        commenter,
        commentPool[(index + i) % commentPool.length],
        iso(commentTime)
      );
      commentCount += 1;
    }

    // 转发事件（同一用户 24 小时去重）
    const shareTotal = Math.min(item.shares || 0, Math.max(0, users.length - 1));
    for (let i = 0; i < shareTotal; i += 1) {
      const sharer = users[(index + i + 3) % users.length];
      const shareTime = Math.min(now - 1000, createdMs + (i + 1) * 6 * 60 * 1000);
      const result = insertEvent.run(
        `demo-repost-${stamp}-${postId}-${i}`,
        postId,
        item.zone,
        `u${sharer}`,
        'repost',
        iso(shareTime)
      );
      if (result.changes > 0) eventCount += 1;
    }

    // 浏览事件（同一用户 10 分钟去重）：分散到不同用户与时间
    const viewTotal = item.views || 0;
    for (let i = 0; i < viewTotal; i += 1) {
      const viewer = users[(index + i) % users.length];
      const offset = Math.floor(((i + 1) / (viewTotal + 1)) * Math.max(1, now - createdMs - 1000));
      const viewTime = Math.min(now - 1000, createdMs + offset);
      const result = insertEvent.run(
        `demo-view-${stamp}-${postId}-${i}`,
        postId,
        item.zone,
        `u${viewer}`,
        'view',
        iso(viewTime)
      );
      if (result.changes > 0) eventCount += 1;
    }

    db.prepare('UPDATE posts SET like_count = ?, comment_count = ?, share_count = ? WHERE id = ?').run(
      likeTotal,
      item.comments,
      shareTotal,
      postId
    );
  });
  db.exec('COMMIT');
} catch (error) {
  db.exec('ROLLBACK');
  throw error;
}

const latest = db
  .prepare("SELECT COUNT(*) AS n FROM posts WHERE status='published' AND created_at >= ?")
  .get(iso(minutesAgo(60 * 24))).n;
console.log(`演示数据已写入：${postCount} 条动态 · ${likeCount} 个点赞 · ${commentCount} 条评论 · ${eventCount} 条行为事件`);
console.log(`当前 24 小时内已发布动态：${latest} 条`);
console.log('下一步：node server.js 启动服务（会自动补算情绪与 AI 语义标签），然后打开 http://localhost:3000/#analytics');