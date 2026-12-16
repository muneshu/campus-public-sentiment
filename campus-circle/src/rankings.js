import { db, ZONES } from './db.js';
import { engineStatus, hotnessBatch, extractKeywords } from './engine.js';

const WINDOWS = { '24h': 24, '7d': 24 * 7 };
const TTL = 60_000;
const MAX_TOPICS = 8;
const MAX_HOT_POSTS = 10;
const cache = new Map();

export const RANK_WINDOWS = Object.keys(WINDOWS);

export const normalizeWindow = (value) => (value in WINDOWS ? value : '24h');

function sinceFor(windowKey) {
  return new Date(Date.now() - WINDOWS[windowKey] * 3_600_000).toISOString();
}

async function scoreRows(rows) {
  const now = Date.now();
  const scores = await hotnessBatch(
    rows.map((row) => ({
      likeCount: row.like_count,
      commentCount: row.comment_count,
      shareCount: row.share_count,
      ageHours: Math.max(0, (now - new Date(row.created_at).getTime()) / 3_600_000)
    }))
  );
  return rows.map((row, index) => ({
    id: row.id,
    content: row.content,
    zone: row.zone,
    emotion: row.emotion || 'neutral',
    likeCount: row.like_count,
    commentCount: row.comment_count,
    createdAt: row.created_at,
    score: Number(scores ? scores[index] ?? row.like_count : row.like_count)
  }));
}

async function build(windowKey) {
  const rows = db
    .prepare(
      `SELECT id, content, zone, like_count, comment_count, share_count, emotion, created_at
       FROM posts
       WHERE status = 'published' AND created_at >= ?
       ORDER BY created_at DESC LIMIT 300`
    )
    .all(sinceFor(windowKey));

  const posts = await scoreRows(rows);

  const keywords = (await extractKeywords(posts.map((post) => post.content.slice(0, 200)))) || [];
  const topics = keywords
    .map((item) => {
      const matched = posts.filter((post) => post.content.includes(item.word));
      return {
        word: item.word,
        posts: matched.length,
        likes: matched.reduce((sum, post) => sum + post.likeCount, 0),
        comments: matched.reduce((sum, post) => sum + post.commentCount, 0),
        negative: matched.filter((post) => post.emotion === 'negative').length,
        heat: Number(matched.reduce((sum, post) => sum + post.score, 0).toFixed(1)),
        lastAt: matched[0]?.createdAt || '',
        topPost: matched.length
          ? {
              id: matched[0].id,
              content: matched[0].content,
              zone: matched[0].zone
            }
          : null
      };
    })
    .filter((topic) => topic.posts >= 2)
    .sort((a, b) => b.heat - a.heat)
    .slice(0, MAX_TOPICS);

  const zones = ZONES.map((name) => {
    const items = posts.filter((post) => post.zone === name);
    return {
      name,
      posts: items.length,
      likes: items.reduce((sum, post) => sum + post.likeCount, 0),
      comments: items.reduce((sum, post) => sum + post.commentCount, 0),
      negative: items.filter((post) => post.emotion === 'negative').length,
      heat: Number(items.reduce((sum, post) => sum + post.score, 0).toFixed(1))
    };
  }).sort((a, b) => b.heat - a.heat);

  const hotPosts = [...posts].sort((a, b) => b.score - a.score).slice(0, MAX_HOT_POSTS);

  return {
    window: windowKey,
    windowHours: WINDOWS[windowKey],
    generatedAt: new Date().toISOString(),
    totals: {
      posts: posts.length,
      likes: posts.reduce((sum, post) => sum + post.likeCount, 0),
      comments: posts.reduce((sum, post) => sum + post.commentCount, 0),
      topics: topics.length
    },
    topics,
    zones,
    hotPosts,
    engine: engineStatus()
  };
}

export async function getRankings(windowKey) {
  const key = normalizeWindow(windowKey);
  const hit = cache.get(key);
  if (hit && Date.now() - hit.builtAt < TTL) return { ...hit.data, cached: true };

  const data = await build(key);
  cache.set(key, { builtAt: Date.now(), data });
  return { ...data, cached: false };
}

export function invalidateRankings() {
  cache.clear();
}

export async function refreshRankings() {
  for (const key of RANK_WINDOWS) {
    try {
      await getRankings(key);
    } catch {
      // 定时刷新失败时保留旧快照，等待下一轮
    }
  }
}

export async function topicPosts(word, windowKey, limit = 20) {
  const rows = db
    .prepare(
      `SELECT p.id, p.content, p.zone, p.anonymous, p.like_count, p.comment_count, p.share_count,
              p.emotion, p.created_at, p.user_id, u.name AS author_name
       FROM posts p JOIN users u ON u.id = p.user_id
       WHERE p.status = 'published' AND p.created_at >= ?
       ORDER BY p.created_at DESC LIMIT 300`
    )
    .all(sinceFor(normalizeWindow(windowKey)));

  const matched = rows.filter((row) => row.content.includes(word));
  const scored = await scoreRows(matched);
  const byId = new Map(matched.map((row) => [row.id, row]));

  return scored
    .sort((a, b) => b.score - a.score)
    .slice(0, limit)
    .map((item) => ({ ...byId.get(item.id), score: item.score }));
}
