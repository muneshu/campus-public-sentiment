package com.campuswall.qa.api.http;

/**
 * 管理后台页面（运营后台，矿大品牌风）。
 * <p>零外部依赖：样式与脚本全部内联，不引用任何 CDN，内网可离线打开。</p>
 * <p>左侧五项菜单：知识库管理（FAQ / 文档与校历）、问答配置（含敏感词库）、数据统计（含热榜）、
 * 日志记录（合规留痕）、内容审核（人工复核与修正入库），全部页面均已接入真实接口。
 * 日志与复核记录仅支持页面查看，不提供导出。</p>
 * <p>所有写操作均携带 X-Admin-Key 调用 {@code /api/admin/*}，保存后立即生效，无需重启。</p>
 */
final class AdminPage {

    private AdminPage() {
    }

    /** 页面头部与内联样式。 */
    private static final String PAGE_HEAD = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>管理后台 · 校园墙 AI 智能问答</title>
            <style>
            :root{
              --blue:#1b4f9c;--blue-2:#2c6bd1;--blue-soft:#e8effa;
              --paper:#f6f4ef;--card:#fff;--ink:#16233a;--muted:#6e7891;
              --line:#e4dfd4;--gold:#b08a3e;--red:#a33636;--green:#1d6b45;
            }
            *{box-sizing:border-box}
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
            .wrap{position:relative;z-index:1;max-width:1180px;margin:0 auto;padding:32px 22px 64px}
            .top{display:flex;align-items:center;gap:14px;flex-wrap:wrap}
            .mark{
              width:44px;height:44px;flex:none;border-radius:50%;display:grid;place-items:center;
              background:linear-gradient(150deg,var(--blue),#123a75);color:#fff;
              font-family:"Songti SC","STSong",serif;font-size:21px;
              box-shadow:0 6px 16px rgba(27,79,156,.28);
            }
            h1{margin:0;font-size:22px;font-weight:600;font-family:"Songti SC","STSong",serif}
            .sub{margin:3px 0 0;color:var(--muted);font-size:12.5px}
            .spacer{flex:1}
            .back{
              color:var(--blue);text-decoration:none;font-size:13px;border:1px solid var(--line);
              background:#fff;padding:8px 14px;border-radius:10px;
            }
            .back:hover{border-color:var(--blue-2);background:var(--blue-soft)}
            .rule{height:3px;width:56px;background:var(--gold);border-radius:2px;margin:16px 0 18px}
            .panel{
              background:var(--card);border:1px solid var(--line);border-radius:16px;
              padding:18px;margin-bottom:16px;box-shadow:0 10px 30px rgba(22,35,58,.05);
            }
            .layout{display:grid;grid-template-columns:196px 1fr;gap:16px;align-items:start}
            .side{
              background:var(--card);border:1px solid var(--line);border-radius:16px;
              padding:10px;position:sticky;top:16px;box-shadow:0 10px 30px rgba(22,35,58,.05);
            }
            .nav{
              display:block;width:100%;text-align:left;background:transparent;color:var(--ink);
              box-shadow:none;padding:11px 13px;border-radius:10px;font-size:13.5px;margin-bottom:4px;
            }
            .nav:hover{background:var(--blue-soft);transform:none}
            .nav.active{
              background:linear-gradient(150deg,var(--blue),var(--blue-2));color:#fff;
              box-shadow:0 6px 16px rgba(27,79,156,.22);
            }
            .nav small{display:block;font-size:11px;opacity:.72;margin-top:3px;font-weight:400}
            .keybar{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
            .keybar label{font-size:13px;color:var(--muted)}
            input,select,textarea{
              border:1px solid var(--line);border-radius:10px;padding:10px 12px;font-size:14px;
              color:var(--ink);background:#fdfcfa;outline:none;font-family:inherit;
              transition:border-color .18s,box-shadow .18s;
            }
            input:focus,select:focus,textarea:focus{border-color:var(--blue-2);box-shadow:0 0 0 3px rgba(44,107,209,.13)}
            button{
              border:0;border-radius:10px;padding:10px 16px;font-size:13.5px;cursor:pointer;
              background:linear-gradient(150deg,var(--blue),var(--blue-2));color:#fff;
              box-shadow:0 6px 16px rgba(27,79,156,.22);transition:transform .12s,opacity .18s;
            }
            button:hover{transform:translateY(-1px)}
            button:disabled{opacity:.5;cursor:not-allowed;transform:none;box-shadow:none}
            button.ghost{background:#fff;color:var(--blue);border:1px solid var(--line);box-shadow:none}
            button.ghost:hover{background:var(--blue-soft);border-color:var(--blue-2)}
            button.danger{background:#fff;color:var(--red);border:1px solid #f0c9c9;box-shadow:none}
            button.danger:hover{background:#fdeeee}
            .state{font-size:12.5px;color:var(--muted)}
            .state.ok{color:var(--green)}
            .state.bad{color:var(--red)}
            .stats{display:grid;grid-template-columns:repeat(4,1fr);gap:12px;margin-bottom:16px}
            .stat{background:#fdfcfa;border:1px solid var(--line);border-radius:14px;padding:13px 15px}
            .stat .n{font-size:23px;font-weight:600;letter-spacing:.5px}
            .stat .k{font-size:12px;color:var(--muted);margin-top:4px}
            .toolbar{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin-bottom:14px}
            .toolbar input{flex:1;min-width:170px}
            .tabs{display:flex;gap:8px;margin-bottom:16px}
            .tab{background:#fff;color:var(--muted);border:1px solid var(--line);box-shadow:none}
            .tab.active{background:var(--blue-soft);color:var(--blue);border-color:var(--blue-2);transform:none}
            table{width:100%;border-collapse:collapse;font-size:13.5px}
            th{
              text-align:left;font-weight:600;color:var(--muted);font-size:12px;letter-spacing:.4px;
              padding:10px 10px;border-bottom:1px solid var(--line);
            }
            td{padding:11px 10px;border-bottom:1px solid #f1ece1;vertical-align:middle}
            tr:last-child td{border-bottom:0}
            .word{font-weight:600}
            .dim{color:var(--muted);font-size:12px;margin-top:3px;line-height:1.6}
            .tag{
              display:inline-block;font-size:11.5px;padding:3px 9px;border-radius:999px;
              border:1px solid var(--line);color:var(--muted);background:#fdfcfa;
            }
            .tag.block{color:var(--red);border-color:#f0c9c9;background:#fdeeee}
            .tag.review{color:#8a6414;border-color:#f0dfb4;background:#fdf6e6}
            .tag.on{color:var(--green);border-color:#bfe3d1;background:#eaf7f0}
            .tag.off{color:var(--muted);background:#f2efe8}
            .ops{display:flex;gap:8px;flex-wrap:wrap}
            .ops button{padding:6px 11px;font-size:12.5px}
            .empty{padding:34px 10px;text-align:center;color:var(--muted);font-size:13px}
            .editor{display:none}
            .editor.show{display:block}
            .editor h2,.panel h2{margin:0 0 14px;font-size:14px;letter-spacing:.4px}
            .grid{display:grid;grid-template-columns:repeat(2,1fr);gap:12px}
            .field{display:flex;flex-direction:column;gap:6px}
            .field span{font-size:12px;color:var(--muted)}
            .field.full{grid-column:1/-1}
            .editor-ops{display:flex;gap:10px;margin-top:16px}
            .hint{font-size:12px;color:var(--muted);margin:0 0 12px;line-height:1.8}
            .probe textarea{width:100%;min-height:74px;resize:vertical}
            .probe-res{margin-top:12px;font-size:13px;line-height:1.9;color:#55617c;display:none}
            .probe-res.show{display:block}
            .probe-res b{color:var(--red)}
            .ph{text-align:center;padding:44px 12px 40px;color:var(--muted);font-size:13px}
            .ph .big{font-size:15px;color:var(--ink);margin-bottom:10px}
            .ph ul{display:inline-block;text-align:left;margin:12px 0 0;padding-left:18px;line-height:2}
            #toast{
              position:fixed;left:50%;bottom:28px;transform:translateX(-50%) translateY(10px);
              background:var(--ink);color:#fff;font-size:13px;padding:10px 18px;border-radius:10px;
              opacity:0;pointer-events:none;transition:all .22s;z-index:9;
            }
            #toast.show{opacity:1;transform:translateX(-50%)}
            @media(max-width:900px){
              .wrap{padding:24px 14px 48px}
              .layout{grid-template-columns:1fr}
              .side{position:static;display:flex;gap:6px;overflow:auto;padding:8px}
              .nav{white-space:nowrap;margin-bottom:0}
              .nav small{display:none}
              .stats{grid-template-columns:repeat(2,1fr)}
              .grid{grid-template-columns:1fr}
              .hide-sm{display:none}
            }
            </style>
            """;

    /** 页面主体：菜单与五大模块页面。 */
    private static final String PAGE_BODY = """
            </head>
            <body>
            <div class="wrap">
              <div class="top">
                <div class="mark">矿</div>
                <div>
                  <h1>校园墙 AI 智能问答 · 管理后台</h1>
                  <p class="sub">知识库管理 · 问答配置 · 数据统计 · 日志记录 · 内容审核</p>
                </div>
                <div class="spacer"></div>
                <a class="back" href="/">返回问答</a>
              </div>
              <div class="rule"></div>

              <div class="panel keybar">
                <label for="key">管理员密钥</label>
                <input id="key" type="password" placeholder="X-Admin-Key" autocomplete="off">
                <button id="connect">连接</button>
                <span class="state" id="keyState">未连接</span>
                <div class="spacer"></div>
                <span class="state">保存后立即生效，无需重启</span>
              </div>

              <div class="layout">
                <aside class="side">
                  <button class="nav active" data-page="kb">知识库管理<small>FAQ · 文档与校历</small></button>
                  <button class="nav" data-page="config">问答配置<small>话术 · 模型 · 敏感词</small></button>
                  <button class="nav" data-page="stats">数据统计<small>提问量 · 高频问题</small></button>
                  <button class="nav" data-page="logs">日志记录<small>提问与回答留痕</small></button>
                  <button class="nav" data-page="review">内容审核<small>人工复核与纠错</small></button>
                  <button class="nav" data-page="gaps">知识缺口<small>缺口看板 · 负反馈</small></button>
                  <button class="nav" data-page="sources">抓取来源<small>官网定时抓取</small></button>
                </aside>

                <div class="main">
                  <!-- ============ 知识库管理 ============ -->
                  <section class="page" id="page-kb">
                    <div class="tabs">
                      <button class="tab active" id="tab-faq">FAQ 问答对</button>
                      <button class="tab" id="tab-doc">文档与校历</button>
                    </div>

                    <div id="kb-faq">
                      <div class="stats">
                        <div class="stat"><div class="n" id="f-total">0</div><div class="k">问答对总数</div></div>
                        <div class="stat"><div class="n" id="f-active">0</div><div class="k">生效中</div></div>
                        <div class="stat"><div class="n" id="f-pending">0</div><div class="k">待生效</div></div>
                        <div class="stat"><div class="n" id="f-off">0</div><div class="k">已停用</div></div>
                      </div>
                      <div class="panel">
                        <div class="toolbar">
                          <input id="faq-kw" placeholder="搜索问法或答案" autocomplete="off">
                          <select id="faq-cat">
                            <option value="">全部分类</option>
                            <option>教务</option><option>后勤</option><option>图书馆</option>
                            <option>奖助</option><option>校园墙规则</option><option>其他</option>
                          </select>
                          <select id="faq-status">
                            <option value="">全部状态</option>
                            <option value="active">生效中</option>
                            <option value="pending">待生效</option>
                            <option value="off">已停用</option>
                          </select>
                          <button class="ghost" id="faq-refresh">刷新</button>
                          <button id="faq-add">新增问答对</button>
                        </div>
                        <table>
                          <thead>
                            <tr>
                              <th style="width:46%">问法（; 分隔别名）</th>
                              <th style="width:14%">分类</th>
                              <th style="width:14%">生效时间</th>
                              <th style="width:12%">状态</th>
                              <th style="width:14%">操作</th>
                            </tr>
                          </thead>
                          <tbody id="faq-rows"></tbody>
                        </table>
                        <div class="empty" id="faq-empty">暂无问答对，点击「新增问答对」开始维护。</div>
                      </div>

                      <div class="panel editor" id="faq-editor">
                        <h2 id="faq-editor-title">新增问答对</h2>
                        <div class="grid">
                          <div class="field full">
                            <span>标准问法（多个别名用 ; 分隔，匹配时忽略空白与标点）</span>
                            <input id="q-question" maxlength="120" placeholder="例如：图书馆几点开门？;图书馆开放时间" autocomplete="off">
                          </div>
                          <div class="field full">
                            <span>标准答案（命中后直接返回，不经过大模型生成）</span>
                            <textarea id="q-answer" rows="5" placeholder="例如：图书馆（南湖馆）阅览室开放时间为周一至周五 8:00-22:00……"></textarea>
                          </div>
                          <div class="field">
                            <span>分类</span>
                            <select id="q-cat">
                              <option>教务</option><option>后勤</option><option>图书馆</option>
                              <option>奖助</option><option>校园墙规则</option><option>其他</option>
                            </select>
                          </div>
                          <div class="field">
                            <span>生效时间（留空立即生效）</span>
                            <input id="q-date" type="date">
                          </div>
                          <div class="field">
                            <span>启用状态（停用即下架，不再参与命中）</span>
                            <select id="q-on"><option value="true">启用</option><option value="false">停用</option></select>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="faq-submit">保存并生效</button>
                          <button class="ghost" id="faq-cancel">取消</button>
                        </div>
                      </div>
                    </div>

                    <div id="kb-doc" hidden>
                      <div class="stats">
                        <div class="stat"><div class="n" id="d-total">0</div><div class="k">文档总数</div></div>
                        <div class="stat"><div class="n" id="d-indexed">0</div><div class="k">已入索引</div></div>
                        <div class="stat"><div class="n" id="d-off">0</div><div class="k">未入库 / 停用</div></div>
                        <div class="stat"><div class="n" id="d-chunks">0</div><div class="k">文档切片</div></div>
                      </div>
                      <div class="panel">
                        <p class="hint">
                          学生手册 / 通知 DOCX / 制度 PDF：点「解析正文」可自动提取文本并回填到正文（docx 内置解析，pdf 需服务器安装 pdftotext）；
                          解析结果不入库，请校对后保存。txt / md / csv：上传文档时自动读取正文。出新通知时新增一份新文档，旧通知停用或删除即可下架。
                        </p>
                        <div class="toolbar">
                          <input id="doc-kw" placeholder="搜索标题或文件名" autocomplete="off">
                          <select id="doc-cat">
                            <option value="">全部分类</option>
                            <option>教务</option><option>后勤</option><option>图书馆</option>
                            <option>奖助</option><option>校园墙规则</option><option>其他</option>
                          </select>
                          <select id="doc-status">
                            <option value="">全部状态</option>
                            <option value="active">已入索引</option>
                            <option value="pending">待生效</option>
                            <option value="off">未入库 / 停用</option>
                          </select>
                          <button class="ghost" id="doc-refresh">刷新</button>
                          <input id="doc-file-picker" type="file" style="display:none"
                                 accept=".pdf,.doc,.docx,.txt,.md,.csv">
                          <button class="ghost" id="doc-upload">上传文档</button>
                          <input id="doc-parse-picker" type="file" style="display:none"
                                 accept=".docx,.pdf">
                          <button class="ghost" id="doc-parse">解析正文</button>
                          <button id="doc-add">手动录入</button>
                        </div>
                        <table>
                          <thead>
                            <tr>
                              <th style="width:38%">标题</th>
                              <th style="width:13%">分类</th>
                              <th style="width:13%">录入方式</th>
                              <th style="width:12%">生效时间</th>
                              <th style="width:12%">状态</th>
                              <th style="width:12%">操作</th>
                            </tr>
                          </thead>
                          <tbody id="doc-rows"></tbody>
                        </table>
                        <div class="empty" id="doc-empty">暂无文档，点击「上传文档」或「手动录入」开始维护。</div>
                      </div>

                      <div class="panel editor" id="doc-editor">
                        <h2 id="doc-editor-title">新增文档</h2>
                        <div class="grid">
                          <div class="field">
                            <span>标题（如：2026 年春季学期校历）</span>
                            <input id="d-title" maxlength="80" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>分类</span>
                            <select id="d-cat">
                              <option>教务</option><option>后勤</option><option>图书馆</option>
                              <option>奖助</option><option>校园墙规则</option><option>其他</option>
                            </select>
                          </div>
                          <div class="field">
                            <span>录入方式</span>
                            <select id="d-type">
                              <option value="manual">手动录入</option>
                              <option value="file">文件登记</option>
                            </select>
                          </div>
                          <div class="field">
                            <span>原始文件名（文件登记时填写）</span>
                            <input id="d-file" maxlength="120" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>生效时间（留空立即生效）</span>
                            <input id="d-date" type="date">
                          </div>
                          <div class="field">
                            <span>启用状态（停用或删除即下架，问答不再命中）</span>
                            <select id="d-on"><option value="true">启用</option><option value="false">停用</option></select>
                          </div>
                          <div class="field full">
                            <span>来源链接（学校官网 / 通知原文，回答引用时作为出处展示，可留空）</span>
                            <input id="d-source" maxlength="300" placeholder="https://www.cumt.edu.cn/..." autocomplete="off">
                          </div>
                          <div class="field full">
                            <span>正文（保存后自动切片入库，约 400 字一片）</span>
                            <textarea id="d-content" rows="9" placeholder="粘贴制度条款、通知正文或校历关键时间点……"></textarea>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="doc-submit">保存并重建索引</button>
                          <button class="ghost" id="doc-cancel">取消</button>
                        </div>
                      </div>
                    </div>
                  </section>

                  <!-- ============ 问答配置 ============ -->
                  <section class="page" id="page-config" hidden>
                    <div class="panel">
                      <h2>模型服务（DeepSeek · OpenAI 兼容）</h2>
                      <div class="grid">
                        <div class="field">
                          <span>服务地址</span>
                          <input id="m-base" placeholder="https://api.deepseek.com" autocomplete="off">
                        </div>
                        <div class="field">
                          <span>模型名</span>
                          <input id="m-model" placeholder="deepseek-chat" autocomplete="off">
                        </div>
                        <div class="field">
                          <span>API Key（留空表示沿用已保存密钥）</span>
                          <input id="m-key" type="password" placeholder="sk-..." autocomplete="off">
                        </div>
                        <div class="field">
                          <span>超时（秒，5~300）</span>
                          <input id="m-timeout" type="number" min="5" max="300">
                        </div>
                        <div class="field">
                          <span>温度（0~2，越低越稳定）</span>
                          <input id="m-temp" type="number" step="0.1" min="0" max="2">
                        </div>
                        <div class="field">
                          <span>当前状态</span>
                          <div class="state" id="m-state">—</div>
                        </div>
                      </div>
                      <div class="editor-ops">
                        <button id="m-save">保存模型配置</button>
                        <button class="ghost" id="m-test">测试连通</button>
                      </div>
                    </div>

                    <div class="panel">
                      <h2>话术与模型</h2>
                      <div class="grid">
                        <div class="field full">
                          <span>拒答话术（知识不足 / 无可靠出处时返回）</span>
                          <textarea id="c-refusal" rows="2"></textarea>
                        </div>
                        <div class="field">
                          <span>拦截话术（命中审核拦截时返回）</span>
                          <textarea id="c-reject" rows="2"></textarea>
                        </div>
                        <div class="field">
                          <span>转人工话术（需人工复核时返回）</span>
                          <textarea id="c-review" rows="2"></textarea>
                        </div>
                        <div class="field">
                          <span>模型开关（关闭后仅输出知识库原文摘要）</span>
                          <select id="c-model"><option value="true">开启</option><option value="false">关闭</option></select>
                        </div>
                        <div class="field">
                          <span>最大上下文（注入 Prompt 的历史条数 1~50）</span>
                          <input id="c-context" type="number" min="1" max="50">
                        </div>
                        <div class="field full">
                          <span>检索策略</span>
                          <select id="c-strategy">
                            <option value="faq-first">faq-first（优先 FAQ 精准命中，再走文档 RAG）</option>
                            <option value="rag-first">rag-first（先检索生成，候选不足回退 FAQ）</option>
                            <option value="faq-only">faq-only（只走 FAQ，未命中直接拒答）</option>
                          </select>
                        </div>
                        <div class="field">
                          <span>知识不足时允许模型通用作答</span>
                          <select id="c-general">
                            <option value="true">开启（回答标注仅供参考）</option>
                            <option value="false">关闭（直接返回拒答话术）</option>
                          </select>
                        </div>
                      </div>
                      <div class="editor-ops">
                        <button id="config-submit">保存配置</button>
                        <button class="ghost" id="config-reload">重新读取</button>
                      </div>
                    </div>

                    <div class="panel">
                      <h2>敏感词库</h2>
                      <div class="stats">
                        <div class="stat"><div class="n" id="s-total">0</div><div class="k">词条总数</div></div>
                        <div class="stat"><div class="n" id="s-block">0</div><div class="k">拦截</div></div>
                        <div class="stat"><div class="n" id="s-review">0</div><div class="k">转人工</div></div>
                        <div class="stat"><div class="n" id="s-off">0</div><div class="k">已停用</div></div>
                      </div>
                      <div class="toolbar">
                        <input id="w-kw" placeholder="搜索词条或分类" autocomplete="off">
                        <select id="w-filter">
                          <option value="">全部处置</option>
                          <option value="block">仅拦截</option>
                          <option value="review">仅转人工</option>
                          <option value="off">仅停用</option>
                        </select>
                        <button class="ghost" id="w-refresh">刷新</button>
                        <button id="w-add">新增词条</button>
                      </div>
                      <table>
                        <thead>
                          <tr>
                            <th style="width:26%">词条</th>
                            <th style="width:18%">分类</th>
                            <th style="width:14%">处置</th>
                            <th style="width:12%" class="hide-sm">级别</th>
                            <th style="width:14%">状态</th>
                            <th style="width:16%">操作</th>
                          </tr>
                        </thead>
                        <tbody id="w-rows"></tbody>
                      </table>
                      <div class="empty" id="w-empty">暂无词条，点击「新增词条」开始维护。</div>

                      <div class="editor" id="w-editor" style="margin-top:16px;border-top:1px solid var(--line);padding-top:16px">
                        <h2 id="w-editor-title">新增词条</h2>
                        <div class="grid">
                          <div class="field">
                            <span>词条内容（包含匹配）</span>
                            <input id="w-word" maxlength="40" placeholder="例如：代刷课" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>分类</span>
                            <input id="w-cat" maxlength="20" placeholder="例如：学术诚信" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>处置动作</span>
                            <select id="w-action"><option value="block">拦截</option><option value="review">转人工</option></select>
                          </div>
                          <div class="field">
                            <span>严重级别</span>
                            <select id="w-sev">
                              <option value="high">high（55 分）</option>
                              <option value="medium">medium（25 分）</option>
                              <option value="low">low（10 分）</option>
                            </select>
                          </div>
                          <div class="field">
                            <span>启用状态</span>
                            <select id="w-on"><option value="true">启用</option><option value="false">停用</option></select>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="w-submit">保存词条</button>
                          <button class="ghost" id="w-cancel">取消</button>
                        </div>
                      </div>

                      <div class="probe" style="margin-top:16px;border-top:1px solid var(--line);padding-top:16px">
                        <h2>命中测试</h2>
                        <textarea id="w-probe" placeholder="粘贴待审文本，实时预览词条命中结果……"></textarea>
                        <div class="editor-ops">
                          <button class="ghost" id="w-test">测试命中</button>
                        </div>
                        <div class="probe-res" id="w-probeRes"></div>
                      </div>
                    </div>
                  </section>

                  <!-- ============ 数据统计 ============ -->
                  <section class="page" id="page-stats" hidden>
                    <div class="panel">
                      <div class="toolbar">
                        <h2 style="margin:0">运营概览</h2>
                        <div class="spacer"></div>
                        <button class="ghost" id="stats-refresh">刷新</button>
                      </div>
                      <div class="stats">
                        <div class="stat"><div class="n" id="s-ask">0</div><div class="k">累计提问量</div></div>
                        <div class="stat"><div class="n" id="s-fallback">0%</div><div class="k">知识不足兜底率</div></div>
                        <div class="stat"><div class="n" id="s-block">0%</div><div class="k">审核拦截率</div></div>
                        <div class="stat"><div class="n" id="s-latency">0</div><div class="k">平均响应时延（ms）</div></div>
                      </div>
                    </div>
                    <div class="panel">
                      <h2>高频问题 Top 10</h2>
                      <table>
                        <thead>
                          <tr><th style="width:64px">排名</th><th>问题</th><th style="width:110px">提问次数</th></tr>
                        </thead>
                        <tbody id="hot-rows"></tbody>
                      </table>
                      <div class="empty" id="hot-empty" style="display:none">暂无提问数据，真实提问后自动聚合</div>
                    </div>
                  </section>

                  <!-- ============ 日志记录 ============ -->
                  <section class="page" id="page-logs" hidden>
                    <div class="panel">
                      <div class="toolbar">
                        <select id="log-cat">
                          <option value="">全部类型</option>
                          <option value="QA">问答留痕</option>
                          <option value="ADMIN">管理操作</option>
                        </select>
                        <input id="log-kw" placeholder="搜索问题、回答或操作对象" autocomplete="off">
                        <button id="log-refresh">刷新</button>
                        <button class="ghost" id="log-prev">上一页</button>
                        <span class="state" id="log-page">第 1 页</span>
                        <button class="ghost" id="log-next">下一页</button>
                        <div class="spacer"></div>
                        <span class="state" id="log-total">共 0 条</span>
                      </div>
                      <table>
                        <thead>
                          <tr>
                            <th style="width:150px">时间</th>
                            <th style="width:86px">类型</th>
                            <th>内容</th>
                            <th style="width:86px">结论</th>
                            <th style="width:76px">时延</th>
                          </tr>
                        </thead>
                        <tbody id="log-rows"></tbody>
                      </table>
                      <div class="empty" id="log-empty" style="display:none">暂无日志，提问或后台操作后自动留痕</div>
                      <p class="hint">合规提示：日志仅支持页面查看，用于纠纷排查；按隐私要求不提供任何下载或分享入口。</p>
                    </div>
                  </section>

                  <!-- ============ 内容审核 ============ -->
                  <section class="page" id="page-review" hidden>
                    <div class="panel">
                      <div class="toolbar">
                        <select id="rv-status">
                          <option value="">全部状态</option>
                          <option value="PENDING">待复核</option>
                          <option value="WRONG">待修正</option>
                          <option value="FIXED">已修正</option>
                          <option value="APPROVED">已通过</option>
                        </select>
                        <input id="rv-kw" placeholder="搜索提问或回答" autocomplete="off">
                        <button id="rv-refresh">刷新</button>
                        <button class="ghost" id="rv-prev">上一页</button>
                        <span class="state" id="rv-page">第 1 页</span>
                        <button class="ghost" id="rv-next">下一页</button>
                        <div class="spacer"></div>
                        <span class="state" id="rv-total">共 0 条</span>
                      </div>
                      <div class="stats">
                        <div class="stat"><div class="n" id="rv-pending">0</div><div class="k">待人工复核</div></div>
                        <div class="stat"><div class="n" id="rv-wrong">0</div><div class="k">待修正知识</div></div>
                      </div>
                      <table>
                        <thead>
                          <tr>
                            <th style="width:150px">时间</th>
                            <th>提问与 AI 回答</th>
                            <th style="width:96px">状态</th>
                            <th style="width:210px">操作</th>
                          </tr>
                        </thead>
                        <tbody id="rv-rows"></tbody>
                      </table>
                      <div class="empty" id="rv-empty" style="display:none">暂无复核记录，审核转人工的回答会自动进入队列</div>
                      <div class="editor" id="rv-editor">
                        <h2>修正标准答案</h2>
                        <p class="hint" id="rv-editor-q"></p>
                        <div class="grid">
                          <div class="field full">
                            <span>标准答案（保存后立即沉淀为 FAQ，问答可直接命中）</span>
                            <textarea id="rv-answer" rows="5" placeholder="填写正确的标准答案……"></textarea>
                          </div>
                          <div class="field">
                            <span>知识分类</span>
                            <select id="rv-cat">
                              <option>其他</option>
                              <option>教务</option>
                              <option>后勤</option>
                              <option>图书馆</option>
                              <option>奖助</option>
                              <option>校园墙规则</option>
                            </select>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="rv-save">保存并沉淀知识</button>
                          <button class="ghost" id="rv-cancel">取消</button>
                        </div>
                      </div>
                      <p class="hint">复核记录仅页面查看，按隐私要求不提供任何下载或分享入口。</p>
                    </div>
                  </section>

                  <!-- ============ 知识缺口 ============ -->
                  <section class="page" id="page-gaps" hidden>
                    <div class="panel">
                      <div class="toolbar">
                        <h2 style="margin:0">知识缺口看板</h2>
                        <select id="gap-days">
                          <option value="7">最近 7 天</option>
                          <option value="30">最近 30 天</option>
                        </select>
                        <button class="ghost" id="gap-refresh">刷新</button>
                        <div class="spacer"></div>
                        <span class="state" id="gap-total">共 0 个缺口</span>
                      </div>
                      <p class="hint">
                        缺口由兜底回答、低置信、转人工复核与用户点踩聚合而来；同一问答只计一次，
                        少于 3 次不展示，仅呈现聚合问法与示例。
                      </p>
                      <table>
                        <thead>
                          <tr>
                            <th>代表问法</th>
                            <th style="width:74px">出现</th>
                            <th style="width:74px">点踩</th>
                            <th style="width:132px">最近出现</th>
                            <th style="width:104px">建议分类</th>
                            <th style="width:108px">操作</th>
                          </tr>
                        </thead>
                        <tbody id="gap-rows"></tbody>
                      </table>
                      <div class="empty" id="gap-empty">暂无知识缺口，出现兜底回答或点踩后自动聚合</div>
                    </div>

                    <div class="panel">
                      <div class="toolbar">
                        <h2 style="margin:0">负反馈处理</h2>
                        <div class="spacer"></div>
                        <button class="ghost" id="ng-refresh">刷新</button>
                        <span class="state" id="ng-total">共 0 条</span>
                      </div>
                      <table>
                        <thead>
                          <tr>
                            <th>提问与 AI 回答</th>
                            <th style="width:150px">用户备注</th>
                            <th style="width:86px">状态</th>
                            <th style="width:170px">操作</th>
                          </tr>
                        </thead>
                        <tbody id="ng-rows"></tbody>
                      </table>
                      <div class="empty" id="ng-empty">暂无负反馈，用户在问答页点「没用」后进入本列表</div>
                      <div class="editor" id="ng-editor">
                        <h2>修正标准答案</h2>
                        <p class="hint" id="ng-editor-q"></p>
                        <div class="grid">
                          <div class="field full">
                            <span>标准答案（保存后立即沉淀为 FAQ，同类问题可直接命中）</span>
                            <textarea id="ng-answer" rows="5" placeholder="填写正确的标准答案……"></textarea>
                          </div>
                          <div class="field">
                            <span>知识分类</span>
                            <select id="ng-cat">
                              <option>其他</option><option>教务</option><option>后勤</option>
                              <option>图书馆</option><option>奖助</option><option>校园墙规则</option>
                            </select>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="ng-save">保存并沉淀知识</button>
                          <button class="ghost" id="ng-cancel">取消</button>
                        </div>
                      </div>
                    </div>
                  </section>

                  <!-- ============ 抓取来源 ============ -->
                  <section class="page" id="page-sources" hidden>
                    <div class="panel">
                      <div class="toolbar">
                        <h2 style="margin:0">官网抓取来源</h2>
                        <button class="ghost" id="src-refresh">刷新</button>
                        <button class="ghost" id="src-crawl-all">立即抓取全部</button>
                        <button id="src-add">新增来源</button>
                        <div class="spacer"></div>
                        <span class="state" id="src-total">共 0 个来源</span>
                      </div>
                      <p class="hint">
                        每日 03:00 自动串行抓取启用来源（间隔 ≥ 2 秒），正文有变化才更新知识文档并重建索引；
                        仅允许 cumt.edu.cn 及其子域，禁止内网地址。连续失败 3 次会在这里标红。
                      </p>
                      <div class="stats">
                        <div class="stat"><div class="n" id="src-enabled">0</div><div class="k">启用中</div></div>
                        <div class="stat"><div class="n" id="src-alert">0</div><div class="k">连续失败</div></div>
                      </div>
                      <table>
                        <thead>
                          <tr>
                            <th>名称与地址</th>
                            <th style="width:96px">分类</th>
                            <th style="width:132px">最近抓取</th>
                            <th style="width:150px">结果</th>
                            <th style="width:190px">操作</th>
                          </tr>
                        </thead>
                        <tbody id="src-rows"></tbody>
                      </table>
                      <div class="empty" id="src-empty">暂无抓取来源，点击「新增来源」开始维护</div>
                      <div class="editor" id="src-editor">
                        <h2 id="src-editor-title">新增抓取来源</h2>
                        <div class="grid">
                          <div class="field">
                            <span>来源名称（同时作为知识文档标题）</span>
                            <input id="s-name" maxlength="80" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>分类</span>
                            <select id="s-cat">
                              <option>其他</option><option>教务</option><option>后勤</option>
                              <option>图书馆</option><option>奖助</option><option>校园墙规则</option>
                            </select>
                          </div>
                          <div class="field full">
                            <span>页面地址（仅 cumt.edu.cn 及其子域）</span>
                            <input id="s-url" maxlength="300" placeholder="https://www.cumt.edu.cn/..." autocomplete="off">
                          </div>
                          <div class="field">
                            <span>正文标记（可选，从该文字出现处截取正文）</span>
                            <input id="s-marker" maxlength="60" autocomplete="off">
                          </div>
                          <div class="field">
                            <span>启用状态（停用后不参与每日抓取）</span>
                            <select id="s-on"><option value="true">启用</option><option value="false">停用</option></select>
                          </div>
                        </div>
                        <div class="editor-ops">
                          <button id="s-save">保存来源</button>
                          <button class="ghost" id="s-cancel">取消</button>
                        </div>
                      </div>
                    </div>
                  </section>
                </div>
              </div>
            </div>

            <div id="toast"></div>
            """;

    /** 页面脚本：菜单切换、各模块数据加载与保存。 */
    private static final String PAGE_SCRIPT = """
            <script>
            (function () {
              var KEY_STORE = 'campus-admin-key';
              var keyInput = document.getElementById('key');
              var keyState = document.getElementById('keyState');
              var toastEl = document.getElementById('toast');
              var toastTimer = null;
              var faqItems = [];
              var docItems = [];
              var ruleItems = [];
              var editingFaq = '';
              var editingDoc = '';
              var editingRule = '';
              var logPage = 1;
              var logSize = 10;
              var logTotal = 0;
              var reviewPage = 1;
              var reviewSize = 8;
              var reviewTotal = 0;
              var editingReview = null;
              var gapItems = [];
              var negativeItems = [];
              var editingNegative = null;

              var FAQ_STATE = { active: '生效中', pending: '待生效', off: '已停用' };
              var DOC_STATE = { active: '已入索引', pending: '待生效', off: '未入库' };
              var STATE_CLS = { active: 'on', pending: 'review', off: 'off' };

              function toast(msg) {
                toastEl.textContent = msg;
                toastEl.classList.add('show');
                if (toastTimer) { clearTimeout(toastTimer); }
                toastTimer = setTimeout(function () { toastEl.classList.remove('show'); }, 2400);
              }

              function api(method, path, body) {
                var opts = { method: method, headers: { 'X-Admin-Key': keyInput.value.trim() } };
                if (body !== undefined) {
                  opts.headers['Content-Type'] = 'application/json';
                  opts.body = JSON.stringify(body);
                }
                return fetch(path, opts).then(function (resp) {
                  return resp.json().then(function (json) {
                    if (resp.status === 401) {
                      keyState.textContent = '密钥无效';
                      keyState.className = 'state bad';
                      throw new Error('密钥无效，请填写正确的管理员密钥');
                    }
                    if (!resp.ok || json.code !== 0) {
                      throw new Error(json.message || ('请求失败（' + resp.status + '）'));
                    }
                    keyState.textContent = '已连接';
                    keyState.className = 'state ok';
                    return json.data;
                  });
                });
              }

              function setText(id, value) {
                document.getElementById(id).textContent = value === undefined || value === null ? '0' : value;
              }

              function tag(cls, text) {
                var span = document.createElement('span');
                span.className = 'tag ' + cls;
                span.textContent = text;
                return span;
              }

              function btn(text, cls, fn) {
                var b = document.createElement('button');
                b.className = cls;
                b.textContent = text;
                b.onclick = fn;
                return b;
              }

              function cell(text, cls) {
                var td = document.createElement('td');
                if (cls) { td.className = cls; }
                td.textContent = text === null || text === undefined ? '' : text;
                return td;
              }

              // ---------------- 菜单切换 ----------------
              var navs = document.querySelectorAll('.nav');
              for (var n = 0; n < navs.length; n++) {
                navs[n].onclick = function () {
                  var target = this.getAttribute('data-page');
                  for (var i = 0; i < navs.length; i++) {
                    navs[i].classList.toggle('active', navs[i] === this);
                  }
                  var pages = document.querySelectorAll('.page');
                  for (var j = 0; j < pages.length; j++) {
                    pages[j].hidden = pages[j].id !== 'page-' + target;
                  }
                  if (target === 'stats') { loadStats(); }
                  if (target === 'logs') { loadLogs(); }
                  if (target === 'review') { loadReviews(); }
                  if (target === 'gaps') { loadGaps(); loadNegatives(); }
                  if (target === 'sources') { loadSources(); }
                };
              }

              var tabFaq = document.getElementById('tab-faq');
              var tabDoc = document.getElementById('tab-doc');
              tabFaq.onclick = function () {
                tabFaq.classList.add('active');
                tabDoc.classList.remove('active');
                document.getElementById('kb-faq').hidden = false;
                document.getElementById('kb-doc').hidden = true;
              };
              tabDoc.onclick = function () {
                tabDoc.classList.add('active');
                tabFaq.classList.remove('active');
                document.getElementById('kb-faq').hidden = true;
                document.getElementById('kb-doc').hidden = false;
              };

              // ---------------- FAQ 问答对 ----------------
              function loadFaq() {
                api('GET', '/api/admin/faq').then(function (data) {
                  faqItems = (data && data.items) || [];
                  setText('f-total', data.total);
                  setText('f-active', data.active);
                  setText('f-pending', data.pending);
                  setText('f-off', data.disabled);
                  paintFaq();
                }).catch(function (err) { toast(err.message); });
              }

              function paintFaq() {
                var tbody = document.getElementById('faq-rows');
                var kw = document.getElementById('faq-kw').value.trim();
                var cat = document.getElementById('faq-cat').value;
                var status = document.getElementById('faq-status').value;
                tbody.innerHTML = '';
                var shown = faqItems.filter(function (item) {
                  if (kw && item.question.indexOf(kw) < 0 && item.answer.indexOf(kw) < 0) { return false; }
                  if (cat && item.category !== cat) { return false; }
                  if (status && item.status !== status) { return false; }
                  return true;
                });
                document.getElementById('faq-empty').style.display = shown.length ? 'none' : 'block';
                shown.forEach(function (item) { tbody.appendChild(faqRow(item)); });
              }

              function faqRow(item) {
                var tr = document.createElement('tr');
                var q = document.createElement('td');
                var title = document.createElement('div');
                title.className = 'word';
                title.textContent = item.question;
                var preview = document.createElement('div');
                preview.className = 'dim';
                preview.textContent = item.answer.length > 46 ? item.answer.slice(0, 46) + '…' : item.answer;
                q.appendChild(title);
                q.appendChild(preview);
                tr.appendChild(q);
                tr.appendChild(cell(item.category));
                tr.appendChild(cell(item.effectiveAt || '立即'));
                var st = document.createElement('td');
                st.appendChild(tag(STATE_CLS[item.status] || 'off', FAQ_STATE[item.status] || item.status));
                tr.appendChild(st);
                var ops = document.createElement('td');
                ops.className = 'ops';
                ops.appendChild(btn('编辑', 'ghost', function () { openFaq(item); }));
                ops.appendChild(btn(item.enabled ? '停用' : '启用', 'ghost', function () { toggleFaq(item); }));
                ops.appendChild(btn('删除', 'danger', function () { removeFaq(item); }));
                tr.appendChild(ops);
                return tr;
              }

              function openFaq(item) {
                editingFaq = item ? item.faqId : '';
                document.getElementById('faq-editor-title').textContent = item ? '编辑问答对' : '新增问答对';
                document.getElementById('q-question').value = item ? item.question : '';
                document.getElementById('q-answer').value = item ? item.answer : '';
                document.getElementById('q-cat').value = item ? item.category : '教务';
                document.getElementById('q-date').value = item ? item.effectiveAt : '';
                document.getElementById('q-on').value = item && !item.enabled ? 'false' : 'true';
                document.getElementById('faq-editor').classList.add('show');
                document.getElementById('q-question').focus();
              }

              function submitFaq() {
                var body = {
                  faqId: editingFaq,
                  question: document.getElementById('q-question').value.trim(),
                  answer: document.getElementById('q-answer').value.trim(),
                  category: document.getElementById('q-cat').value,
                  effectiveAt: document.getElementById('q-date').value,
                  enabled: document.getElementById('q-on').value === 'true'
                };
                if (!body.question) { toast('请填写标准问法'); return; }
                if (!body.answer) { toast('请填写标准答案'); return; }
                api('POST', '/api/admin/faq', body).then(function () {
                  toast('已保存，下一条提问即命中');
                  document.getElementById('faq-editor').classList.remove('show');
                  loadFaq();
                }).catch(function (err) { toast(err.message); });
              }

              function toggleFaq(item) {
                api('POST', '/api/admin/faq', {
                  faqId: item.faqId, question: item.question, answer: item.answer,
                  category: item.category, effectiveAt: item.effectiveAt, enabled: !item.enabled
                }).then(function () {
                  toast(item.enabled ? '已停用（下架）' : '已启用');
                  loadFaq();
                }).catch(function (err) { toast(err.message); });
              }

              function removeFaq(item) {
                if (!window.confirm('确认删除问答对「' + item.question + '」？')) { return; }
                api('DELETE', '/api/admin/faq?faqId=' + encodeURIComponent(item.faqId)).then(function () {
                  toast('已删除');
                  loadFaq();
                }).catch(function (err) { toast(err.message); });
              }

              // ---------------- 文档与校历 ----------------
              function loadDocs() {
                api('GET', '/api/admin/docs').then(function (data) {
                  docItems = (data && data.items) || [];
                  setText('d-total', data.total);
                  setText('d-indexed', data.indexed);
                  setText('d-off', data.disabled);
                  setText('d-chunks', data.chunks);
                  paintDocs();
                }).catch(function (err) { toast(err.message); });
              }

              function paintDocs() {
                var tbody = document.getElementById('doc-rows');
                var kw = document.getElementById('doc-kw').value.trim();
                var cat = document.getElementById('doc-cat').value;
                var status = document.getElementById('doc-status').value;
                tbody.innerHTML = '';
                var shown = docItems.filter(function (item) {
                  if (kw && item.title.indexOf(kw) < 0 && (item.fileName || '').indexOf(kw) < 0) { return false; }
                  if (cat && item.category !== cat) { return false; }
                  if (status && item.status !== status) { return false; }
                  return true;
                });
                document.getElementById('doc-empty').style.display = shown.length ? 'none' : 'block';
                shown.forEach(function (item) { tbody.appendChild(docRow(item)); });
              }

              function docRow(item) {
                var tr = document.createElement('tr');
                var t = document.createElement('td');
                var title = document.createElement('div');
                title.className = 'word';
                title.textContent = item.title;
                var meta = document.createElement('div');
                meta.className = 'dim';
                meta.textContent = (item.fileName || '未关联文件') + ' · 正文 ' + item.contentLength + ' 字';
                t.appendChild(title);
                t.appendChild(meta);
                tr.appendChild(t);
                tr.appendChild(cell(item.category));
                tr.appendChild(cell(item.sourceType === 'file' ? '文件登记' : '手动录入'));
                tr.appendChild(cell(item.effectiveAt || '立即'));
                var st = document.createElement('td');
                st.appendChild(tag(STATE_CLS[item.status] || 'off', DOC_STATE[item.status] || item.status));
                tr.appendChild(st);
                var ops = document.createElement('td');
                ops.className = 'ops';
                ops.appendChild(btn('编辑', 'ghost', function () { openDoc(item); }));
                ops.appendChild(btn(item.enabled ? '停用' : '启用', 'ghost', function () { toggleDoc(item); }));
                ops.appendChild(btn('下架', 'danger', function () { removeDoc(item); }));
                tr.appendChild(ops);
                return tr;
              }

              function openDoc(item) {
                editingDoc = item ? item.docId : '';
                document.getElementById('doc-editor-title').textContent = item ? '编辑文档' : '新增文档';
                document.getElementById('d-title').value = item ? item.title : '';
                document.getElementById('d-cat').value = item ? item.category : '教务';
                document.getElementById('d-type').value = item ? item.sourceType : 'manual';
                document.getElementById('d-file').value = item && item.fileName ? item.fileName : '';
                document.getElementById('d-source').value = item && item.sourceUrl ? item.sourceUrl : '';
                document.getElementById('d-date').value = item ? item.effectiveAt : '';
                document.getElementById('d-on').value = item && !item.enabled ? 'false' : 'true';
                document.getElementById('d-content').value = item ? item.content : '';
                document.getElementById('doc-editor').classList.add('show');
                document.getElementById('d-title').focus();
              }

              function submitDoc() {
                var body = {
                  docId: editingDoc,
                  title: document.getElementById('d-title').value.trim(),
                  category: document.getElementById('d-cat').value,
                  sourceType: document.getElementById('d-type').value,
                  fileName: document.getElementById('d-file').value.trim(),
                  sourceUrl: document.getElementById('d-source').value.trim(),
                  content: document.getElementById('d-content').value,
                  effectiveAt: document.getElementById('d-date').value,
                  enabled: document.getElementById('d-on').value === 'true'
                };
                if (!body.title) { toast('请填写文档标题'); return; }
                api('POST', '/api/admin/docs', body).then(function (data) {
                  toast(data && data.index ? data.index : '已保存');
                  document.getElementById('doc-editor').classList.remove('show');
                  loadDocs();
                }).catch(function (err) { toast(err.message); });
              }

              function toggleDoc(item) {
                api('POST', '/api/admin/docs', {
                  docId: item.docId, title: item.title, category: item.category, sourceType: item.sourceType,
                  fileName: item.fileName || '', sourceUrl: item.sourceUrl || '', content: item.content || '',
                  effectiveAt: item.effectiveAt, enabled: !item.enabled
                }).then(function () {
                  toast(item.enabled ? '已停用（下架）' : '已启用并重建索引');
                  loadDocs();
                }).catch(function (err) { toast(err.message); });
              }

              function removeDoc(item) {
                if (!window.confirm('确认下架文档「' + item.title + '」？下架后问答不再命中。')) { return; }
                api('DELETE', '/api/admin/docs?docId=' + encodeURIComponent(item.docId)).then(function (data) {
                  toast(data && data.index ? data.index : '已下架');
                  loadDocs();
                }).catch(function (err) { toast(err.message); });
              }

              var picker = document.getElementById('doc-file-picker');
              document.getElementById('doc-upload').onclick = function () { picker.click(); };
              picker.onchange = function () {
                var file = picker.files && picker.files[0];
                if (!file) { return; }
                openDoc(null);
                var name = file.name;
                var lower = name.toLowerCase();
                document.getElementById('d-title').value = name.replace(/[.][^.]+$/, '');
                document.getElementById('d-file').value = name;
                document.getElementById('d-type').value = 'file';
                var isText = lower.endsWith('.txt') || lower.endsWith('.md') || lower.endsWith('.csv');
                if (isText) {
                  var reader = new FileReader();
                  reader.onload = function () {
                    document.getElementById('d-content').value = reader.result;
                    toast('已读取文本内容，可编辑后保存');
                  };
                  reader.readAsText(file, 'utf-8');
                } else {
                  document.getElementById('d-content').value = '';
                  toast('已登记文件元数据，请在正文粘贴关键条款后保存');
                }
                picker.value = '';
              };

              // B3 文档解析：docx / pdf 上传后自动抽取正文回填编辑器，不直接入库
              var parsePicker = document.getElementById('doc-parse-picker');
              document.getElementById('doc-parse').onclick = function () { parsePicker.click(); };
              parsePicker.onchange = function () {
                var file = parsePicker.files && parsePicker.files[0];
                if (!file) { return; }
                var form = new FormData();
                form.append('file', file);
                toast('正在解析 ' + file.name + '……');
                fetch('/api/admin/docs/parse', {
                  method: 'POST',
                  headers: { 'X-Admin-Key': keyInput.value.trim() },
                  body: form
                }).then(function (resp) {
                  return resp.json().then(function (json) {
                    if (resp.status === 401) { throw new Error('密钥无效，请填写正确的管理员密钥'); }
                    if (!resp.ok || json.code !== 0) {
                      throw new Error(json.message || ('解析失败（' + resp.status + '）'));
                    }
                    return json.data;
                  });
                }).then(function (data) {
                  openDoc(null);
                  document.getElementById('d-title').value = file.name.replace(/[.][^.]+$/, '');
                  document.getElementById('d-file').value = file.name;
                  document.getElementById('d-type').value = 'file';
                  document.getElementById('d-content').value = data.text || '';
                  toast('已解析 ' + (data.charCount || 0) + ' 字（' + (data.parser || '') + '），请校对后保存');
                }).catch(function (err) { toast(err.message); });
                parsePicker.value = '';
              };

              // ---------------- 问答配置 ----------------
              function loadConfig() {
                api('GET', '/api/admin/config').then(function (data) {
                  document.getElementById('c-refusal').value = data.refusalText || '';
                  document.getElementById('c-reject').value = data.rejectText || '';
                  document.getElementById('c-review').value = data.reviewText || '';
                  document.getElementById('c-model').value = data.modelEnabled ? 'true' : 'false';
                  document.getElementById('c-context').value = data.maxContext;
                  document.getElementById('c-strategy').value = data.retrievalStrategy;
                  document.getElementById('c-general').value = data.generalAnswerEnabled ? 'true' : 'false';
                }).catch(function (err) { toast(err.message); });
              }

              function saveConfig() {
                var context = parseInt(document.getElementById('c-context').value, 10);
                if (isNaN(context) || context < 1) { toast('最大上下文需为不小于 1 的整数'); return; }
                api('POST', '/api/admin/config', {
                  refusalText: document.getElementById('c-refusal').value.trim(),
                  rejectText: document.getElementById('c-reject').value.trim(),
                  reviewText: document.getElementById('c-review').value.trim(),
                  modelEnabled: document.getElementById('c-model').value === 'true',
                  maxContext: context,
                  retrievalStrategy: document.getElementById('c-strategy').value,
                  generalAnswerEnabled: document.getElementById('c-general').value === 'true'
                }).then(function () {
                  toast('配置已保存并即时生效');
                  loadConfig();
                }).catch(function (err) { toast(err.message); });
              }

              // ---------------- 模型服务 ----------------
              function loadLlm() {
                api('GET', '/api/admin/llm').then(function (data) {
                  document.getElementById('m-base').value = data.baseUrl || '';
                  document.getElementById('m-model').value = data.model || '';
                  var keyBox = document.getElementById('m-key');
                  keyBox.value = '';
                  keyBox.placeholder = data.apiKeyConfigured
                    ? ('已配置 ' + data.apiKeyMasked + '，留空则不修改')
                    : 'sk-...';
                  document.getElementById('m-timeout').value = data.timeoutSeconds;
                  document.getElementById('m-temp').value = data.temperature;
                  var state = document.getElementById('m-state');
                  if (data.enabled) {
                    state.className = 'state ok';
                    state.textContent = '已接入 · ' + data.model + ' · 超时 ' + data.timeoutSeconds + 's';
                  } else {
                    state.className = 'state bad';
                    state.textContent = '未配置 API Key（问答回退模板回答）';
                  }
                }).catch(function (err) { toast(err.message); });
              }

              function saveLlm() {
                var timeout = parseInt(document.getElementById('m-timeout').value, 10);
                var temp = parseFloat(document.getElementById('m-temp').value);
                if (isNaN(timeout) || timeout < 5 || timeout > 300) { toast('超时需在 5~300 秒之间'); return; }
                if (isNaN(temp) || temp < 0 || temp > 2) { toast('温度需在 0~2 之间'); return; }
                api('POST', '/api/admin/llm', {
                  baseUrl: document.getElementById('m-base').value.trim(),
                  model: document.getElementById('m-model').value.trim(),
                  apiKey: document.getElementById('m-key').value.trim(),
                  timeoutSeconds: timeout,
                  temperature: temp
                }).then(function () {
                  toast('模型配置已保存并即时生效');
                  loadLlm();
                }).catch(function (err) { toast(err.message); });
              }

              function testLlm() {
                var state = document.getElementById('m-state');
                state.className = 'state';
                state.textContent = '正在测试连通…';
                api('POST', '/api/admin/llm/test', {}).then(function (data) {
                  if (data.ok) {
                    state.className = 'state ok';
                    state.textContent = '连通正常 · 首 token ' + data.firstTokenMs + 'ms · 总耗时 ' + data.latencyMs
                      + 'ms · 回复：' + data.reply;
                  } else {
                    state.className = 'state bad';
                    state.textContent = '连接失败：' + (data.error || '未知原因');
                  }
                }).catch(function (err) {
                  state.className = 'state bad';
                  state.textContent = '连接失败：' + err.message;
                });
              }

              // ---------------- 敏感词库 ----------------
              function loadRules() {
                api('GET', '/api/admin/rules').then(function (data) {
                  ruleItems = (data && data.items) || [];
                  setText('s-total', data.total);
                  setText('s-block', data.block);
                  setText('s-review', data.review);
                  setText('s-off', data.disabled);
                  paintRules();
                }).catch(function (err) { toast(err.message); });
              }

              function paintRules() {
                var tbody = document.getElementById('w-rows');
                var kw = document.getElementById('w-kw').value.trim();
                var filter = document.getElementById('w-filter').value;
                tbody.innerHTML = '';
                var shown = ruleItems.filter(function (item) {
                  if (kw && item.word.indexOf(kw) < 0 && item.category.indexOf(kw) < 0) { return false; }
                  if (filter === 'off') { return !item.enabled; }
                  if (filter && item.action !== filter) { return false; }
                  return true;
                });
                document.getElementById('w-empty').style.display = shown.length ? 'none' : 'block';
                shown.forEach(function (item) { tbody.appendChild(ruleRow(item)); });
              }

              function ruleRow(item) {
                var tr = document.createElement('tr');
                tr.appendChild(cell(item.word, 'word'));
                tr.appendChild(cell(item.category));
                var act = document.createElement('td');
                act.appendChild(tag(item.action === 'block' ? 'block' : 'review',
                  item.action === 'block' ? '拦截' : '转人工'));
                tr.appendChild(act);
                tr.appendChild(cell(item.severity, 'hide-sm'));
                var st = document.createElement('td');
                st.appendChild(tag(item.enabled ? 'on' : 'off', item.enabled ? '启用' : '停用'));
                tr.appendChild(st);
                var ops = document.createElement('td');
                ops.className = 'ops';
                ops.appendChild(btn('编辑', 'ghost', function () { openRule(item); }));
                ops.appendChild(btn(item.enabled ? '停用' : '启用', 'ghost', function () { toggleRule(item); }));
                ops.appendChild(btn('删除', 'danger', function () { removeRule(item); }));
                tr.appendChild(ops);
                return tr;
              }

              function openRule(item) {
                editingRule = item ? item.ruleId : '';
                document.getElementById('w-editor-title').textContent = item ? '编辑词条' : '新增词条';
                document.getElementById('w-word').value = item ? item.word : '';
                document.getElementById('w-cat').value = item ? item.category : '';
                document.getElementById('w-action').value = item ? item.action : 'block';
                document.getElementById('w-sev').value = item ? item.severity : 'high';
                document.getElementById('w-on').value = item && !item.enabled ? 'false' : 'true';
                document.getElementById('w-editor').classList.add('show');
                document.getElementById('w-word').focus();
              }

              function submitRule() {
                var body = {
                  ruleId: editingRule,
                  word: document.getElementById('w-word').value.trim(),
                  category: document.getElementById('w-cat').value.trim() || '其他',
                  action: document.getElementById('w-action').value,
                  severity: document.getElementById('w-sev').value,
                  enabled: document.getElementById('w-on').value === 'true'
                };
                if (!body.word) { toast('请填写词条内容'); return; }
                api('POST', '/api/admin/rules', body).then(function () {
                  toast('已保存并即时生效');
                  document.getElementById('w-editor').classList.remove('show');
                  loadRules();
                }).catch(function (err) { toast(err.message); });
              }

              function toggleRule(item) {
                api('POST', '/api/admin/rules', {
                  ruleId: item.ruleId, word: item.word, category: item.category,
                  action: item.action, severity: item.severity, enabled: !item.enabled
                }).then(function () {
                  toast(item.enabled ? '已停用' : '已启用');
                  loadRules();
                }).catch(function (err) { toast(err.message); });
              }

              function removeRule(item) {
                if (!window.confirm('确认删除词条「' + item.word + '」？')) { return; }
                api('DELETE', '/api/admin/rules?ruleId=' + encodeURIComponent(item.ruleId)).then(function () {
                  toast('已删除');
                  loadRules();
                }).catch(function (err) { toast(err.message); });
              }

              function probe() {
                var text = document.getElementById('w-probe').value.trim();
                var box = document.getElementById('w-probeRes');
                if (!text) { toast('请先输入待审文本'); return; }
                api('POST', '/api/admin/rules/test', { text: text }).then(function (data) {
                  box.classList.add('show');
                  box.textContent = '';
                  if (!data.hit) {
                    box.textContent = '未命中任何违禁词，该文本会正常进入问答链路。';
                    return;
                  }
                  var line1 = document.createElement('div');
                  line1.appendChild(document.createTextNode('命中 ' + data.words.length + ' 条：'));
                  data.words.forEach(function (w) {
                    var b = document.createElement('b');
                    b.textContent = ' ' + w + ' ';
                    line1.appendChild(b);
                  });
                  box.appendChild(line1);
                  var line2 = document.createElement('div');
                  line2.textContent = '处置结论：' + (data.action === 'block' ? '直接拦截（REJECT）' : '转人工复核（REVIEW）')
                    + ' · 最高风险分 ' + data.riskScore;
                  box.appendChild(line2);
                }).catch(function (err) { toast(err.message); });
              }

              // ---------------- 数据统计 ----------------
              function loadStats() {
                api('GET', '/api/admin/statistics').then(function (data) {
                  data = data || {};
                  setText('s-ask', data.askCount || 0);
                  setText('s-fallback', percent(data.fallbackRate));
                  setText('s-block', percent(data.blockRate));
                  setText('s-latency', data.avgLatencyMs || 0);
                  paintHot(data.hotRanking || []);
                }).catch(function (err) { toast(err.message); });
              }

              function percent(rate) {
                return (Math.round(Number(rate || 0) * 1000) / 10) + '%';
              }

              function paintHot(items) {
                var tbody = document.getElementById('hot-rows');
                tbody.innerHTML = '';
                document.getElementById('hot-empty').style.display = items.length ? 'none' : 'block';
                items.forEach(function (item) {
                  var tr = document.createElement('tr');
                  tr.appendChild(cell('#' + item.rank));
                  tr.appendChild(cell(item.question));
                  tr.appendChild(cell(item.count + ' 次'));
                  tbody.appendChild(tr);
                });
              }

              // ---------------- 日志记录 ----------------
              function loadLogs() {
                var cat = document.getElementById('log-cat').value;
                var kw = document.getElementById('log-kw').value.trim();
                var url = '/api/admin/logs?page=' + logPage + '&size=' + logSize
                        + '&category=' + encodeURIComponent(cat) + '&keyword=' + encodeURIComponent(kw);
                api('GET', url).then(function (data) {
                  data = data || {};
                  logTotal = data.total || 0;
                  logPage = data.page || logPage;
                  setText('log-total', '共 ' + logTotal + ' 条');
                  setText('log-page', '第 ' + logPage + ' 页');
                  paintLogs(data.items || []);
                  var maxPage = Math.max(1, Math.ceil(logTotal / logSize));
                  document.getElementById('log-prev').disabled = logPage <= 1;
                  document.getElementById('log-next').disabled = logPage >= maxPage;
                }).catch(function (err) { toast(err.message); });
              }

              function paintLogs(items) {
                var tbody = document.getElementById('log-rows');
                tbody.innerHTML = '';
                document.getElementById('log-empty').style.display = items.length ? 'none' : 'block';
                items.forEach(function (item) {
                  var tr = document.createElement('tr');
                  tr.appendChild(cell(item.time));
                  var catCell = document.createElement('td');
                  catCell.appendChild(tag(item.category === 'ADMIN' ? 'review' : 'on',
                    item.category === 'ADMIN' ? '管理操作' : '问答留痕'));
                  tr.appendChild(catCell);
                  var content = document.createElement('td');
                  var head = document.createElement('div');
                  head.className = 'word';
                  head.textContent = item.question;
                  var body = document.createElement('div');
                  body.className = 'dim';
                  var answer = item.answer || '';
                  body.textContent = answer.length > 60 ? answer.slice(0, 60) + '…' : answer;
                  content.appendChild(head);
                  content.appendChild(body);
                  tr.appendChild(content);
                  var st = document.createElement('td');
                  st.appendChild(tag(statusCls(item.status), statusLabel(item.status)));
                  tr.appendChild(st);
                  tr.appendChild(cell(item.latencyMs ? item.latencyMs + ' ms' : '-'));
                  tbody.appendChild(tr);
                });
              }

              function statusLabel(status) {
                if (status === 'REJECT') { return '已拦截'; }
                if (status === 'REVIEW') { return '转人工'; }
                if (status === 'FALLBACK') { return '兜底'; }
                if (status === 'OK') { return '成功'; }
                return '正常';
              }

              function statusCls(status) {
                if (status === 'REJECT') { return 'block'; }
                if (status === 'REVIEW' || status === 'FALLBACK') { return 'review'; }
                return 'on';
              }

              // ---------------- 内容审核 ----------------
              var REVIEW_STATE = { PENDING: '待复核', WRONG: '待修正', FIXED: '已修正', APPROVED: '已通过' };
              var REVIEW_CLS = { PENDING: 'review', WRONG: 'block', FIXED: 'on', APPROVED: 'on' };

              function loadReviews() {
                var status = document.getElementById('rv-status').value;
                var kw = document.getElementById('rv-kw').value.trim();
                var url = '/api/admin/review?page=' + reviewPage + '&size=' + reviewSize
                        + '&status=' + encodeURIComponent(status) + '&keyword=' + encodeURIComponent(kw);
                api('GET', url).then(function (data) {
                  data = data || {};
                  reviewTotal = data.total || 0;
                  reviewPage = data.page || reviewPage;
                  setText('rv-total', '共 ' + reviewTotal + ' 条');
                  setText('rv-page', '第 ' + reviewPage + ' 页');
                  setText('rv-pending', data.pending || 0);
                  setText('rv-wrong', data.wrong || 0);
                  paintReviews(data.items || []);
                  var maxPage = Math.max(1, Math.ceil(reviewTotal / reviewSize));
                  document.getElementById('rv-prev').disabled = reviewPage <= 1;
                  document.getElementById('rv-next').disabled = reviewPage >= maxPage;
                }).catch(function (err) { toast(err.message); });
              }

              function paintReviews(items) {
                var tbody = document.getElementById('rv-rows');
                tbody.innerHTML = '';
                document.getElementById('rv-empty').style.display = items.length ? 'none' : 'block';
                items.forEach(function (item) {
                  var tr = document.createElement('tr');
                  tr.appendChild(cell(item.time));
                  var content = document.createElement('td');
                  var q = document.createElement('div');
                  q.className = 'word';
                  q.textContent = item.question;
                  var a = document.createElement('div');
                  a.className = 'dim';
                  var answer = item.answer || '';
                  a.textContent = 'AI：' + (answer.length > 56 ? answer.slice(0, 56) + '…' : answer);
                  content.appendChild(q);
                  content.appendChild(a);
                  tr.appendChild(content);
                  var st = document.createElement('td');
                  st.appendChild(tag(REVIEW_CLS[item.status] || 'off', REVIEW_STATE[item.status] || item.status));
                  tr.appendChild(st);
                  var ops = document.createElement('td');
                  ops.className = 'ops';
                  if (item.status === 'PENDING') {
                    ops.appendChild(btn('通过', 'ghost', function () { submitReview(item, 'APPROVED'); }));
                  }
                  if (item.status === 'PENDING' || item.status === 'WRONG') {
                    ops.appendChild(btn(item.status === 'WRONG' ? '修正入库' : '修正知识', 'ghost', function () {
                      openReviewFix(item);
                    }));
                  }
                  if (item.status === 'PENDING') {
                    ops.appendChild(btn('标记错误', 'danger', function () { submitReview(item, 'WRONG'); }));
                  }
                  if (!ops.children.length) {
                    ops.textContent = '已处理';
                  }
                  tr.appendChild(ops);
                  tbody.appendChild(tr);
                });
              }

              function submitReview(item, verdict) {
                api('POST', '/api/admin/review', { reviewId: item.reviewId, verdict: verdict }).then(function () {
                  toast(verdict === 'APPROVED' ? '已复核通过' : '已标记错误，等待修正知识');
                  loadReviews();
                }).catch(function (err) { toast(err.message); });
              }

              function openReviewFix(item) {
                editingReview = item;
                document.getElementById('rv-editor-q').textContent = '待修正提问：' + item.question;
                document.getElementById('rv-answer').value = '';
                document.getElementById('rv-editor').classList.add('show');
                document.getElementById('rv-answer').focus();
              }

              function submitReviewFix() {
                if (!editingReview) { return; }
                var answer = document.getElementById('rv-answer').value.trim();
                if (!answer) { toast('请填写标准答案'); return; }
                api('POST', '/api/admin/review', {
                  reviewId: editingReview.reviewId, verdict: 'FIXED', answer: answer,
                  category: document.getElementById('rv-cat').value
                }).then(function () {
                  toast('已沉淀为 FAQ，问答将直接命中标准答案');
                  document.getElementById('rv-editor').classList.remove('show');
                  editingReview = null;
                  loadReviews();
                  loadFaq();
                }).catch(function (err) { toast(err.message); });
              }

              // ---------------- 知识缺口与负反馈 ----------------
              var NEG_STATE = { PENDING: '待处理', FIXED: '已修正', IGNORED: '已关闭' };
              var NEG_CLS = { PENDING: 'review', FIXED: 'on', IGNORED: 'off' };

              function loadGaps() {
                var days = document.getElementById('gap-days').value;
                api('GET', '/api/admin/gaps?days=' + days + '&limit=20').then(function (data) {
                  data = data || {};
                  gapItems = data.items || [];
                  setText('gap-total', '共 ' + (data.total || 0) + ' 个缺口');
                  paintGaps();
                }).catch(function (err) { toast(err.message); });
              }

              function paintGaps() {
                var tbody = document.getElementById('gap-rows');
                tbody.innerHTML = '';
                document.getElementById('gap-empty').style.display = gapItems.length ? 'none' : 'block';
                gapItems.forEach(function (item) {
                  var tr = document.createElement('tr');
                  var content = document.createElement('td');
                  var title = document.createElement('div');
                  title.className = 'word';
                  title.textContent = item.question;
                  var dim = document.createElement('div');
                  dim.className = 'dim';
                  var samples = item.samples || [];
                  dim.textContent = samples.length ? '示例：' + samples.join(' / ') : '暂无示例问法';
                  content.appendChild(title);
                  content.appendChild(dim);
                  tr.appendChild(content);
                  tr.appendChild(cell(item.count + ' 次'));
                  tr.appendChild(cell(item.negativeCount ? item.negativeCount + ' 条' : '-'));
                  tr.appendChild(cell(item.lastSeen || '-'));
                  var cat = document.createElement('td');
                  cat.appendChild(tag('off', item.category || '其他'));
                  tr.appendChild(cat);
                  var ops = document.createElement('td');
                  ops.className = 'ops';
                  ops.appendChild(btn('生成 FAQ', 'ghost', function () { draftFaqFromGap(item); }));
                  tr.appendChild(ops);
                  tbody.appendChild(tr);
                });
              }

              function draftFaqFromGap(item) {
                api('POST', '/api/admin/gaps/faq', { question: item.question, category: item.category })
                  .then(function (data) {
                    data = data || {};
                    document.querySelector('.nav[data-page="kb"]').click();
                    var existing = data.existing;
                    if (existing) {
                      openFaq({
                        faqId: existing.faqId, question: existing.question, answer: existing.answer,
                        category: existing.category, effectiveAt: existing.effectiveAt,
                        enabled: existing.enabled
                      });
                      toast('该问法已有 FAQ，已打开编辑');
                      return;
                    }
                    openFaq(null);
                    document.getElementById('q-question').value = data.question || item.question;
                    document.getElementById('q-cat').value = data.category || '其他';
                    document.getElementById('q-answer').value = '';
                    document.getElementById('q-answer').focus();
                    toast('已带入缺口问法，补充答案后保存即生效');
                  }).catch(function (err) { toast(err.message); });
              }

              function loadNegatives() {
                api('GET', '/api/admin/feedback/negative?page=1&size=20').then(function (data) {
                  data = data || {};
                  negativeItems = data.items || [];
                  setText('ng-total', '共 ' + (data.total || 0) + ' 条');
                  paintNegatives();
                }).catch(function (err) { toast(err.message); });
              }

              function paintNegatives() {
                var tbody = document.getElementById('ng-rows');
                tbody.innerHTML = '';
                document.getElementById('ng-empty').style.display = negativeItems.length ? 'none' : 'block';
                negativeItems.forEach(function (item) {
                  var tr = document.createElement('tr');
                  var content = document.createElement('td');
                  var q = document.createElement('div');
                  q.className = 'word';
                  q.textContent = item.question || '（未关联提问）';
                  var a = document.createElement('div');
                  a.className = 'dim';
                  var answer = item.answer || '';
                  a.textContent = 'AI：' + (answer.length > 56 ? answer.slice(0, 56) + '…' : answer);
                  content.appendChild(q);
                  content.appendChild(a);
                  tr.appendChild(content);
                  tr.appendChild(cell(item.comment || '-'));
                  var st = document.createElement('td');
                  st.appendChild(tag(NEG_CLS[item.status] || 'off', NEG_STATE[item.status] || item.status));
                  tr.appendChild(st);
                  var ops = document.createElement('td');
                  ops.className = 'ops';
                  if (item.status === 'PENDING') {
                    ops.appendChild(btn('修正入库', 'ghost', function () { openNegative(item); }));
                    ops.appendChild(btn('标记正确', 'danger', function () { ignoreNegative(item); }));
                  } else {
                    ops.textContent = '已处理';
                  }
                  tr.appendChild(ops);
                  tbody.appendChild(tr);
                });
              }

              function openNegative(item) {
                editingNegative = item;
                document.getElementById('ng-editor-q').textContent = '待修正提问：' + (item.question || '');
                document.getElementById('ng-answer').value = '';
                document.getElementById('ng-editor').classList.add('show');
                document.getElementById('ng-answer').focus();
              }

              function submitNegativeFix() {
                if (!editingNegative) { return; }
                var answer = document.getElementById('ng-answer').value.trim();
                if (!answer) { toast('请填写标准答案'); return; }
                api('POST', '/api/admin/feedback/resolve', {
                  feedbackId: editingNegative.feedbackId, verdict: 'FIXED', answer: answer,
                  category: document.getElementById('ng-cat').value
                }).then(function () {
                  toast('已沉淀为 FAQ，同类问题将直接命中');
                  document.getElementById('ng-editor').classList.remove('show');
                  editingNegative = null;
                  loadNegatives();
                  loadGaps();
                  loadFaq();
                }).catch(function (err) { toast(err.message); });
              }

              function ignoreNegative(item) {
                api('POST', '/api/admin/feedback/resolve', {
                  feedbackId: item.feedbackId, verdict: 'IGNORE'
                }).then(function () {
                  toast('已关闭该负反馈');
                  loadNegatives();
                  loadGaps();
                }).catch(function (err) { toast(err.message); });
              }

            """;

    /** 页面脚本（续）：抓取来源页（B4）与事件绑定；分两段拼接，避免常量池超过 64KB。 */
    private static final String PAGE_SCRIPT_EXTRA = """
              // ---------------- 抓取来源（B4） ----------------
              var sourceItems = [];
              var editingSource = '';

              function loadSources() {
                api('GET', '/api/admin/sources').then(function (data) {
                  data = data || {};
                  sourceItems = data.items || [];
                  setText('src-total', '共 ' + (data.total || 0) + ' 个来源');
                  setText('src-enabled', data.enabled || 0);
                  setText('src-alert', data.alert || 0);
                  paintSources();
                }).catch(function (err) { toast(err.message); });
              }

              function paintSources() {
                var tbody = document.getElementById('src-rows');
                tbody.innerHTML = '';
                document.getElementById('src-empty').style.display = sourceItems.length ? 'none' : 'block';
                sourceItems.forEach(function (item) { tbody.appendChild(sourceRow(item)); });
              }

              function sourceRow(item) {
                var tr = document.createElement('tr');
                var content = document.createElement('td');
                var title = document.createElement('div');
                title.className = 'word';
                title.textContent = item.name;
                var link = document.createElement('div');
                link.className = 'dim';
                link.textContent = item.url + (item.enabled ? '' : '（已停用）');
                content.appendChild(title);
                content.appendChild(link);
                tr.appendChild(content);
                tr.appendChild(cell(item.category));
                tr.appendChild(cell(item.lastCrawledAt || '未抓取'));
                var st = document.createElement('td');
                var label = '未抓取';
                if (item.lastStatus === 'OK') { label = '已更新'; }
                if (item.lastStatus === 'SKIP') { label = '无变化'; }
                if (item.lastStatus === 'FAIL') { label = '失败'; }
                if (item.alert) { label = '连续失败 ' + item.failCount + ' 次'; }
                st.appendChild(tag(item.alert ? 'block' : (item.lastStatus === 'OK' ? 'on' : 'off'), label));
                tr.appendChild(st);
                var ops = document.createElement('td');
                ops.className = 'ops';
                ops.appendChild(btn('立即抓取', 'ghost', function () { crawlSource(item); }));
                ops.appendChild(btn('编辑', 'ghost', function () { openSource(item); }));
                ops.appendChild(btn('删除', 'danger', function () { removeSource(item); }));
                tr.appendChild(ops);
                return tr;
              }

              function openSource(item) {
                editingSource = item ? item.sourceId : '';
                document.getElementById('src-editor-title').textContent = item ? '编辑抓取来源' : '新增抓取来源';
                document.getElementById('s-name').value = item ? item.name : '';
                document.getElementById('s-cat').value = item ? item.category : '其他';
                document.getElementById('s-url').value = item ? item.url : '';
                document.getElementById('s-marker').value = item && item.marker ? item.marker : '';
                document.getElementById('s-on').value = item && !item.enabled ? 'false' : 'true';
                document.getElementById('src-editor').classList.add('show');
                document.getElementById('s-name').focus();
              }

              function submitSource() {
                var body = {
                  sourceId: editingSource,
                  name: document.getElementById('s-name').value.trim(),
                  url: document.getElementById('s-url').value.trim(),
                  category: document.getElementById('s-cat').value,
                  marker: document.getElementById('s-marker').value.trim(),
                  enabled: document.getElementById('s-on').value === 'true'
                };
                if (!body.name) { toast('请填写来源名称'); return; }
                if (!body.url) { toast('请填写页面地址'); return; }
                api('POST', '/api/admin/sources', body).then(function () {
                  toast('已保存，下一次抓取即生效');
                  document.getElementById('src-editor').classList.remove('show');
                  editingSource = '';
                  loadSources();
                }).catch(function (err) { toast(err.message); });
              }

              function removeSource(item) {
                if (!window.confirm('确认删除抓取来源「' + item.name + '」？')) { return; }
                api('DELETE', '/api/admin/sources?sourceId=' + encodeURIComponent(item.sourceId)).then(function () {
                  toast('已删除');
                  loadSources();
                }).catch(function (err) { toast(err.message); });
              }

              function crawlSource(item) {
                toast('正在抓取，请稍候……');
                api('POST', '/api/admin/sources/crawl', { sourceId: item.sourceId }).then(function (data) {
                  toast((data && data.message) || '抓取完成');
                  loadSources();
                  loadDocs();
                }).catch(function (err) { toast(err.message); });
              }

              function crawlAllSources() {
                toast('正在串行抓取全部启用来源……');
                api('POST', '/api/admin/sources/crawl', {}).then(function (data) {
                  var total = data && data.total ? data.total : 0;
                  toast('抓取完成，共处理 ' + total + ' 个来源');
                  loadSources();
                  loadDocs();
                }).catch(function (err) { toast(err.message); });
              }

              // ---------------- 事件绑定 ----------------
              document.getElementById('connect').onclick = function () {
                localStorage.setItem(KEY_STORE, keyInput.value.trim());
                refreshAll();
              };
              document.getElementById('faq-refresh').onclick = loadFaq;
              document.getElementById('faq-add').onclick = function () { openFaq(null); };
              document.getElementById('faq-cancel').onclick = function () {
                document.getElementById('faq-editor').classList.remove('show');
              };
              document.getElementById('faq-submit').onclick = submitFaq;
              document.getElementById('faq-kw').oninput = paintFaq;
              document.getElementById('faq-cat').onchange = paintFaq;
              document.getElementById('faq-status').onchange = paintFaq;

              document.getElementById('doc-refresh').onclick = loadDocs;
              document.getElementById('doc-add').onclick = function () { openDoc(null); };
              document.getElementById('doc-cancel').onclick = function () {
                document.getElementById('doc-editor').classList.remove('show');
              };
              document.getElementById('doc-submit').onclick = submitDoc;
              document.getElementById('doc-kw').oninput = paintDocs;
              document.getElementById('doc-cat').onchange = paintDocs;
              document.getElementById('doc-status').onchange = paintDocs;

              document.getElementById('config-submit').onclick = saveConfig;
              document.getElementById('config-reload').onclick = loadConfig;

              document.getElementById('w-refresh').onclick = loadRules;
              document.getElementById('w-add').onclick = function () { openRule(null); };
              document.getElementById('w-cancel').onclick = function () {
                document.getElementById('w-editor').classList.remove('show');
              };
              document.getElementById('w-submit').onclick = submitRule;
              document.getElementById('w-kw').oninput = paintRules;
              document.getElementById('w-filter').onchange = paintRules;
              document.getElementById('w-test').onclick = probe;
              document.getElementById('m-save').onclick = saveLlm;
              document.getElementById('m-test').onclick = testLlm;

              document.getElementById('stats-refresh').onclick = loadStats;
              document.getElementById('log-refresh').onclick = function () { logPage = 1; loadLogs(); };
              document.getElementById('log-cat').onchange = function () { logPage = 1; loadLogs(); };
              document.getElementById('log-kw').oninput = function () { logPage = 1; loadLogs(); };
              document.getElementById('log-prev').onclick = function () {
                if (logPage > 1) { logPage = logPage - 1; loadLogs(); }
              };
              document.getElementById('log-next').onclick = function () {
                if (logPage * logSize < logTotal) { logPage = logPage + 1; loadLogs(); }
              };

              document.getElementById('rv-refresh').onclick = function () { reviewPage = 1; loadReviews(); };
              document.getElementById('rv-status').onchange = function () { reviewPage = 1; loadReviews(); };
              document.getElementById('rv-kw').oninput = function () { reviewPage = 1; loadReviews(); };
              document.getElementById('rv-prev').onclick = function () {
                if (reviewPage > 1) { reviewPage = reviewPage - 1; loadReviews(); }
              };
              document.getElementById('rv-next').onclick = function () {
                if (reviewPage * reviewSize < reviewTotal) { reviewPage = reviewPage + 1; loadReviews(); }
              };
              document.getElementById('rv-save').onclick = submitReviewFix;
              document.getElementById('rv-cancel').onclick = function () {
                document.getElementById('rv-editor').classList.remove('show');
                editingReview = null;
              };

              document.getElementById('gap-refresh').onclick = loadGaps;
              document.getElementById('gap-days').onchange = loadGaps;
              document.getElementById('ng-refresh').onclick = loadNegatives;
              document.getElementById('ng-save').onclick = submitNegativeFix;
              document.getElementById('ng-cancel').onclick = function () {
                document.getElementById('ng-editor').classList.remove('show');
                editingNegative = null;
              };

              document.getElementById('src-refresh').onclick = loadSources;
              document.getElementById('src-add').onclick = function () { openSource(null); };
              document.getElementById('src-crawl-all').onclick = crawlAllSources;
              document.getElementById('s-save').onclick = submitSource;
              document.getElementById('s-cancel').onclick = function () {
                document.getElementById('src-editor').classList.remove('show');
              };

              keyInput.addEventListener('keydown', function (e) {
                if (e.key === 'Enter') {
                  localStorage.setItem(KEY_STORE, keyInput.value.trim());
                  refreshAll();
                }
              });

              function refreshAll() {
                loadFaq();
                loadDocs();
                loadConfig();
                loadLlm();
                loadRules();
                loadStats();
                loadGaps();
                loadNegatives();
                loadSources();
              }

              keyInput.value = localStorage.getItem(KEY_STORE) || '';
              if (keyInput.value) {
                refreshAll();
              } else {
                keyState.textContent = '请填入管理员密钥';
              }
            })();
            </script>
            </body>
            </html>
            """;

    /** 页面 HTML：分四段拼接（运行时拼接，避免常量折叠后超过 JVM 常量池 64KB 上限）。 */
    static final String HTML = String.join("", PAGE_HEAD, PAGE_BODY, PAGE_SCRIPT, PAGE_SCRIPT_EXTRA);
}
