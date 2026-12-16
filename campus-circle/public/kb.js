(() => {
const $ = (sel) => document.querySelector(sel);

const SAMPLES = [
  '宿舍热水几点供应？',
  '校园卡丢了怎么补办？',
  '图书馆能预约座位吗？',
  '食堂吃到异物怎么投诉？'
];

const form = $('#kbForm');
const input = $('#kbInput');
const askBtn = $('#kbAskBtn');
const counter = $('#kbCounter');
const modeTag = $('#kbMode');
const answerBox = $('#kbAnswer');
const citationList = $('#kbCitations');
const statsBox = $('#kbStats');
const llmNote = $('#kbLlmNote');
const docsBox = $('#kbDocs');
const builtAt = $('#kbBuiltAt');

let busy = false;

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function renderSamples() {
  const box = $('#kbSamples');
  box.innerHTML = '';
  SAMPLES.forEach((question) => {
    const chip = el('button', 'kb-chip', question);
    chip.type = 'button';
    chip.addEventListener('click', () => {
      input.value = question;
      syncCounter();
      ask(question);
    });
    box.appendChild(chip);
  });
}

function syncCounter() {
  counter.textContent = `${input.value.length} / 200`;
  counter.classList.toggle('is-warn', input.value.length > 180);
}

function llmState(llm) {
  if (!llm || !llm.enabled) return { label: '未启用', hint: '未配置 LLM_BASE_URL，使用 BM25 抽取式回答。' };
  if (llm.online === true) return { label: '在线', hint: `LLM 已连接：${llm.model}，回答由检索片段生成。` };
  if (llm.online === false) {
    return { label: '不可达', hint: `LLM 不可达（${llm.probeError || '连接失败'}），已自动降级为抽取式回答。` };
  }
  return { label: '未验证', hint: `已配置 ${llm.model}，首次提问时验证连通性。` };
}

function renderHealth(data) {
  const llm = data.llm || {};
  const state = llmState(llm);

  statsBox.innerHTML = '';
  [
    ['文档', data.docs, 'ai/kb/*.md'],
    ['片段', data.chunks, '按小节切块'],
    ['LLM', state.label, llm.enabled ? llm.model : 'BM25 兜底']
  ].forEach(([label, value, hint]) => {
    const card = el('div', 'statcard');
    card.appendChild(el('span', 'statcard__label', label));
    card.appendChild(el('strong', 'statcard__value', String(value)));
    card.appendChild(el('span', 'statcard__hint', hint));
    statsBox.appendChild(card);
  });

  modeTag.textContent = llm.online === true ? `LLM · ${llm.model}` : '离线检索 · BM25';
  modeTag.dataset.mode = llm.online === true ? 'llm' : 'local';

  llmNote.textContent = state.hint;
  builtAt.textContent = data.builtAt ? `索引 ${new Date(data.builtAt * 1000).toLocaleTimeString('zh-CN', { hour12: false })}` : '';

  docsBox.innerHTML = '';
  (data.sources || []).forEach((doc) => {
    const row = el('div', 'kb-doc');
    row.appendChild(el('strong', 'kb-doc__name', doc.name));
    row.appendChild(el('span', 'kb-doc__meta', `${doc.sections} 节 · ${doc.chars} 字`));
    docsBox.appendChild(row);
  });
}

function renderAnswer(data) {
  answerBox.innerHTML = '';
  const meta = el('div', 'kb-answer__meta');
  const badge = el('span', 'kb-badge', data.mode === 'llm' ? 'LLM 生成' : data.mode === 'none' ? '未命中' : '抽取式回答');
  badge.dataset.mode = data.mode;
  meta.appendChild(badge);
  meta.appendChild(el('span', 'kb-answer__latency', `${data.latency} ms · ${data.model}`));
  answerBox.appendChild(meta);

  (data.answer || '').split('\n').filter((line) => line.trim()).forEach((line) => {
    answerBox.appendChild(el('p', 'kb-answer__line', line));
  });
}

function renderCitations(items) {
  citationList.innerHTML = '';
  items.forEach((item) => {
    const li = el('li', 'kb-cite');
    const head = el('div', 'kb-cite__head');
    head.appendChild(el('span', 'kb-cite__n', `[${item.n}]`));
    head.appendChild(el('strong', 'kb-cite__title', `${item.title} · ${item.section}`));
    head.appendChild(el('span', 'kb-cite__score', item.score.toFixed(1)));
    li.appendChild(head);
    li.appendChild(el('p', 'kb-cite__snippet', item.snippet));
    citationList.appendChild(li);
  });
}

function renderError(message) {
  answerBox.innerHTML = '';
  const meta = el('div', 'kb-answer__meta');
  const badge = el('span', 'kb-badge', '提问失败');
  badge.dataset.mode = 'error';
  meta.appendChild(badge);
  answerBox.appendChild(meta);
  answerBox.appendChild(el('p', 'kb-answer__line', message));
  citationList.innerHTML = '';
}

async function ask(question) {
  const text = (question || '').trim();
  if (!text || busy) return;

  busy = true;
  askBtn.disabled = true;
  askBtn.textContent = '检索中…';

  try {
    const response = await fetch('/api/kb/ask', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ question: text })
    });
    const data = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(data.error || `HTTP ${response.status}`);
    renderAnswer(data);
    renderCitations(data.citations || []);
  } catch (error) {
    renderError(`提问失败：${error.message}`);
  } finally {
    busy = false;
    askBtn.disabled = false;
    askBtn.textContent = '提问';
  }
}

async function loadHealth() {
  try {
    const response = await fetch('/api/kb/health');
    const data = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(data.error || '知识库服务不可用');
    renderHealth(data);
  } catch (error) {
    modeTag.textContent = '知识库离线';
    modeTag.dataset.mode = 'down';
    llmNote.textContent = `${error.message}，请确认 Python 语义服务已启动。`;
    docsBox.innerHTML = '';
    statsBox.innerHTML = '';
  }
}

form.addEventListener('submit', (event) => {
  event.preventDefault();
  ask(input.value);
});

input.addEventListener('input', syncCounter);
input.addEventListener('keydown', (event) => {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault();
    form.requestSubmit();
  }
});

window.CampusViews = window.CampusViews || {};
window.CampusViews.kb = { refresh: loadHealth };

renderSamples();
syncCounter();
loadHealth();
})();
