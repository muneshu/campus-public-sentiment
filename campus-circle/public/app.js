(() => {
const ICONS = {
  like: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20s-7-4.6-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.4-7 10-7 10z"/></svg>',
  comment: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 5h16v11H9l-5 4V5z"/></svg>',
  share: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1.5 1.5"/><path d="M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1.5-1.5"/></svg>'
};

const state = {
  token: localStorage.getItem('campus_token') || '',
  user: null,
  sort: 'new',
  page: 1,
  pageSize: 8,
  items: [],
  total: 0,
  hasMore: false,
  loading: false,
  currentPost: null
};

const $ = (sel) => document.querySelector(sel);

const composer = $('#composer');
const loginPanel = $('#loginPanel');
const loginForm = $('#loginForm');
const studentNoInput = $('#studentNo');
const nicknameInput = $('#nickname');
const userChip = $('#userChip');
const userAvatar = $('#userAvatar');
const userName = $('#userName');
const logoutBtn = $('#logoutBtn');
const composeAvatar = $('#composeAvatar');
const composeText = $('#composeText');
const composeZone = $('#composeZone');
const anonSwitch = $('#anonSwitch');
const anonLabel = $('#anonLabel');
const charCount = $('#charCount');
const publishBtn = $('#publishBtn');
const sortTabs = $('#sortTabs');
const postList = $('#postList');
const feedMeta = $('#feedMeta');
const feedEmpty = $('#feedEmpty');
const loadMore = $('#loadMore');
const zoneBars = $('#zoneBars');
const topicChips = $('#topicChips');
const toastEl = $('#toast');

const commentDrawer = $('#commentDrawer');
const drawerMask = $('#drawerMask');
const drawerClose = $('#drawerClose');
const drawerMeta = $('#drawerMeta');
const drawerPost = $('#drawerPost');
const commentList = $('#commentList');
const commentForm = $('#commentForm');
const commentInput = $('#commentInput');
const commentCounter = $('#commentCounter');
const commentSubmit = $('#commentSubmit');

let toastTimer;

function toast(message) {
  toastEl.textContent = message;
  toastEl.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.remove('show'), 2000);
}

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text != null) node.textContent = text;
  return node;
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.body) headers['Content-Type'] = 'application/json';
  if (state.token) headers.Authorization = `Bearer ${state.token}`;

  const response = await fetch(path, { ...options, headers });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || `请求失败（${response.status}）`);
  return data;
}

function paintAvatar(node, name, color, anonymous) {
  node.textContent = anonymous ? '匿' : (name || '我').slice(0, 1);
  node.style.background = color || '#2F7D62';
}

function renderAuth() {
  const logged = Boolean(state.user);
  composer.hidden = !logged;
  loginPanel.hidden = logged;
  userChip.hidden = !logged;

  if (logged) {
    userName.textContent = state.user.name;
    paintAvatar(userAvatar, state.user.name, state.user.color);
    paintAvatar(composeAvatar, state.user.name, state.user.color);
    composeText.placeholder = `${state.user.name}，分享此刻的校园生活……`;
  } else {
    composeText.placeholder = '分享此刻的校园生活，或说点树洞里的话……';
  }
  updateComposer();
}

function updateComposer() {
  const length = composeText.value.length;
  charCount.textContent = `${length} / 1000`;
  charCount.classList.toggle('is-warn', length > 900);
  publishBtn.disabled = !state.user || length === 0 || length > 1000;
}

function timeAgo(iso) {
  const diff = Date.now() - new Date(iso).getTime();
  const minutes = Math.floor(diff / 60000);
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes} 分钟前`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;
  const days = Math.floor(hours / 24);
  if (days < 7) return `${days} 天前`;
  return new Date(iso).toLocaleDateString('zh-CN');
}

function actionButton(type, post) {
  const button = el('button', 'action');
  button.type = 'button';
  button.dataset.action = type;
  button.innerHTML = `${ICONS[type]}<span></span>`;

  const paint = () => {
    const count = type === 'like' ? post.likeCount : type === 'share' ? (post.shareCount || 0) : post.commentCount;
    const prefix = type === 'like' ? (post.liked ? '已赞' : '赞') : type === 'share' ? '分享' : '评论';
    button.querySelector('span').textContent = `${prefix} ${count}`;
    button.classList.toggle('is-active', type === 'like' && Boolean(post.liked));
  };
  paint();

  button.addEventListener('click', () => {
    if (type === 'like') toggleLike(post, paint);
    else if (type === 'share') sharePost(post, paint);
    else openComments(post);
  });
  return button;
}

function copyText(text) {
  if (navigator.clipboard?.writeText) return navigator.clipboard.writeText(text);
  return new Promise((resolve, reject) => {
    const area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    try {
      document.execCommand('copy') ? resolve() : reject(new Error('复制失败'));
    } catch (error) {
      reject(error);
    } finally {
      area.remove();
    }
  });
}

async function sharePost(post, paint) {
  const link = `${location.origin}${location.pathname}#feed?post=${post.id}`;
  try {
    await copyText(link);
    toast('分享链接已复制');
  } catch {
    toast('复制失败，请手动复制地址栏链接');
    return;
  }
  try {
    const data = await api(`/api/posts/${post.id}/share`, { method: 'POST' });
    post.shareCount = data.shareCount;
    paint();
  } catch {
    // 链接已经复制成功，计数失败不打断用户
  }
}

async function toggleLike(post, paint) {
  if (!state.user) {
    toast('登录后才能点赞');
    return;
  }
  try {
    const data = await api(`/api/posts/${post.id}/like`, { method: 'POST' });
    post.liked = data.liked;
    post.likeCount = data.likeCount;
    paint();
  } catch (error) {
    toast(error.message);
  }
}

function updateCommentCounter() {
  commentCounter.textContent = `${commentInput.value.length} / 300`;
}

function closeComments() {
  commentDrawer.hidden = true;
  state.currentPost = null;
  document.body.classList.remove('is-locked');
}

function openComments(post) {
  state.currentPost = post;
  drawerMeta.textContent = `${post.author.name} · ${post.zone}`;
  drawerPost.textContent = post.content;
  commentInput.value = '';
  updateCommentCounter();
  commentDrawer.hidden = false;
  document.body.classList.add('is-locked');
  loadComments(post.id);
  setTimeout(() => commentInput.focus(), 80);
}

function renderComments(items) {
  commentList.innerHTML = '';
  if (items.length === 0) {
    commentList.appendChild(el('p', 'cempty', '还没有评论，来说第一句。'));
    return;
  }
  items.forEach((item) => {
    const row = el('div', 'comment');
    const head = el('div', 'comment__head');
    const avatar = el('span', 'avatar avatar--xs');
    paintAvatar(avatar, item.author.name, item.author.color);
    head.append(avatar, el('strong', 'comment__name', item.author.name));
    if (item.mine) head.appendChild(el('span', 'tag tag--mine', '我的'));
    head.appendChild(el('span', 'comment__time', timeAgo(item.createdAt)));
    row.append(head, el('p', 'comment__body', item.content));
    commentList.appendChild(row);
  });
}

async function loadComments(postId) {
  commentList.innerHTML = '';
  commentList.appendChild(el('p', 'cempty', '评论加载中…'));
  try {
    const data = await api(`/api/posts/${postId}/comments`);
    renderComments(data.items);
  } catch (error) {
    commentList.innerHTML = '';
    commentList.appendChild(el('p', 'cempty', error.message));
  }
}

function postCard(post) {
  const card = el('article', 'post');
  card.dataset.id = String(post.id);

  const head = el('div', 'post__head');
  const avatar = el('span', 'avatar');
  paintAvatar(avatar, post.author.name, post.author.color, post.anonymous);

  const who = el('div', 'post__who');
  const line = el('div', 'post__nameline');
  line.appendChild(el('strong', 'post__name', post.author.name));
  if (post.anonymous) line.appendChild(el('span', 'tag tag--muted', '树洞'));
  line.appendChild(el('span', 'tag tag--zone', post.zone));
  if (post.ai?.irony) line.appendChild(el('span', 'tag tag--warn', '反讽'));
  if (post.ai?.topic && post.ai.topic !== '校园日常') {
    line.appendChild(el('span', 'tag tag--ai', `#${post.ai.topic}`));
  }
  if (post.mine) line.appendChild(el('span', 'tag tag--mine', '我的'));
  who.appendChild(line);
  who.appendChild(el('span', 'post__time', timeAgo(post.createdAt)));

  head.append(avatar, who);

  const body = el('p', 'post__body', post.content);

  const foot = el('div', 'post__foot');
  foot.append(actionButton('like', post), actionButton('comment', post), actionButton('share', post));

  card.append(head, body, foot);
  return card;
}

function renderSkeleton() {
  postList.innerHTML = '';
  for (let i = 0; i < 3; i += 1) {
    const card = el('article', 'post post--skeleton');
    const head = el('div', 'post__head');
    const avatar = el('span', 'sk sk--avatar');
    const who = el('div', 'post__who');
    const l1 = el('div', 'sk sk--line sk--w40');
    const l2 = el('div', 'sk sk--line sk--w70');
    who.append(l1, l2);
    head.append(avatar, who);
    card.append(head, el('div', 'sk sk--line sk--w90'), el('div', 'sk sk--line sk--w70'));
    postList.appendChild(card);
  }
}

function renderPosts() {
  postList.innerHTML = '';
  state.items.forEach((post) => postList.appendChild(postCard(post)));
  feedEmpty.hidden = state.items.length > 0;
  loadMore.hidden = !state.hasMore;
  feedMeta.textContent = state.total ? `共 ${state.total} 条动态` : '';
}

async function loadPosts(reset) {
  if (state.loading) return;
  state.loading = true;

  if (reset) {
    state.page = 1;
    state.items = [];
    renderSkeleton();
    loadMore.hidden = true;
  }

  try {
    const data = await api(`/api/posts?sort=${state.sort}&page=${state.page}&pageSize=${state.pageSize}`);
    state.items = reset ? data.items : state.items.concat(data.items);
    state.total = data.total;
    state.hasMore = data.hasMore;
    renderPosts();
  } catch (error) {
    if (!reset) state.page -= 1;
    toast(error.message);
    renderPosts();
  } finally {
    state.loading = false;
    if (state.pendingFocus) {
      const id = state.pendingFocus;
      state.pendingFocus = null;
      focusPost(id);
    }
  }
}

function highlightCard(card) {
  card.classList.add('post--focus');
  card.scrollIntoView({ behavior: 'smooth', block: 'center' });
}

async function focusPost(id) {
  if (!id) return;
  if (state.loading) {
    state.pendingFocus = id;
    return;
  }

  const existing = postList.querySelector(`[data-id="${id}"]`);
  if (existing) {
    highlightCard(existing);
    return;
  }

  try {
    const post = await api(`/api/posts/${id}`);
    if (postList.querySelector(`[data-id="${id}"]`)) return;
    const card = postCard(post);
    card.classList.add('post--focus');
    postList.prepend(card);
    card.scrollIntoView({ behavior: 'smooth', block: 'center' });
  } catch {
    toast('分享的动态不存在或已删除');
  }
}

async function loadZones() {
  try {
    const { zones } = await api('/api/zones');
    const max = Math.max(1, ...zones.map((zone) => zone.posts));
    zoneBars.innerHTML = '';
    zones.forEach((zone) => {
      const row = el('div', 'zonebar');
      row.appendChild(el('span', 'zonebar__name', zone.name));
      const track = el('div', 'zonebar__track');
      const fill = el('i', 'zonebar__fill');
      fill.style.width = `${Math.round((zone.posts / max) * 100)}%`;
      track.appendChild(fill);
      row.append(track, el('span', 'zonebar__num', String(zone.posts)));
      zoneBars.appendChild(row);
    });
  } catch (error) {
    toast(error.message);
  }
}

async function loadTopics() {
  try {
    const data = await api('/api/rankings?window=24h');
    const topics = (data.topics || []).slice(0, 6);
    topicChips.innerHTML = '';
    if (topics.length === 0) {
      topicChips.appendChild(el('p', 'cempty', '当前还没有形成话题。'));
      return;
    }
    topics.forEach((topic) => {
      const link = el('a', 'topicchip', `#${topic.word}`);
      link.href = `#rankings?topic=${encodeURIComponent(topic.word)}`;
      link.title = `${topic.posts} 条动态 · 热度 ${topic.heat}`;
      topicChips.appendChild(link);
    });
  } catch (error) {
    toast(error.message);
  }
}

function setSort(sort) {
  state.sort = sort;
  Array.from(sortTabs.children).forEach((tab) => {
    const active = tab.dataset.sort === sort;
    tab.classList.toggle('is-active', active);
    tab.setAttribute('aria-selected', String(active));
  });
  loadPosts(true);
}

sortTabs.addEventListener('click', (event) => {
  const tab = event.target.closest('.tab');
  if (tab && tab.dataset.sort !== state.sort) setSort(tab.dataset.sort);
});

anonSwitch.addEventListener('click', () => {
  const next = anonSwitch.getAttribute('aria-checked') !== 'true';
  anonSwitch.setAttribute('aria-checked', String(next));
  anonLabel.textContent = next ? '匿名发布' : '实名发布';
});

composeText.addEventListener('input', updateComposer);

publishBtn.addEventListener('click', async () => {
  if (!state.user) {
    toast('请先登录');
    return;
  }
  const content = composeText.value.trim();
  if (!content) {
    toast('先写点什么再发布');
    return;
  }

  publishBtn.disabled = true;
  try {
    const data = await api('/api/posts', {
      method: 'POST',
      body: JSON.stringify({
        content,
        zone: composeZone.value,
        anonymous: anonSwitch.getAttribute('aria-checked') === 'true'
      })
    });
    composeText.value = '';
    updateComposer();

    if (data.post && data.post.status === 'pending') {
      toast(data.message || '内容已提交人工复核');
      return;
    }

    if (state.sort !== 'new') setSort('new');
    else loadPosts(true);
    loadZones();
    loadTopics();
    toast('已发布，动态已进入信息流');
  } catch (error) {
    toast(error.message);
    updateComposer();
  }
});

loginForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  try {
    const data = await api('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({
        studentNo: studentNoInput.value.trim(),
        name: nicknameInput.value.trim()
      })
    });
    state.token = data.token;
    state.user = data.user;
    localStorage.setItem('campus_token', state.token);
    renderAuth();
    loadPosts(true);
    toast(`欢迎，${data.user.name}`);
  } catch (error) {
    toast(error.message);
  }
});

logoutBtn.addEventListener('click', () => {
  state.token = '';
  state.user = null;
  localStorage.removeItem('campus_token');
  closeComments();
  renderAuth();
  loadPosts(true);
  toast('已退出登录');
});

drawerMask.addEventListener('click', closeComments);
drawerClose.addEventListener('click', closeComments);
commentInput.addEventListener('input', updateCommentCounter);

document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && !commentDrawer.hidden) closeComments();
});

commentForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  if (!state.user) {
    toast('登录后才能评论');
    return;
  }
  const post = state.currentPost;
  if (!post) return;

  const content = commentInput.value.trim();
  if (!content) {
    toast('先写点什么再发表');
    return;
  }

  commentSubmit.disabled = true;
  try {
    const data = await api(`/api/posts/${post.id}/comments`, {
      method: 'POST',
      body: JSON.stringify({ content })
    });
    commentInput.value = '';
    updateCommentCounter();

    if (data.message) {
      toast(data.message);
    } else {
      post.commentCount += 1;
      renderPosts();
      toast('评论已发布');
    }
    await loadComments(post.id);
  } catch (error) {
    toast(error.message);
  } finally {
    commentSubmit.disabled = false;
  }
});

loadMore.addEventListener('click', () => {
  if (state.loading) return;
  state.page += 1;
  loadPosts(false);
});

async function restoreSession() {
  if (!state.token) return;
  try {
    const data = await api('/api/auth/me');
    state.user = data.user;
  } catch {
    state.token = '';
    state.user = null;
    localStorage.removeItem('campus_token');
  }
}

async function init() {
  renderAuth();
  await restoreSession();
  renderAuth();
  loadPosts(true);
  loadZones();
  loadTopics();
  const initialPost = new URLSearchParams((location.hash.split('?')[1] || '')).get('post');
  if (initialPost) focusPost(Number(initialPost));
}

window.CampusViews = window.CampusViews || {};
window.CampusViews.feed = {
  refresh() {
    loadPosts(true);
    loadZones();
    loadTopics();
  },
  focusPost
};

init();
})();
