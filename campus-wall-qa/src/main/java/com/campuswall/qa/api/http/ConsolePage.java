package com.campuswall.qa.api.http;

/**
 * 内置单页控制台（矿大品牌风）。
 * <p>零外部依赖：全部样式与脚本内联，不引用任何 CDN、外部字体或图标库，
 * 保证离线环境与内网部署可直接打开。</p>
 * <p>交互：提问走 SSE 流式接口 {@code /api/qa/stream}，答案逐字呈现；
 * 多轮对话按轮次追加到对话流（问题气泡 + 回答卡片），同一页面复用会话标识，
 * 支撑最近 6 轮指代补全；「新对话」按钮清空记录并切换新会话。</p>
 */
final class ConsolePage {

    private ConsolePage() {
    }

    /** 页面 HTML。 */
    static final String HTML = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>校园墙 AI 智能问答 · 中国矿业大学</title>
            <style>
            :root{
              --blue:#1b4f9c;--blue-2:#2c6bd1;--blue-soft:#e8effa;
              --paper:#f6f4ef;--card:#fff;--ink:#16233a;--muted:#6e7891;
              --line:#e4dfd4;--gold:#b08a3e;
            }
            *{box-sizing:border-box}
            html,body{min-height:100%}
            body{
              margin:0;color:var(--ink);background:var(--paper);
              font-family:-apple-system,"Segoe UI","Microsoft YaHei",system-ui,sans-serif;
              -webkit-font-smoothing:antialiased;
            }
            body::before{
              content:"";position:fixed;inset:0;pointer-events:none;z-index:0;
              background:
                repeating-linear-gradient(168deg,rgba(27,79,156,.045) 0 2px,transparent 2px 26px),
                radial-gradient(1100px 520px at 50% -14%,rgba(27,79,156,.13),transparent 70%);
            }
            .wrap{position:relative;z-index:1;max-width:860px;margin:0 auto;padding:40px 22px 64px}
            .brand{display:flex;align-items:center;gap:14px;margin-bottom:6px}
            .mark{
              width:46px;height:46px;flex:none;border-radius:50%;display:grid;place-items:center;
              background:linear-gradient(150deg,var(--blue),#123a75);color:#fff;
              font-family:"Songti SC","STSong",serif;font-size:22px;letter-spacing:1px;
              box-shadow:0 6px 16px rgba(27,79,156,.28);
            }
            h1{
              margin:0;font-size:23px;letter-spacing:.5px;font-weight:600;
              font-family:"Songti SC","STSong","Noto Serif CJK SC",serif;
            }
            .sub{margin:4px 0 0;color:var(--muted);font-size:13px}
            .rule{height:3px;width:56px;background:var(--gold);border-radius:2px;margin:18px 0 22px}
            .panel{
              background:var(--card);border:1px solid var(--line);border-radius:16px;
              padding:18px;box-shadow:0 10px 30px rgba(22,35,58,.06);
              position:sticky;bottom:14px;z-index:6;margin-top:22px;
            }
            .row{display:flex;gap:10px}
            input{
              flex:1;min-width:0;border:1px solid var(--line);border-radius:10px;
              padding:13px 14px;font-size:15px;color:var(--ink);background:#fdfcfa;outline:none;
              transition:border-color .18s,box-shadow .18s;
            }
            input::placeholder{color:#a6adbd}
            input:focus{border-color:var(--blue-2);box-shadow:0 0 0 3px rgba(44,107,209,.13)}
            button.go{
              border:0;border-radius:10px;padding:0 22px;font-size:15px;color:#fff;cursor:pointer;
              background:linear-gradient(150deg,var(--blue),var(--blue-2));
              box-shadow:0 6px 16px rgba(27,79,156,.24);transition:transform .12s,opacity .18s;
            }
            button.go:hover{transform:translateY(-1px)}
            button.go:disabled{opacity:.5;cursor:not-allowed;transform:none;box-shadow:none}
            button.ghost{
              border:1px solid var(--line);background:#fdfcfa;color:var(--muted);border-radius:10px;
              padding:0 14px;font-size:13px;cursor:pointer;transition:all .16s;
            }
            button.ghost:hover{border-color:var(--blue-2);color:var(--blue);background:var(--blue-soft)}
            .chips{display:flex;flex-wrap:wrap;gap:8px;margin-top:14px}
            .chips-head{margin-top:18px;font-size:12px;letter-spacing:.4px;color:var(--muted)}
            .chip{
              border:1px solid var(--line);background:#fdfcfa;color:#55617c;border-radius:999px;
              padding:7px 14px;font-size:12.5px;cursor:pointer;transition:all .16s;
            }
            .chip:hover{border-color:var(--blue-2);color:var(--blue);background:var(--blue-soft)}
            .tips{margin-top:12px;font-size:12px;color:var(--muted);line-height:1.7}
            .thread{display:flex;flex-direction:column;gap:16px;margin-top:22px}
            .thread:empty{display:none}
            .me{display:flex;justify-content:flex-end;align-items:flex-start;gap:8px}
            .me .who{
              flex:none;width:26px;height:26px;border-radius:50%;display:grid;place-items:center;
              background:var(--blue);color:#fff;font-size:11px;
            }
            .me .bubble{
              max-width:78%;background:linear-gradient(150deg,var(--blue),var(--blue-2));color:#fff;
              border-radius:14px 14px 4px 14px;padding:10px 14px;font-size:14.5px;line-height:1.7;
              white-space:pre-wrap;word-break:break-word;box-shadow:0 6px 16px rgba(27,79,156,.18);
            }
            .answer{
              background:var(--card);border:1px solid var(--line);border-radius:16px;
              padding:20px;box-shadow:0 10px 30px rgba(22,35,58,.05);
              animation:rise .26s ease both;
            }
            @keyframes rise{from{opacity:0;transform:translateY(6px)}to{opacity:1;transform:none}}
            .badges{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:14px}
            .badge{font-size:12px;padding:4px 10px;border-radius:999px;border:1px solid var(--line);color:var(--muted)}
            .b-fact{color:#1d6b45;border-color:#bfe3d1;background:#eaf7f0}
            .b-warn{color:#8a6414;border-color:#f0dfb4;background:#fdf6e6}
            .b-reject{color:#a33636;border-color:#f0c9c9;background:#fdeeee}
            .text{font-size:15.5px;line-height:1.9;white-space:pre-wrap;word-break:break-word;min-height:24px}
            .text.err{color:#a33636}
            .skeleton{display:none}
            .skeleton span{
              display:block;height:13px;border-radius:7px;margin-bottom:9px;
              background:linear-gradient(90deg,#eee9df 25%,#f7f4ee 37%,#eee9df 63%);
              background-size:400% 100%;animation:shine 1.3s ease infinite;
            }
            .skeleton span:nth-child(1){width:82%}
            .skeleton span:nth-child(2){width:96%}
            .skeleton span:nth-child(3){width:58%}
            @keyframes shine{from{background-position:100% 0}to{background-position:0 0}}
            .cites{margin-top:20px;padding-top:16px;border-top:1px dashed var(--line);display:none}
            .cites-head{display:flex;align-items:baseline;justify-content:space-between;margin-bottom:12px}
            .cites-head h3{margin:0;font-size:13px;letter-spacing:.6px;color:var(--muted);font-weight:600}
            .toggle{
              border:0;background:none;color:var(--blue);font-size:12.5px;cursor:pointer;
              padding:2px 4px;border-radius:6px;
            }
            .toggle:hover{background:var(--blue-soft)}
            .cite{
              display:block;width:100%;text-align:left;font:inherit;cursor:pointer;
              border:1px solid var(--line);border-radius:12px;padding:12px 14px;margin-bottom:9px;
              background:#fdfcfa;transition:border-color .16s,box-shadow .16s;
            }
            .cite:hover{border-color:#c9d7ee;box-shadow:0 4px 14px rgba(27,79,156,.08)}
            .cite-top{display:flex;align-items:center;gap:9px}
            .idx{
              flex:none;width:24px;height:24px;border-radius:7px;display:grid;place-items:center;
              background:var(--blue-soft);color:var(--blue);font-size:11.5px;font-weight:600;
            }
            .cite-title{flex:1;min-width:0;font-size:14px;font-weight:600;color:var(--ink)}
            .src{flex:none;font-size:11.5px;color:var(--muted)}
            .bar{height:4px;border-radius:3px;background:#eee9df;margin:9px 0 8px;overflow:hidden}
            .bar i{display:block;height:100%;border-radius:3px;background:linear-gradient(90deg,var(--blue),var(--blue-2))}
            .snippet{margin:0;font-size:12.8px;line-height:1.7;color:#5d6884}
            .fb{display:none;align-items:center;gap:8px;flex-wrap:wrap;margin-top:16px;padding-top:14px;border-top:1px dashed var(--line)}
            .fb button{
              border:1px solid var(--line);background:#fdfcfa;color:var(--muted);border-radius:999px;
              padding:6px 14px;font-size:12.5px;cursor:pointer;box-shadow:none;
            }
            .fb button:hover{border-color:var(--blue-2);color:var(--blue);background:var(--blue-soft)}
            .fb span{font-size:12px;color:var(--muted)}
            .follow{margin-top:18px;display:none}
            .follow-head{font-size:12px;letter-spacing:.4px;color:var(--muted);margin-bottom:8px}
            .clarify{margin-top:16px;padding:14px;border:1px dashed #c9d7ee;border-radius:12px;background:#f7faff;display:none}
            .clarify .follow-head{margin-bottom:10px;color:#4a5c80}
            .clarify .chip{background:#fff}
            .foot{margin-top:26px;color:var(--muted);font-size:12px;line-height:1.9}
            .foot a{color:var(--muted);text-decoration:none;border-bottom:1px solid var(--line)}
            .foot a:hover{color:var(--blue);border-color:var(--blue)}
            code{background:#efeade;border-radius:5px;padding:1px 5px;font-size:11.5px}
            @media(max-width:640px){
              .wrap{padding:26px 14px 46px}
              h1{font-size:20px}
              .row{flex-wrap:wrap}
              button.go{width:100%;padding:12px}
              button.ghost{order:2;padding:10px 14px}
              .text{font-size:15px}
              .me .bubble{max-width:86%}
            }
            </style>
            </head>
            <body>
            <div class="wrap">
              <div class="brand">
                <div class="mark">矿</div>
                <div>
                  <h1>校园墙 AI 智能问答</h1>
                  <p class="sub">中国矿业大学 · 南湖校区 · 基于校园墙公开内容检索并标注出处</p>
                </div>
              </div>
              <div class="rule"></div>
              <div class="thread" id="thread"></div>
              <div class="panel" id="composer">
                <div class="row">
                  <input id="q" placeholder="例如：图书馆几点开门？" autocomplete="off">
                  <button id="newchat" class="ghost" title="清空当前对话并开启新会话">新对话</button>
                  <button id="send" class="go">提问</button>
                </div>
                <div class="chips" id="chips"></div>
                <div class="chips-head" id="chipsHead" style="display:none">校园热门提问 · 实时更新</div>
                <div class="tips">支持多轮追问：先问「图书馆几点开门？」，再问「那周末呢？」，系统会结合上一轮自动补全指代。</div>
              </div>
              <div class="foot">
                接口：<a href="/api/health" target="_blank">/api/health</a> ·
                <a href="/api/qa/hot" target="_blank">/api/qa/hot</a> ·
                <a href="/admin">违禁词管理</a> ·
                管理端接口需带 <code>X-Admin-Key</code> 请求头
              </div>
            </div>
            <script>
            var PRESETS = ['图书馆几点开门？', '校园卡丢了怎么补办？', '一分钱早餐在哪领？', '宿舍几点断网？'];
            var COLLAPSED = 2;
            // 同一页面内复用会话标识，支撑多轮指代（最近 6 轮 / 30 分钟）；「新对话」可重置
            var SESSION = newSession();
            var busy = false;
            var input = document.getElementById('q');
            var btn = document.getElementById('send');
            var thread = document.getElementById('thread');

            function newSession() {
              return 'web-' + Date.now().toString(36) + '-' + Math.floor(Math.random() * 1000);
            }

            function addChip(text, count) {
              var el = document.createElement('span');
              el.className = 'chip';
              el.textContent = text;
              if (count) { el.title = '累计提问 ' + count + ' 次'; }
              el.onclick = function () { input.value = text; ask(); };
              document.getElementById('chips').appendChild(el);
            }

            PRESETS.forEach(function (p) { addChip(p); });

            function loadHotRanking() {
              fetch('/api/qa/hot/ranking').then(function (resp) {
                return resp.json();
              }).then(function (json) {
                var items = (json && json.data) || [];
                if (!items.length) { return; }
                var box = document.getElementById('chips');
                box.innerHTML = '';
                items.slice(0, 6).forEach(function (item) { addChip(item.question, item.count); });
                document.getElementById('chipsHead').style.display = 'block';
              }).catch(function () {});
            }

            loadHotRanking();
            btn.onclick = ask;
            document.getElementById('newchat').onclick = function () {
              SESSION = newSession();
              thread.innerHTML = '';
              input.value = '';
              input.focus();
            };
            input.addEventListener('keydown', function (e) {
              if (e.key === 'Enter') { ask(); }
            });

            function hostOf(url) {
              try { return new URL(url).hostname.replace(/^www\\./, ''); } catch (e) { return '来源'; }
            }

            function scrollBottom() {
              window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' });
            }

            // ---- 多轮对话：每轮追加一条提问气泡 + 一张回答卡片 ----
            function appendQuestion(text) {
              var me = document.createElement('div');
              me.className = 'me';
              var who = document.createElement('span');
              who.className = 'who';
              who.textContent = '我';
              var bubble = document.createElement('div');
              bubble.className = 'bubble';
              bubble.textContent = text;
              me.appendChild(who);
              me.appendChild(bubble);
              thread.appendChild(me);
            }

            function appendAnswer() {
              var root = document.createElement('div');
              root.className = 'answer';
              var badges = document.createElement('div');
              badges.className = 'badges';
              var skel = document.createElement('div');
              skel.className = 'skeleton';
              for (var i = 0; i < 3; i++) { skel.appendChild(document.createElement('span')); }
              var text = document.createElement('div');
              text.className = 'text';
              var clarify = document.createElement('div');
              clarify.className = 'clarify';
              var fb = document.createElement('div');
              fb.className = 'fb';
              var cites = document.createElement('div');
              cites.className = 'cites';
              var follow = document.createElement('div');
              follow.className = 'follow';
              root.appendChild(badges);
              root.appendChild(skel);
              root.appendChild(text);
              root.appendChild(clarify);
              root.appendChild(fb);
              root.appendChild(cites);
              root.appendChild(follow);
              thread.appendChild(root);
              return { root: root, badges: badges, skel: skel, text: text, clarify: clarify,
                       fb: fb, cites: cites, follow: follow, citesList: [], expanded: false };
            }

            function ask() {
              var text = input.value.trim();
              if (!text || busy) { return; }
              busy = true;
              btn.disabled = true;
              input.value = '';
              appendQuestion(text);
              var card = appendAnswer();
              card.skel.style.display = 'block';
              scrollBottom();
              var got = false;
              var url = '/api/qa/stream?sessionId=' + encodeURIComponent(SESSION)
                      + '&userId=web-user&questionText=' + encodeURIComponent(text);
              var es = new EventSource(url);
              es.addEventListener('token', function (e) {
                if (e.data === undefined || e.data === null) { return; }
                if (!got) { got = true; card.skel.style.display = 'none'; }
                card.text.textContent += e.data;
                scrollBottom();
              });
              es.addEventListener('done', function (e) {
                es.close();
                finish();
                try { render(card, JSON.parse(e.data)); } catch (err) { /* 保留流式文本 */ }
              });
              es.onerror = function () {
                es.close();
                finish();
                if (!got) {
                  card.skel.style.display = 'none';
                  card.text.className = 'text err';
                  card.text.textContent = '请求失败，请稍后重试。';
                }
              };
              function finish() {
                busy = false;
                btn.disabled = false;
                card.skel.style.display = 'none';
                scrollBottom();
              }
            }

            function addBadge(box, cls, label) {
              var b = document.createElement('span');
              b.className = 'badge ' + cls;
              b.textContent = label;
              box.appendChild(b);
            }

            function render(card, data) {
              if (!data) { return; }
              var intent = data.intentType || 'OTHER';
              addBadge(card.badges, intent === 'FACT' ? 'b-fact' : 'b-other', '意图 ' + intent);
              if (data.auditStatus === 'REJECT') {
                addBadge(card.badges, 'b-reject', '已拦截');
              } else if (data.auditStatus === 'REVIEW') {
                addBadge(card.badges, 'b-warn', '转人工复核');
              } else if (data.answerType === 'CLARIFY') {
                addBadge(card.badges, 'b-warn', '需要澄清');
              } else if (data.isFallback) {
                addBadge(card.badges, 'b-warn', '兜底回答');
              }
              if (data.latencyMs !== null && data.latencyMs !== undefined) {
                addBadge(card.badges, 'b-other', data.latencyMs + ' ms');
              }
              if (data.answerText) { card.text.textContent = data.answerText; }
              paintCites(card, data.citationList || []);
              paintClarify(card, data.clarify);
              paintFollow(card, data.followUps || []);
              paintFeedback(card, data);
              scrollBottom();
            }

            // ---- C2 澄清追问：点击候选即以该问法重新提问（不消耗回答次数） ----
            function paintClarify(card, clarify) {
              var el = card.clarify;
              el.innerHTML = '';
              if (!clarify || !clarify.options || !clarify.options.length) { el.style.display = 'none'; return; }
              el.style.display = 'block';
              var head = document.createElement('div');
              head.className = 'follow-head';
              head.textContent = clarify.question || '你想问的是下面哪个问题？';
              el.appendChild(head);
              var wrap = document.createElement('div');
              wrap.className = 'chips';
              clarify.options.forEach(function (opt) {
                var chip = document.createElement('span');
                chip.className = 'chip';
                chip.textContent = opt.label || opt.value;
                chip.onclick = function () { input.value = opt.value || opt.label; ask(); };
                wrap.appendChild(chip);
              });
              el.appendChild(wrap);
            }

            // ---- C3 推荐追问：仅审核通过且非兜底的回答会带回 followUps ----
            function paintFollow(card, items) {
              var el = card.follow;
              el.innerHTML = '';
              if (!items.length) { el.style.display = 'none'; return; }
              el.style.display = 'block';
              var head = document.createElement('div');
              head.className = 'follow-head';
              head.textContent = '猜你想问';
              el.appendChild(head);
              var wrap = document.createElement('div');
              wrap.className = 'chips';
              items.forEach(function (text) {
                var chip = document.createElement('span');
                chip.className = 'chip';
                chip.textContent = text;
                chip.onclick = function () { input.value = text; logFollow(text); ask(); };
                wrap.appendChild(chip);
              });
              el.appendChild(wrap);
            }

            function logFollow(text) {
              try {
                fetch('/api/qa/followup', {
                  method: 'POST',
                  headers: { 'Content-Type': 'application/json' },
                  body: JSON.stringify({ question: text, userId: 'web-user' })
                });
              } catch (e) { /* 埋点失败不影响提问 */ }
            }

            // ---- B5 负反馈入口：点踩后进入运营负反馈列表 ----
            function paintFeedback(card, data) {
              var el = card.fb;
              el.innerHTML = '';
              if (!data.msgId || data.auditStatus === 'REJECT') { el.style.display = 'none'; return; }
              card.msgId = data.msgId;
              el.style.display = 'flex';
              var label = document.createElement('span');
              label.textContent = '这个回答有帮助吗？';
              el.appendChild(label);
              el.appendChild(feedbackBtn(card, '有用', 'LIKE', 1));
              el.appendChild(feedbackBtn(card, '没用', 'DISLIKE', -1));
            }

            function feedbackBtn(card, text, type, rating) {
              var b = document.createElement('button');
              b.textContent = text;
              b.onclick = function () { sendFeedback(card, type, rating); };
              return b;
            }

            function sendFeedback(card, type, rating) {
              if (!card.msgId) { return; }
              fetch('/api/feedback', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ msgId: card.msgId, type: type, rating: rating, comment: '' })
              }).then(function () {
                var el = card.fb;
                el.innerHTML = '';
                var done = document.createElement('span');
                done.textContent = type === 'LIKE' ? '感谢反馈' : '已记录，我们会尽快补充这类知识';
                el.appendChild(done);
              }).catch(function () {});
            }

            function paintCites(card, list) {
              card.citesList = list;
              card.cites.innerHTML = '';
              if (!list.length) { card.cites.style.display = 'none'; return; }
              card.cites.style.display = 'block';
              var head = document.createElement('div');
              head.className = 'cites-head';
              var h = document.createElement('h3');
              h.textContent = '引用出处（' + list.length + ' 条）';
              head.appendChild(h);
              if (list.length > COLLAPSED) {
                var tg = document.createElement('button');
                tg.className = 'toggle';
                tg.textContent = card.expanded ? '收起' : '展开全部 ' + list.length + ' 条';
                tg.onclick = function () { card.expanded = !card.expanded; paintCites(card, card.citesList); };
                head.appendChild(tg);
              }
              card.cites.appendChild(head);
              var limit = card.expanded ? list.length : Math.min(COLLAPSED, list.length);
              for (var i = 0; i < limit; i++) {
                card.cites.appendChild(citeCard(list[i], i));
              }
            }

            function citeCard(c, i) {
              var el = document.createElement('div');
              el.className = 'cite';
              var top = document.createElement('div');
              top.className = 'cite-top';
              var idx = document.createElement('span');
              idx.className = 'idx';
              idx.textContent = (i + 1 < 10 ? '0' : '') + (i + 1);
              top.appendChild(idx);
              var t = document.createElement('span');
              t.className = 'cite-title';
              t.textContent = c.title || c.postId || c.docId || '未命名条目';
              top.appendChild(t);
              var s = document.createElement('span');
              s.className = 'src';
              s.textContent = hostOf(c.postUrl);
              top.appendChild(s);
              el.appendChild(top);
              if (c.score !== null && c.score !== undefined) {
                var bar = document.createElement('div');
                bar.className = 'bar';
                var fill = document.createElement('i');
                var pct = Math.max(6, Math.min(100, Math.round(Number(c.score) * 100)));
                fill.style.width = pct + '%';
                bar.appendChild(fill);
                el.appendChild(bar);
              }
              if (c.snippet) {
                var p = document.createElement('p');
                p.className = 'snippet';
                p.textContent = c.snippet.length > 88 ? c.snippet.slice(0, 88) + '…' : c.snippet;
                el.appendChild(p);
              }
              el.onclick = function () { if (c.postUrl) { window.open(c.postUrl, '_blank'); } };
              return el;
            }
            </script>
            </body>
            </html>
            """;
}
