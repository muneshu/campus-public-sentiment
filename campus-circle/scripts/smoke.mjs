import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const base = process.env.BASE_URL || 'http://localhost:3000';
const adminKey = process.env.ADMIN_KEY || 'campus-admin';

let token = '';
let failed = 0;
const createdIds = [];

function check(name, ok, detail = '') {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? `  ${detail}` : ''}`);
  if (!ok) failed += 1;
}

async function call(method, path, body, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (body) headers['Content-Type'] = 'application/json';
  if (options.auth !== false && token) headers.Authorization = `Bearer ${token}`;
  if (options.admin && !headers['X-Admin-Key']) headers['X-Admin-Key'] = adminKey;
  const response = await fetch(base + path, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined
  });
  const data = await response.json().catch(() => ({}));
  return { status: response.status, data };
}

const health = await call('GET', '/api/health');
check('健康检查', health.status === 200 && health.data.status === 'ok');
check('C++ 规则引擎就绪', health.data.engine?.ready === true, health.data.engine?.error || `port=${health.data.engine?.port}`);
check('Python 语义服务就绪', health.data.ai?.ready === true,
  health.data.ai?.error || `${health.data.ai?.python} · port=${health.data.ai?.port}`);

const login = await call('POST', '/api/auth/login', { studentNo: '2023010101', name: '林知夏' });
token = login.data.token;
check('学号登录', login.status === 200 && Boolean(token), login.data.user?.name || '');

const me = await call('GET', '/api/auth/me');
check('登录态校验', me.status === 200 && me.data.user.studentNo === '2023010101');

const tempNo = `99${String(Date.now()).slice(-8)}`;
const tempLogin = await call('POST', '/api/auth/login', { studentNo: tempNo, name: '冒烟测试' }, { auth: false });
token = tempLogin.data.token;
check('临时账号登录', tempLogin.status === 200 && Boolean(token), tempNo);

const feed = await call('GET', '/api/posts?sort=new&page=1&pageSize=5');
check('信息流分页', feed.status === 200 && feed.data.items.length === 5 && feed.data.total >= 10,
  `total=${feed.data.total}`);

const stamp = Date.now();
const created = await call('POST', '/api/posts', {
  content: `冒烟测试：信息流联通性检查 ${stamp}`,
  zone: '图书馆',
  anonymous: true
});
if (created.data.post?.id) createdIds.push(created.data.post.id);
check('匿名发帖', created.status === 201 && created.data.post.anonymous === true,
  `id=${created.data.post?.id}`);

const mine = await call('GET', '/api/posts?sort=new&page=1&pageSize=1');
check('新帖排在最新首位', mine.data.items[0]?.id === created.data.post?.id);

const hot = await call('GET', '/api/posts?sort=hot&page=1&pageSize=5');
check('热门由 C++ 热度公式排序', hot.data.rankedBy === 'engine', `rankedBy=${hot.data.rankedBy}`);

const zones = await call('GET', '/api/zones');
check('区块动态量', zones.status === 200 && zones.data.zones.length === 5,
  zones.data.zones.map((zone) => `${zone.name}:${zone.posts}`).join(' '));

const blocked = await call('POST', '/api/posts', {
  content: '有偿代考，价格私聊，包过。',
  zone: '教学楼 A'
});
check('敏感词直接拦截', blocked.status === 422 && blocked.data.moderation?.action === 'block',
  `risk=${blocked.data.moderation?.riskScore}`);

const reviewed = await call('POST', '/api/posts', {
  content: '加微信 xiaoming2024 领取期末复习资料',
  zone: '图书馆'
});
if (reviewed.data.post?.id) createdIds.push(reviewed.data.post.id);
check('命中规则转人工复核', reviewed.status === 202 && reviewed.data.post?.status === 'pending',
  reviewed.data.moderation?.reasons?.join('；') || '');

const duplicateText = `冒烟重复检测：图书馆四楼今天人不算多 ${stamp}`;
const first = await call('POST', '/api/posts', { content: duplicateText, zone: '图书馆' });
if (first.data.post?.id) createdIds.push(first.data.post.id);
const second = await call('POST', '/api/posts', { content: duplicateText, zone: '图书馆' });
if (second.data.post?.id) createdIds.push(second.data.post.id);
check('SimHash 重复内容转复核', first.status === 201 && second.status === 202,
  second.data.post?.reviewReason || second.data.message || '');

const queue = await call('GET', '/api/admin/queue', null, { admin: true });
const pendingIds = (queue.data.items || []).map((item) => item.id);
check('审核队列可读', queue.status === 200 && pendingIds.includes(reviewed.data.post?.id),
  `pending=${pendingIds.length}`);

const approve = await call('POST', `/api/admin/posts/${reviewed.data.post?.id}/review`,
  { decision: 'approve' }, { admin: true });
const afterApprove = await call('GET', '/api/posts?sort=new&page=1&pageSize=20');
check('审核通过后进入信息流',
  approve.status === 200 && afterApprove.data.items.some((item) => item.id === reviewed.data.post?.id));

const denied = await call('GET', '/api/admin/rules', null, { admin: true, headers: { 'X-Admin-Key': 'wrong' } });
check('管理密钥校验', denied.status === 401);

const newWord = `冒烟词${stamp}`;
const addRule = await call('POST', '/api/admin/rules',
  { word: newWord, category: '不文明用语', severity: 'low', action: 'flag' }, { admin: true });
check('规则库新增并热重载', addRule.status === 201 && addRule.data.reload?.status === 'reloaded',
  `rules=${addRule.data.rules?.length}`);

const flagged = await call('POST', '/api/posts', {
  content: `这条内容包含${newWord}，应被标记`,
  zone: '操场'
});
if (flagged.data.post?.id) createdIds.push(flagged.data.post.id);
check('新增规则即时生效', flagged.status === 201 && flagged.data.moderation?.action === 'flag',
  `action=${flagged.data.moderation?.action}`);

const newIndex = (addRule.data.rules || []).findIndex((rule) => rule.word === newWord);
const delRule = await call('DELETE', `/api/admin/rules/${newIndex}`, null, { admin: true });
check('规则删除并热重载', delRule.status === 200 && !delRule.data.rules.some((rule) => rule.word === newWord));

const ironic = await call('POST', '/api/posts', {
  content: `后勤效率真高，热水停三天就修好了呢，真是太感动了 ${stamp}`,
  zone: '宿舍区'
});
if (ironic.data.post?.id) createdIds.push(ironic.data.post.id);
check('AI 识别反讽并修正情绪',
  ironic.status === 201 &&
  ironic.data.post?.ai?.irony === true &&
  ironic.data.post?.ai?.topic === '后勤报修' &&
  ironic.data.post?.ai?.sentiment === 'negative' &&
  ironic.data.post?.emotion === 'negative' &&
  ironic.data.post?.emotionSource === 'ai',
  `topic=${ironic.data.post?.ai?.topic} conf=${ironic.data.post?.ai?.confidence} emotion=${ironic.data.post?.emotion}/${ironic.data.post?.emotionSource}`);

const analyticsAi = await call('GET', '/api/analytics/overview');
check('AI 语义统计进入看板',
  analyticsAi.status === 200 &&
  analyticsAi.data.ai?.ready === true &&
  analyticsAi.data.ai.analyzed > 0 &&
  analyticsAi.data.ai.irony >= 1 &&
  Array.isArray(analyticsAi.data.ai.topics) &&
  analyticsAi.data.ai.topics.some((topic) => topic.label === '后勤报修'),
  `analyzed=${analyticsAi.data.ai?.analyzed} irony=${analyticsAi.data.ai?.irony} topics=${(analyticsAi.data.ai?.topics || []).map((topic) => topic.label).join('/')}`);

const targetId = created.data.post?.id;
const like1 = await call('POST', `/api/posts/${targetId}/like`);
check('点赞落库', like1.status === 200 && like1.data.liked === true && like1.data.likeCount >= 1,
  `count=${like1.data.likeCount}`);

const like2 = await call('POST', `/api/posts/${targetId}/like`);
check('再次点击取消点赞', like2.status === 200 && like2.data.liked === false,
  `count=${like2.data.likeCount}`);

const shareBefore = await call('GET', `/api/posts/${targetId}`);
const shareOnce = await call('POST', `/api/posts/${targetId}/share`);
const shareAfter = await call('GET', `/api/posts/${targetId}`);
check('分享计数真实累加',
  shareBefore.status === 200 &&
  shareOnce.status === 200 &&
  shareOnce.data.shareCount === (shareBefore.data.shareCount || 0) + 1 &&
  shareAfter.data.shareCount === shareOnce.data.shareCount,
  `${shareBefore.data.shareCount} → ${shareOnce.data.shareCount}`);

const shareMissing = await call('POST', '/api/posts/999999/share');
check('分享不存在的动态返回 404', shareMissing.status === 404);

const commentText = `冒烟评论：图书馆四楼确实安静 ${stamp}`;
const comment = await call('POST', `/api/posts/${targetId}/comments`, { content: commentText });
check('发表评论', comment.status === 201 && comment.data.comment?.content === commentText,
  `id=${comment.data.comment?.id}`);

const commentList = await call('GET', `/api/posts/${targetId}/comments`);
check('评论列表可读', commentList.status === 200 &&
  commentList.data.items.some((item) => item.id === comment.data.comment?.id));

const badComment = await call('POST', `/api/posts/${targetId}/comments`, { content: '有偿代考，价格私聊' });
check('评论敏感词拦截', badComment.status === 422 && badComment.data.moderation?.action === 'block');

const reviewComment = await call('POST', `/api/posts/${targetId}/comments`, {
  content: '加微信 xiaoming2024 领取期末资料'
});
check('评论命中规则转复核', reviewComment.status === 202 && Boolean(reviewComment.data.message),
  reviewComment.data.moderation?.reasons?.join('；') || '');

const queue2 = await call('GET', '/api/admin/queue', null, { admin: true });
const pendingComment = (queue2.data.items || []).find(
  (item) => item.type === 'comment' && item.id === reviewComment.data.comment?.id
);
check('评论进入审核队列', Boolean(pendingComment), `pending=${queue2.data.items?.length}`);

const approveComment = await call('POST', `/api/admin/comments/${reviewComment.data.comment?.id}/review`,
  { decision: 'approve' }, { admin: true });
const commentList2 = await call('GET', `/api/posts/${targetId}/comments`);
check('评论审核通过后展示', approveComment.status === 200 &&
  commentList2.data.items.some((item) => item.id === reviewComment.data.comment?.id));

const analytics = await call('GET', '/api/analytics/overview');
check('舆情看板统计', analytics.status === 200 && analytics.data.trend.length === 24 &&
  analytics.data.zones.length === 5 && analytics.data.totals.published > 0,
  `published=${analytics.data.totals.published}`);
check('情绪分布覆盖三类', ['positive', 'neutral', 'negative'].every(
  (key) => typeof analytics.data.sentiment[key] === 'number'));
check('热点由引擎排序', analytics.data.hotPosts.length > 0 && analytics.data.engine.ready === true,
  `hot=${analytics.data.hotPosts.length}`);

const topicA = await call('POST', '/api/posts', {
  content: `冒烟话题聚合：图书馆四楼占座情况 A ${stamp}`,
  zone: '图书馆'
});
if (topicA.data.post?.id) createdIds.push(topicA.data.post.id);
const topicB = await call('POST', '/api/posts', {
  content: `冒烟话题聚合：图书馆四楼占座情况 B ${stamp}`,
  zone: '图书馆'
});
if (topicB.data.post?.id) createdIds.push(topicB.data.post.id);

const rankings = await call('GET', '/api/rankings?window=24h');
check('热榜接口可用',
  rankings.status === 200 &&
  rankings.data.window === '24h' &&
  Array.isArray(rankings.data.topics) &&
  rankings.data.zones.length === 5 &&
  rankings.data.hotPosts.length > 0,
  `topics=${rankings.data.topics?.length} posts=${rankings.data.totals?.posts}`);

const rankings7d = await call('GET', '/api/rankings?window=7d');
check('热榜支持 7 天窗口',
  rankings7d.status === 200 &&
  rankings7d.data.window === '7d' &&
  rankings7d.data.windowHours === 168 &&
  rankings7d.data.totals.posts >= rankings.data.totals.posts,
  `posts=${rankings7d.data.totals?.posts}`);

const rankingsBad = await call('GET', '/api/rankings?window=forever');
check('非法窗口回退 24h', rankingsBad.status === 200 && rankingsBad.data.window === '24h');

const rankingsAgain = await call('GET', '/api/rankings?window=24h');
check('热榜缓存命中', rankingsAgain.status === 200 && rankingsAgain.data.cached === true);

const topicWord = rankings.data.topics?.[0]?.word;
const topicDetail = topicWord
  ? await call('GET', `/api/topics/${encodeURIComponent(topicWord)}/posts?window=24h`)
  : { status: 0, data: {} };
const topicItems = topicDetail.data.items || [];
const topicSorted = topicItems.every((item, index) =>
  index === 0 || topicItems[index - 1].score >= item.score);
check('话题下钻按热度排序',
  Boolean(topicWord) &&
  topicDetail.status === 200 &&
  topicItems.length > 0 &&
  topicItems.every((item) => item.content.includes(topicWord)) &&
  topicSorted,
  `word=${topicWord} items=${topicItems.length}`);

const topicTooLong = await call('GET', `/api/topics/${encodeURIComponent('x'.repeat(41))}/posts`);
check('话题词长度校验', topicTooLong.status === 400);

const anonymousPost = await call('POST', '/api/posts', { content: '未登录不应成功', zone: '操场' }, { auth: false });
check('未登录发帖被拒绝', anonymousPost.status === 401);

const anonymousLike = await call('POST', `/api/posts/${targetId}/like`, null, { auth: false });
check('未登录点赞被拒绝', anonymousLike.status === 401);

const badLogin = await call('POST', '/api/auth/login', { studentNo: 'abc', name: '测试' }, { auth: false });
check('非法学号被拒绝', badLogin.status === 400);

const twin = await call('GET', '/api/twin/overview?window=24h');
check('孪生总览可用（51 楼栋）', twin.status === 200 && twin.data.zones?.length === 51 && twin.data.timeline?.length === 24,
  `zones=${twin.data.zones?.length} buckets=${twin.data.timeline?.length}`);

const twinHeats = twin.data.zones?.map((zone) => zone.heat) || [];
check('孪生热度落在 0–100 且非全零', twinHeats.length === 51 &&
  twinHeats.every((heat) => Number.isFinite(heat) && heat >= 0 && heat <= 100) && Math.max(...twinHeats) > 0,
  `min=${Math.min(...twinHeats)} max=${Math.max(...twinHeats)}`);

check('孪生楼栋几何与分类完整', twin.data.zones?.every((zone) =>
  zone.polygon?.length >= 3 && zone.geoPolygon?.length >= 3 &&
  zone.center && Array.isArray(zone.geoCenter) && zone.category && zone.kind),
  `sample=${twin.data.zones?.[0]?.name} center=${JSON.stringify(twin.data.zones?.[0]?.center)}`);

const twinBucketsOk = twin.data.timeline?.every((bucket) => Object.keys(bucket.zones).length === 51);
check('孪生时间轴按楼栋分片', twinBucketsOk === true && twin.data.timeline[0].label.length > 0,
  `first=${twin.data.timeline?.[0]?.label} last=${twin.data.timeline?.at(-1)?.label}`);

const twinFallback = await call('GET', '/api/twin/overview?window=bad');
check('孪生非法窗口回退 24h', twinFallback.status === 200 && twinFallback.data.window === '24h');

const twinWeek = await call('GET', '/api/twin/overview?window=7d');
check('孪生支持 7 天窗口', twinWeek.status === 200 && twinWeek.data.timeline?.length === 7 &&
  twinWeek.data.timeline?.every((bucket) => Object.keys(bucket.zones).length === 51));

const twinZone = await call('GET', '/api/twin/zones/dorm-songyuan?window=24h');
const twinProjection = twinZone.data.zone?.projection;
check('孪生楼栋下钻与推演留痕', twinZone.status === 200 && twinZone.data.zone?.id === 'dorm-songyuan' &&
  twinZone.data.zone.trend?.length === 24 && Array.isArray(twinZone.data.posts) &&
  Array.isArray(twinZone.data.projectionHistory) && twinZone.data.projectionHistory.length > 0,
  `posts=${twinZone.data.posts?.length} heat=${twinZone.data.zone?.heat} history=${twinZone.data.projectionHistory?.length}`);

check('孪生态势推演 trend-v2 区间有效', Boolean(twinProjection) &&
  twinProjection.modelVersion === 'trend-v2' &&
  twinProjection.estimated === true &&
  twinProjection.low <= twinProjection.expected && twinProjection.expected <= twinProjection.high &&
  twinProjection.low >= 0 && twinProjection.high <= 100 &&
  ['heating', 'rising', 'stable', 'cooling'].includes(twinProjection.level) &&
  Array.isArray(twinProjection.trajectory) && twinProjection.trajectory.length >= 3 &&
  Array.isArray(twinProjection.drivers) && twinProjection.drivers.length >= 4 &&
  Number.isFinite(twinProjection.confidence),
  `${twinProjection?.current}→${twinProjection?.expected} ${twinProjection?.low}—${twinProjection?.high} ${twinProjection?.level} conf=${twinProjection?.confidence}`);

const twinLegacy = await call('GET', '/api/twin/zones/dorm?window=24h');
check('孪生旧五区标识兼容映射', twinLegacy.status === 200 && twinLegacy.data.zone?.id === 'dorm-songyuan',
  `id=${twinLegacy.data.zone?.id}`);

const twinDelta = twin.data.summary?.delta;
check('孪生环比、峰值与数据源统计', (twinDelta === null || Number.isFinite(twinDelta)) &&
  Boolean(twin.data.summary?.peak?.label) && Number.isFinite(twin.data.summary?.peak?.heat) &&
  twin.data.summary?.livePosts + twin.data.summary?.samplePosts === twin.data.summary?.posts,
  `delta=${twinDelta} peak=${twin.data.summary?.peak?.label}/${twin.data.summary?.peak?.heat} live=${twin.data.summary?.livePosts}`);

check('孪生事件流按热度排序', Array.isArray(twin.data.events) && twin.data.events.length > 0 &&
  twin.data.events.every((item) => item.zoneId && item.zoneName && item.content) &&
  twin.data.events.every((item, index, list) => index === 0 || list[index - 1].score >= item.score),
  `events=${twin.data.events?.length}`);

check('孪生时间轴热点标记', Array.isArray(twin.data.marks) && twin.data.marks.length === twin.data.timeline.length &&
  twin.data.marks.every((mark) => mark.zoneId && typeof mark.heat === 'number'),
  `marks=${twin.data.marks?.length}`);

check('孪生全局预警结构', Array.isArray(twin.data.alerts) && twin.data.alerts.length === twin.data.summary.alerts &&
  twin.data.alerts.every((alert) => alert.zoneId && alert.zoneName && alert.title),
  `alerts=${twin.data.alerts?.length}`);

check('孪生楼栋环比与活跃片', Number.isFinite(twin.data.zones?.[0]?.avgHeat) &&
  typeof twin.data.zones?.[0]?.activeBuckets === 'number' &&
  'delta' in (twin.data.zones?.[0] || {}),
  `avg=${twin.data.zones?.[0]?.avgHeat} buckets=${twin.data.zones?.[0]?.activeBuckets}`);

const twinMissing = await call('GET', '/api/twin/zones/unknown?window=24h');
check('孪生非法区块返回 404', twinMissing.status === 404);

const kbHealth = await call('GET', '/api/kb/health');
check('知识库索引就绪', kbHealth.status === 200 && kbHealth.data.docs >= 8 && kbHealth.data.chunks > 0,
  `docs=${kbHealth.data.docs} chunks=${kbHealth.data.chunks}`);

const kbSearch = await call('POST', '/api/kb/search', { query: '宿舍热水几点供应' }, { auth: false });
check('知识库检索命中正确文档', kbSearch.status === 200 && kbSearch.data.items.length > 0 &&
  kbSearch.data.items[0].title.includes('后勤'),
  `${kbSearch.data.items?.[0]?.title || ''} · ${kbSearch.data.items?.[0]?.section || ''}`);

const kbAsk = await call('POST', '/api/kb/ask', { question: '校园卡丢了怎么补办？' }, { auth: false });
check('知识库问答带引用', kbAsk.status === 200 && Boolean(kbAsk.data.answer) &&
  Array.isArray(kbAsk.data.citations) && kbAsk.data.citations.length > 0,
  `mode=${kbAsk.data.mode} cites=${kbAsk.data.citations?.length} model=${kbAsk.data.model}`);

const kbEmpty = await call('POST', '/api/kb/search', { query: '   ' }, { auth: false });
check('知识库拒绝空查询', kbEmpty.status === 400);

const shellPage = await fetch(base + '/').then((response) => response.text()).catch(() => '');
check('统一控制台包含六个视图', shellPage.includes('data-view="twin"') &&
  shellPage.includes('data-view="analytics"') && shellPage.includes('data-view="rankings"') &&
  shellPage.includes('data-view="admin"') && shellPage.includes('data-view="kb"') &&
  shellPage.includes('/router.js'));

const redirectPage = await fetch(base + '/analytics.html').then((response) => response.text()).catch(() => '');
check('旧地址跳转统一控制台', redirectPage.includes("location.replace('/#analytics')"));

const routerScript = await fetch(base + '/router.js').then((response) => response.status).catch(() => 0);
check('单页路由脚本可加载', routerScript === 200);

if (!process.env.BASE_URL) {
  try {
    const db = new DatabaseSync(fileURLToPath(new URL('../data/campus.db', import.meta.url)));
    const tempUserId = tempLogin.data.user?.id;
    if (tempUserId) {
      db.prepare('DELETE FROM likes WHERE user_id = ?').run(tempUserId);
      db.prepare('DELETE FROM comments WHERE user_id = ?').run(tempUserId);
    }
    const remove = db.prepare('DELETE FROM posts WHERE id = ?');
    createdIds.filter(Boolean).forEach((id) => remove.run(id));
    db.prepare('DELETE FROM users WHERE student_no = ?').run(tempNo);
    db.close();
  } catch {
    // 清理失败不影响测试结论
  }
}

console.log(failed ? `\n${failed} 项失败` : '\n全部通过');
process.exit(failed ? 1 : 0);
