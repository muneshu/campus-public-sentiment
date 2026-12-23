package com.campuswall.qa.api.http;

/**
 * 内置单页控制台（矿大品牌风）。
 * <p>零外部依赖：全部样式与脚本内联，不引用任何 CDN、外部字体或图标库，
 * 保证离线环境与内网部署可直接打开。</p>
 * <p>交互：提问走 SSE 流式接口 {@code /api/qa/stream}，答案逐字呈现；
 * 回答结束后按 {@code done} 帧回填意图徽标与引用卡片（标题、来源站点、相似度）。</p>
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
            .chips{display:flex;flex-wrap:wrap;gap:8px;margin-top:14px}
            .chip{
              border:1px solid var(--line);background:#fdfcfa;color:#55617c;border-radius:999px;
              padding:7px 14px;font-size:12.5px;cursor:pointer;transition:all .16s;
            }
            .chip:hover{border-color:var(--blue-2);color:var(--blue);background:var(--blue-soft)}
            .answer{
              margin-top:20px;background:var(--card);border:1px solid var(--line);border-radius:16px;
              padding:20px;display:none;box-shadow:0 10px 30px rgba(22,35,58,.05);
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
            .caret{
              display:inline-block;width:7px;height:17px;margin-left:2px;vertical-align:-3px;
              background:var(--blue-2);animation:blink .9s steps(1) infinite;
            }
            @keyframes blink{50%{opacity:0}}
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
            .foot{margin-top:26px;color:var(--muted);font-size:12px;line-height:1.9}
            .foot a{color:var(--muted);text-decoration:none;border-bottom:1px solid var(--line)}
            .foot a:hover{color:var(--blue);border-color:var(--blue)}
            code{background:#efeade;border-radius:5px;padding:1px 5px;font-size:11.5px}
            @media(max-width:640px){
              .wrap{padding:26px 14px 46px}
              h1{font-size:20px}
              .row{flex-wrap:wrap}
              button.go{width:100%;padding:12px}
              .text{font-size:15px}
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
              <div class="panel">
                <div class="row">
                  <input id="q" placeholder="例如：图书馆几点开门？" autocomplete="off">
                  <button id="send" class="go">提问</button>
                </div>
                <div class="chips" id="chips"></div>
              </div>
              <div class="answer" id="answer">
                <div class="badges" id="badges"></div>
                <div class="skeleton" id="skeleton"><span></span><span></span><span></span></div>
                <div class="text" id="text"></div>
                <div class="cites" id="cites"></div>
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
            var seq = 0;
            var busy = false;
            var expanded = false;
            var lastCites = [];
            var input = document.getElementById('q');
            var btn = document.getElementById('send');
            var box = document.getElementById('answer');
            var textEl = document.getElementById('text');
            var skel = document.getElementById('skeleton');
            var citeBox = document.getElementById('cites');
            var badgeBox = document.getElementById('badges');

            PRESETS.forEach(function (p) {
              var el = document.createElement('span');
              el.className = 'chip';
              el.textContent = p;
              el.onclick = function () { input.value = p; ask(); };
              document.getElementById('chips').appendChild(el);
            });
            btn.onclick = ask;
            input.addEventListener('keydown', function (e) {
              if (e.key === 'Enter') { ask(); }
            });

            function hostOf(url) {
              try { return new URL(url).hostname.replace(/^www\\./, ''); } catch (e) { return '来源'; }
            }

            function ask() {
              var text = input.value.trim();
              if (!text || busy) { return; }
              busy = true;
              btn.disabled = true;
              expanded = false;
              lastCites = [];
              box.style.display = 'block';
              badgeBox.innerHTML = '';
              citeBox.style.display = 'none';
              citeBox.innerHTML = '';
              textEl.className = 'text';
              textEl.textContent = '';
              skel.style.display = 'block';
              var got = false;
              var url = '/api/qa/stream?sessionId=' + encodeURIComponent('web-' + seq)
                      + '&userId=web-user&questionText=' + encodeURIComponent(text);
              seq = seq + 1;
              var es = new EventSource(url);
              es.addEventListener('token', function (e) {
                if (e.data === undefined || e.data === null) { return; }
                if (!got) { got = true; skel.style.display = 'none'; }
                textEl.textContent += e.data;
              });
              es.addEventListener('done', function (e) {
                es.close();
                finish();
                try { render(JSON.parse(e.data)); } catch (err) { /* 保留流式文本 */ }
              });
              es.onerror = function () {
                es.close();
                finish();
                if (!got) {
                  skel.style.display = 'none';
                  textEl.className = 'text err';
                  textEl.textContent = '请求失败，请稍后重试。';
                }
              };
              function finish() {
                busy = false;
                btn.disabled = false;
                skel.style.display = 'none';
              }
            }

            function addBadge(cls, label) {
              var b = document.createElement('span');
              b.className = 'badge ' + cls;
              b.textContent = label;
              badgeBox.appendChild(b);
            }

            function render(data) {
              if (!data) { return; }
              var intent = data.intentType || 'OTHER';
              addBadge(intent === 'FACT' ? 'b-fact' : 'b-other', '意图 ' + intent);
              if (data.auditStatus === 'REJECT') {
                addBadge('b-reject', '已拦截');
              } else if (data.auditStatus === 'REVIEW') {
                addBadge('b-warn', '转人工复核');
              } else if (data.isFallback) {
                addBadge('b-warn', '兜底回答');
              }
              if (data.latencyMs !== null && data.latencyMs !== undefined) {
                addBadge('b-other', data.latencyMs + ' ms');
              }
              if (data.answerText) { textEl.textContent = data.answerText; }
              lastCites = data.citationList || [];
              paintCites();
            }

            function paintCites() {
              citeBox.innerHTML = '';
              if (lastCites.length === 0) { citeBox.style.display = 'none'; return; }
              citeBox.style.display = 'block';
              var head = document.createElement('div');
              head.className = 'cites-head';
              var h = document.createElement('h3');
              h.textContent = '引用出处（' + lastCites.length + ' 条）';
              head.appendChild(h);
              if (lastCites.length > COLLAPSED) {
                var tg = document.createElement('button');
                tg.className = 'toggle';
                tg.textContent = expanded ? '收起' : '展开全部 ' + lastCites.length + ' 条';
                tg.onclick = function () { expanded = !expanded; paintCites(); };
                head.appendChild(tg);
              }
              citeBox.appendChild(head);
              var limit = expanded ? lastCites.length : Math.min(COLLAPSED, lastCites.length);
              for (var i = 0; i < limit; i++) {
                citeBox.appendChild(citeCard(lastCites[i], i));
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
