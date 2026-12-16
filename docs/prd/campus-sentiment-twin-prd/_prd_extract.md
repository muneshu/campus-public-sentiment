<div class="report-main" role="main">

<div id="background" class="section">

<div class="sec-head">

<span class="sec-kicker">01</span>

## 需求背景

</div>

校园社区的流量形状由作息决定，不由内容推荐决定。早课前的 07:30—08:10、午间的 12:00—13:00、晚自习结束后的 21:30—22:30 是三个固定尖峰，其中晚高峰最陡。一栋宿舍楼停水、一次食堂窗口调价、一张保研政策截图，都可能在十几分钟内把单个区域的互动量推高一个数量级。

现有校园论坛的问题不在功能数量，而在三件事上对不上真实场景。第一，信息流按发帖时间倒序排列，热点爆发时管理员只能靠人工翻页判断发生了什么；第二，单体应用加单库的部署方式在晚高峰频繁超时，帖子发不出去、点赞计数丢失；第三，负面情绪只能靠逐条阅读感知，既无法量化，也无法排优先级。运营侧还有一个长期存在的诉求：向上汇报校园舆情时，缺少一张能说明“哪个区域、什么情绪、会不会扩散”的图。

| 典型现象 | 现有做法 | 造成的后果 |
|----|----|----|
| 热点突然爆发 | 按时间倒序浏览，靠人工刷新发现 | 从事件发生到管理员知情平均滞后 1—3 小时<sup>\[1\]</sup>，错过最佳回应窗口 |
| 晚高峰流量陡增 | 单体服务 + 单库直写 | 页面超时、发帖失败、互动数据错乱，用户转向微信群 |
| 负面情绪聚集 | 管理员逐条阅读判断 | 无法量化情绪比例，处置顺序凭经验，容易漏掉高风险帖 |
| 舆情汇报与复盘 | 截图拼图 + 手工统计 Excel | 说不清区域分布与扩散趋势，复盘缺少可回溯的数据依据 |

现状问题与业务后果

本系统在常规圈子能力之上引入一块轻量化校园数字孪生沙盘：真实校园被划分为教学楼、宿舍区、食堂、操场、图书馆等独立区块，用户行为按区域归集为热度与情绪信号，实时渲染到沙盘上。它同时解决两个问题——让学生看到“此刻校园里哪里在讨论什么”，让管理员看到“哪块区域正在变热、情绪正在转向”。

<div class="note">

<span class="note__label">标注说明</span>

文中带 <sup>\[1\]</sup> 的滞后区间为产品侧基于校园论坛运营经验的判断，需在立项后用真实后台日志校准；文中所有性能数值为设计目标，不是压测结果；涉及算法准确率的指标标注为待验证项，见第 09 节。

</div>

</div>

<div id="objectives" class="section">

<div class="sec-head">

<span class="sec-kicker">02</span>

## 需求目标

</div>

目标分两层：一层是产品价值，让校园里的讨论可被发现、可被理解、可被复盘；一层是工程指标，系统必须扛得住校园特有的瞬时尖峰，而不是在平时可用、在关键时刻崩掉。

| 维度 | 目标值 | 度量方式 |
|----|----|----|
| 并发承载 | 峰值瞬时 10 万+ 请求，持续 5 分钟不降级 | 全链路压测，网关入口 QPS 与错误率 |
| 列表响应 | P95 ≤200ms，P99 ≤400ms | 服务端埋点统计，按接口维度看板 |
| 孪生推送 | 聚合数据端到端 ≤500ms | 行为产生时间戳到前端渲染时间戳的差值 |
| 服务可用性 | ≥99.95%（月度） | 核心接口成功率 × 时间加权 |
| 缓存命中率 | ≥95% | 热帖、榜单、孪生聚合三类缓存分别统计 |
| 热点发现 | 爆量帖 60 秒内进入热点榜 | 帖子达到阈值时间与上榜时间之差 |
| 舆情定位 | 从打开沙盘到定位热点区块 ≤3 次点击 | 可用性测试任务完成路径 |
| 情绪识别 | 三分类准确率 ≥85%（目标值，待标注数据集验证） | 人工标注测试集，按周抽样复核 |

目标指标与度量方式

产品侧的成功标准更直接：热点事件发生时，管理员打开沙盘就能在十秒内说清三件事——发生在哪个区域、当前情绪偏向哪一侧、过去半小时的热度是加速还是衰减。做不到这三点，数字孪生就只是一个好看的动画。

</div>

<div id="roles" class="section">

<div class="sec-head">

<span class="sec-kicker">03</span>

## 用户角色与核心场景

</div>

系统有四类角色。学生是流量与内容的来源，审核员负责合规，管理员负责态势判断与处置，运维负责系统本身。四类角色看到的是同一套数据的不同切面。

| 角色 | 典型身份 | 核心诉求 | 使用频次 |
|----|----|----|----|
| 学生用户 | 在校本科生、研究生 | 快速发帖吐槽、刷到校园热点、看自己所在区域在讨论什么 | 每日 3—8 次，晚高峰集中 |
| 树洞匿名用户 | 选择匿名发布的学生 | 表达敏感内容时不被识别身份，同时不污染社区 | 按需，考试周与事件期上升 |
| 内容审核员 | 学生会 / 学工助理 | 快速处理待审队列，判定违规并给出理由 | 每日 2—4 次批量处理 |
| 校方管理员 | 宣传部门、学工部门 | 掌握全校舆情态势，定位热点区域，决定是否回应 | 每日 1—2 次，事件期实时 |
| 运维值班 | 信息中心 | 看服务健康度、容量水位、异常告警 | 值班期间持续 |

角色定义与关注点

### 核心使用场景

- **晚高峰刷树洞。**21:40 宿舍熄灯前，学生打开圈子刷最新动态，看到同宿舍楼有人吐槽热水停供，跟帖评论并点赞，该帖在 8 分钟内进入热点榜。
- **管理员看态势。**22:00 管理员打开孪生沙盘，宿舍区区块已变为深色，点击后看到负面占比 21%、热度曲线仍在上升，据此联系后勤确认情况。
- **审核员处置。**审核队列出现一条含人身攻击的树洞，审核员查看 AI 命中规则后驳回并填写理由，帖子转为仅自己可见。
- **大屏演示与复盘。**校园开放日或月度例会，投屏展示沙盘实时热力，按区域回溯过去 24 小时的热度变化曲线。

</div>

<div id="glossary" class="section">

<div class="sec-head">

<span class="sec-kicker">04</span>

## 术语与约定

</div>

以下术语在全文保持一致含义，界面文案也使用同一套说法，避免“圈子/板块”“区块/区域”混用造成理解偏差。

| 术语 | 定义 |
|----|----|
| 圈子 | 内容聚合单元，按主题划分（树洞、校园资讯、生活分享、学习互助），一个帖子只归属一个圈子。 |
| 区块 | 孪生沙盘上的最小地理单元，与真实校园地点一一对应，如“宿舍区”“第三食堂”。帖子发布时绑定一个区块。 |
| 热度值 | 区块在统计窗口内的综合活跃度，取值 0—100，由发布、点赞、评论、转发、浏览加权并按时间衰减计算。 |
| 情绪极性 | 文本被判定为正向、中性、负面三类中的一类，同时输出置信度 0—1。 |
| 风险等级 | L1 正常、L2 关注、L3 预警、L4 紧急，由情绪极性、负面词强度、传播速度共同决定。 |
| 分片刷新 | 孪生数据按区块分组刷新：热点区块高频推送，普通区块批量定时推送，避免全量重算。 |
| 态势推演 | 基于近 30 分钟热度与互动增速，外推未来 30—60 分钟的热度区间，给出扩散风险提示。 |
| 爆量帖 | 单位时间内互动增速超过同区域基线 3 倍，且绝对互动量达到阈值的帖子。 |

术语表

</div>

<div id="functional" class="section">

<div class="sec-head">

<span class="sec-kicker">05</span>

## 功能需求详述

</div>

功能分四块：校园圈子、舆情分析、数字孪生、后台管理。前两块解决“内容从哪来、态势怎么读”，第三块是差异化核心，第四块是运营与运维的操作面。主要功能均配有可点击的原型，原型中的状态与下方文字描述一一对应。

| 模块 | 子功能 | 主要角色 | 优先级 |
|----|----|----|----|
| 5.1 校园圈子 | 动态发布、互动与信息流、用户主页与隐私、内容审核、账号与权限 | 学生、审核员 | P0 |
| 5.2 舆情分析 | 舆情数据统计、情绪智能分析、热点挖掘与榜单 | 管理员、审核员 | P0 |
| 5.3 数字孪生 | 沙盘映射与热力、情绪点位、热点溯源、态势推演 | 管理员、学生 | P0（创新核心） |
| 5.4 后台管理 | 内容管理、数据看板、系统监控 | 管理员、运维 | P1 |

功能模块总览

### <span class="mod-id">5.1</span>校园圈子核心社交

圈子是系统的流量入口，也是舆情数据的唯一来源。设计上要满足两件事：发一条动态的路径足够短，学生在熄灯前用一只手也能完成；每一条内容都带得上“哪个圈子、哪个区域、什么情绪”三个标签，后续分析才有依据。

#### <span class="mod-id">5.1.1</span>动态发布

<div class="proto" proto="compose">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">校园圈 · 发布动态</span> <span class="proto__badge">交互原型 · 可操作</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

校园圈

</div>

<span class="on">首页</span>热点消息我的

<div class="ui-right">

21:42 · 宿舍区

</div>

</div>

<div class="ui-body">

<div class="side-label">

内容

</div>

<a href="#" class="on">发动态</a> [草稿箱 <span style="color:var(--page-text-muted)">2</span>](#) [定时发布](#)

<div class="side-label">

我的

</div>

[我的动态](#) [我的收藏](#) [隐私设置](#)

<div class="ui-main">

<div class="chips" group="circle" style="margin-bottom:10px;">

树洞

校园资讯

生活分享

学习互助

</div>

<div style="display:flex;justify-content:space-between;gap:12px;font-size:11.5px;color:var(--page-text-muted);margin:6px 0 12px;">

<span id="composeHint">支持图文混排，单帖最多 9 张图</span> <span id="composeCount">0</span>/1000

</div>

<div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:10px;">

\+ 添加图片

<div id="imgTray" style="display:flex;gap:6px;flex-wrap:wrap;">

</div>

位置：宿舍区 位置：教学楼 A 位置：第三食堂 位置：图书馆 位置：操场 <span id="anonTag" class="tag">匿名发布</span>

</div>

<div style="display:flex;align-items:center;gap:12px;flex-wrap:wrap;padding:11px 0 0;border-top:1px solid var(--page-border);">

存草稿

定时发布 <span id="timerBox" hidden=""></span>

发布

</div>

</div>

</div>

</div>

</div>

原型说明：输入正文后发布按钮才可用；切换圈子为“树洞”时自动带上匿名标记；开启定时发布后可选择未来时间，发布按钮文案变为“定时发布”。

#### 页面布局

编辑页由四层组成：顶部导航固定圈子入口；左侧栏提供发动态、草稿箱、定时发布三个入口；主区域自上而下是圈子选择、正文输入、图片与位置附件、发布操作区。正文区占据最大视觉权重，附件与操作区在正文下方一行内排布，避免在手机上把发布按钮挤出首屏。

#### 业务逻辑

学生进入编辑页后先选择圈子，默认落在“树洞”。输入正文时系统实时统计字数，上限 1000 字，超出即截断并提示。添加图片最多 9 张，单张压缩到 2MB 以内，上传过程中显示缩略图占位与进度。位置默认读取上一次发布的位置，允许手动切换为五个校园区块之一，这个字段决定帖子归入哪个孪生区块，是后续热力计算的基础，因此不允许留空。选择“树洞”圈子时系统自动将发布身份替换为匿名标识，前端不展示昵称与头像，后端仍保留真实用户 ID 用于风控与追责，但对任何前台接口都不返回。点击发布后进入内容审核流程：机器审核在 1 秒内给出通过或拦截结论，通过则立即出现在信息流，拦截则转入人工复核队列并提示发布者“内容审核中”。草稿保存不触发审核，草稿只对本人可见，最多保留 20 条，超出后按时间淘汰最旧的一条。定时发布允许选择未来 7 天内的任意时间点，到点前可在草稿箱修改或取消，到点后由后台任务自动提交审核并发布。

| 字段     | 类型     | 必填 | 规则                                         |
|----------|----------|------|----------------------------------------------|
| 圈子     | 单选     | 是   | 四选一，默认树洞，发布后不可修改             |
| 正文     | 富文本   | 是   | 1—1000 字，纯图片帖正文可为空但需至少 1 张图 |
| 图片     | 文件     | 否   | 最多 9 张，单张 ≤2MB，支持 jpg/png/webp      |
| 位置     | 单选     | 是   | 五个预设区块，不允许自定义，决定孪生归属     |
| 匿名     | 开关     | 否   | 树洞圈子强制开启，其他圈子可手动开启         |
| 定时时间 | 日期时间 | 否   | 开启定时后必填，范围 10 分钟后至 7 天内      |

发布表单字段规则

#### 状态流转

| 当前状态 | 可执行操作 | 下一状态 | 触发条件 |
|----|----|----|----|
| 草稿 | 编辑、删除、立即发布 | 审核中 | 用户点击发布或定时时间到达 |
| 审核中 | 无（作者可见提示） | 已发布 / 待人工复核 | 机器审核通过 / 命中风险规则 |
| 待人工复核 | 通过、驳回 | 已发布 / 已驳回 | 审核员操作 |
| 已发布 | 作者删除、管理员下架 | 已删除 / 已下架 | 用户主动删除或管理员处置 |

帖子状态

#### 边界与异常

网络中断时正文与已选图片保留在本地，恢复后提示“有未提交的内容”。图片上传失败可单张重试，不阻断正文发布。同一用户在 60 秒内重复提交相同正文，系统按重复发布处理，只保留一条。发布瞬间若该区块聚合服务不可用，帖子仍正常落库与展示，孪生热度在服务恢复后由补偿任务补齐，不因为可视化链路故障影响发帖。

#### <span class="mod-id">5.1.2</span>互动操作与信息流

<div class="proto" proto="feed">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">校园圈 · 信息流</span> <span class="proto__badge">交互原型 · 可点赞 / 评论 / 切换排序</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

校园圈

</div>

<span class="on">首页</span>热点消息我的

<div id="feedClock" class="ui-right">

21:44 更新

</div>

</div>

<div class="ui-main">

<div class="tabs" group="feedTab">

最新

热帖

关注

</div>

<div id="feedList">

<div class="avatar">

匿

</div>

<div>

<div class="post__head">

<span class="post__name">匿名同学</span> <span class="tag tag--neg">负面</span> <span class="tag tag--mute">宿舍区</span> <span class="post__meta">3 分钟前 · 树洞</span>

</div>

3 号楼热水又停了，已经第三天。阿姨说管道在修，但没人知道什么时候好。晚上十点回来连脸都洗不了。

<div class="post__acts">

<span class="ico">△</span> 赞 <span count="126">126</span>

<span class="ico">□</span> 评论 48

<span class="ico">☆</span> 收藏

<span class="ico">→</span> 转发 <span count="31">31</span>

</div>

<div class="cbox">

<div class="clist">

<div class="citem">

**4 号楼同学**：我们这边也是，水压低得可怜。

</div>

<div class="citem">

**后勤小王**：已报修，预计明天下午恢复。

</div>

</div>

</div>

</div>

<div class="avatar">

林

</div>

<div>

<div class="post__head">

<span class="post__name">林小满</span> <span class="tag tag--pos">正向</span> <span class="tag tag--mute">第三食堂</span> <span class="post__meta">8 分钟前 · 生活分享</span>

</div>

二楼新开的砂锅窗口真的可以，12 块一份还送汤，阿姨给的分量很实在。排队大概五分钟，建议错峰。

<div class="post__acts">

<span class="ico">△</span> 赞 <span count="89">89</span>

<span class="ico">□</span> 评论 12

<span class="ico">☆</span> 收藏

<span class="ico">→</span> 转发 <span count="6">6</span>

</div>

<div class="cbox">

<div class="clist">

<div class="citem">

**阿泽**：今晚就去试试。

</div>

</div>

</div>

</div>

<div class="avatar">

周

</div>

<div>

<div class="post__head">

<span class="post__name">周周</span> <span class="tag">中性</span> <span class="tag tag--mute">图书馆</span> <span class="post__meta">15 分钟前 · 学习互助</span>

</div>

图书馆四楼靠窗的位置现在基本要八点前到，期末周人太多了。有没有人组队早上占座，轮流去吃饭。

<div class="post__acts">

<span class="ico">△</span> 赞 <span count="37">37</span>

<span class="ico">□</span> 评论 21

<span class="ico">☆</span> 收藏

<span class="ico">→</span> 转发 <span count="3">3</span>

</div>

<div class="cbox">

<div class="clist">

<div class="citem">

**小唐**：+1，我七点半到。

</div>

</div>

</div>

</div>

</div>

关注的人还没有新动态，去热帖看看校园里正在发生什么。

</div>

</div>

</div>

原型说明：点击“热帖”按热度重排，“关注”只显示已关注作者的动态；点赞与收藏为切换态，转发计数递增；点击评论展开输入框，发送后评论出现在列表末尾。

#### 页面布局

信息流采用单列卡片，每张卡片包含作者信息行、正文、互动栏三部分。作者信息行从左到右是头像、昵称、情绪标签、区块标签、时间与圈子；情绪标签由系统自动生成，用户不可编辑，用颜色区分正向、中性、负面。互动栏固定为点赞、评论、收藏、转发四个动作，评论展开后输入框与已有评论直接嵌在卡片内部，不跳转新页面，减少晚高峰的操作路径。

#### 业务逻辑

信息流提供三种排序。最新按发布时间倒序，用于日常浏览；热帖按热度值倒序，热度由点赞、评论、转发、浏览加权计算并按 30 分钟窗口衰减，保证昨天的爆帖不会长期占位；关注只展示已关注作者的动态，按时间倒序。点赞为切换操作，同一用户对同一帖子只能计一次，重复点击不增加计数。评论支持一级评论与二级回复，回复挂在父评论下并默认折叠，超过 3 条回复显示“展开更多”。收藏进入个人收藏夹，不对外展示收藏数。转发生成一条带引用卡片的新帖，原帖删除后引用卡片显示“原内容已删除”但保留转发记录。所有互动先写入消息队列再异步落库，前端采用乐观更新：点击后立即改变按钮状态与计数，若服务端返回失败则回滚并提示。互动数据同时向孪生聚合服务投递一条区域事件，用于热度计算，这条链路失败不影响用户侧的互动结果。

| 行为 | 是否可撤销       | 计数规则                                  | 对热度贡献 |
|------|------------------|-------------------------------------------|------------|
| 点赞 | 是               | 按用户去重，取消后减 1                    | 1 分       |
| 评论 | 可删除自己的评论 | 每条一级评论计 1，回复计 0.5              | 3 分       |
| 转发 | 可删除           | 每次转发计 1，同一用户 24 小时内只计 1 次 | 5 分       |
| 收藏 | 是               | 不公开计数                                | 0.5 分     |
| 浏览 | 不可撤销         | 同一用户 10 分钟内只计 1 次               | 0.05 分    |

互动行为规则

#### 边界与异常

点赞请求在高峰期可能被限流，此时按钮进入 800ms 的加载态，超时后回滚并提示“稍后再试”，不出现计数与按钮状态不一致的情况。同一帖子被大量用户同时点赞时，计数以服务端聚合结果为准，前端每 5 秒同步一次。帖子被删除后，正在浏览的用户下拉刷新即消失，评论接口返回“内容不存在”。关注流为空时展示引导文案，不展示空白页。

#### <span class="mod-id">5.1.3</span>用户主页与隐私设置

<div class="proto" proto="profile">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">校园圈 · 个人主页 / 隐私设置</span> <span class="proto__badge">交互原型 · 可操作</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

校园圈

</div>

首页热点消息<span class="on">我的</span>

<div class="ui-right">

已实名认证

</div>

</div>

<div class="ui-main">

<div style="display:flex;gap:14px;align-items:center;flex-wrap:wrap;padding-bottom:14px;border-bottom:1px solid var(--page-border);">

<div class="avatar" style="width:52px;height:52px;font-size:16px;">

林

</div>

<div style="flex:1;min-width:160px;">

<div style="font-size:15px;font-weight:700;">

林小满

</div>

<div style="font-size:12px;color:var(--page-text-muted);">

计算机学院 · 2024 级 · 常在第三食堂出没

</div>

<div style="display:flex;gap:16px;font-size:12px;color:var(--page-text-secondary);margin-top:4px;">

**38** 动态**126** 关注**412** 粉丝**2,860** 获赞

</div>

</div>

编辑资料

</div>

<div class="tabs" group="profileTab" style="margin-top:12px;">

我的动态

收藏

草稿 2

隐私设置

</div>

<div id="privacyPanel" style="display:grid;gap:2px;">

<div style="display:flex;align-items:center;gap:12px;padding:9px 0;border-bottom:1px solid var(--page-border);">

<div style="flex:1;">

<div style="font-weight:600;">

允许陌生人查看我的动态

</div>

<div style="font-size:11.5px;color:var(--page-text-muted);">

关闭后仅粉丝可见，已发布内容不受影响

</div>

</div>

</div>

<div style="display:flex;align-items:center;gap:12px;padding:9px 0;border-bottom:1px solid var(--page-border);">

<div style="flex:1;">

<div style="font-weight:600;">

在动态中显示我的位置

</div>

<div style="font-size:11.5px;color:var(--page-text-muted);">

关闭后仍计入区域热度，但不展示具体区块

</div>

</div>

</div>

<div style="display:flex;align-items:center;gap:12px;padding:9px 0;border-bottom:1px solid var(--page-border);">

<div style="flex:1;">

<div style="font-weight:600;">

允许通过昵称被搜索

</div>

<div style="font-size:11.5px;color:var(--page-text-muted);">

关闭后只能通过主页链接进入

</div>

</div>

</div>

<div style="display:flex;align-items:center;gap:12px;padding:9px 0;">

<div style="flex:1;">

<div style="font-weight:600;">

默认匿名发布

</div>

<div style="font-size:11.5px;color:var(--page-text-muted);">

仅对树洞圈子生效

</div>

</div>

</div>

</div>

<div style="display:flex;justify-content:flex-end;gap:8px;margin-top:14px;">

恢复默认

保存设置

</div>

</div>

</div>

</div>

原型说明：开关即时切换视觉状态，点击“保存设置”后才提交，未保存时离开页面会提示；点击“恢复默认”回到初始四项配置。

#### 页面布局与业务逻辑

个人主页分三块：顶部身份卡展示头像、昵称、院系年级、常驻区域与四项统计；中部为内容分区标签，包含我的动态、收藏、草稿、隐私设置；下部为对应内容。身份卡中的院系与年级来自校园统一身份认证，用户不可自行修改，昵称与头像可以。我的动态支持按圈子筛选与批量删除，删除为软删除，30 天内可在回收站恢复。隐私设置的四项开关中，“允许陌生人查看动态”关闭后，非粉丝访问主页只看到动态数量；关闭“显示位置”后，帖子仍参与所属区块的热度计算，因为发布时选择的区块属于内容属性，但前台不展示区块标签，避免用户因隐私顾虑而回避真实位置，进而让热力数据失真。所有隐私变更只影响后续展示，不做历史内容回溯修改。

| 设置项             | 默认值 | 关闭后的影响                           |
|--------------------|--------|----------------------------------------|
| 允许陌生人查看动态 | 开启   | 非粉丝仅可见动态总数，不可见正文与图片 |
| 显示位置           | 关闭   | 前台隐藏区块标签，热度计算不受影响     |
| 允许被搜索         | 开启   | 昵称搜索结果中不出现该用户             |
| 默认匿名发布       | 关闭   | 仅改变树洞发帖的默认身份，可单帖覆盖   |

隐私设置项与影响范围

#### <span class="mod-id">5.1.4</span>内容审核

<div class="proto" proto="review">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">审核工作台 · 待复核队列</span> <span class="proto__badge">交互原型 · 可通过 / 驳回</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

审核工作台

</div>

<span class="on">待复核 **3**</span>已通过已驳回规则库

<div class="ui-right">

今日已处理 42 条

</div>

</div>

<div style="display:grid;grid-template-columns:1fr 1.15fr;min-height:330px;">

<div id="queueList" style="border-right:1px solid var(--page-border);">

<div class="qitem" data-id="1" style="padding:11px 14px;border-bottom:1px solid var(--page-border);cursor:pointer;background:var(--page-brand-soft);">

<div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin-bottom:3px;">

<span class="tag tag--neg">L3 预警</span><span class="tag tag--mute">树洞</span> <span style="margin-left:auto;font-size:11px;color:var(--page-text-muted);">21:39</span>

</div>

<div style="font-size:12.5px;line-height:1.6;">

3 号楼热水又停了，已经第三天，后勤到底在干什么……

</div>

<div style="font-size:11px;color:var(--page-text-muted);margin-top:3px;">

命中：人身攻击（疑似）· 置信度 0.71

</div>

</div>

<div class="qitem" data-id="2" style="padding:11px 14px;border-bottom:1px solid var(--page-border);cursor:pointer;">

<div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin-bottom:3px;">

<span class="tag tag--warn">L2 关注</span><span class="tag tag--mute">校园资讯</span> <span style="margin-left:auto;font-size:11px;color:var(--page-text-muted);">21:31</span>

</div>

<div style="font-size:12.5px;line-height:1.6;">

听说下周三开始查寝，具体通知还没出，有知道的吗。

</div>

<div style="font-size:11px;color:var(--page-text-muted);margin-top:3px;">

命中：未经证实信息 · 置信度 0.58

</div>

</div>

<div class="qitem" data-id="3" style="padding:11px 14px;border-bottom:1px solid var(--page-border);cursor:pointer;">

<div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin-bottom:3px;">

<span class="tag tag--warn">L2 关注</span><span class="tag tag--mute">生活分享</span> <span style="margin-left:auto;font-size:11px;color:var(--page-text-muted);">21:18</span>

</div>

<div style="font-size:12.5px;line-height:1.6;">

出二手电动车，九成新，有意私聊，价格好商量。

</div>

<div style="font-size:11px;color:var(--page-text-muted);margin-top:3px;">

命中：站外引流 · 置信度 0.66

</div>

</div>

</div>

<div id="reviewDetail" style="padding:14px 16px;">

<div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:8px;">

<span class="tag tag--neg">L3 预警</span><span class="tag tag--mute">树洞</span><span class="tag">宿舍区</span>

</div>

3 号楼热水又停了，已经第三天。阿姨说管道在修，但没人知道什么时候好。晚上十点回来连脸都洗不了，后勤到底在干什么，是不是要等我们集体感冒才管。

<div style="background:var(--page-surface);border-radius:8px;padding:9px 11px;font-size:11.5px;color:var(--page-text-secondary);line-height:1.65;margin-bottom:12px;">

机器结论：内容主体为生活诉求，末尾一句含指向性质问，判定为“疑似人身攻击”，置信度 0.71，未达自动拦截阈值，转人工复核。

</div>

驳回原因 请选择（通过时可留空） 人身攻击 / 辱骂 未经证实的传言 广告与站外引流 涉及隐私信息

<div style="display:flex;gap:8px;flex-wrap:wrap;">

通过并发布

驳回

稍后处理

</div>

</div>

</div>

</div>

</div>

原型说明：左侧切换条目，右侧展示详情与处置区；通过或驳回后该条从队列移除，队列计数同步更新；驳回时必须选择原因。

#### 页面布局与业务逻辑

审核工作台采用左右分栏：左侧为待复核队列，按风险等级与时间排序，每条显示风险等级、圈子、内容摘要、命中规则与置信度；右侧为详情与处置区，展示完整正文、图片、机器结论、历史处置记录以及操作按钮。机器审核负责第一道过滤，命中明确违规词库的内容直接拦截并通知作者，命中疑似规则的内容进入人工队列，置信度低于 0.5 的直接放行以减少误伤。人工处置有三种结果：通过并发布、驳回、下架。通过后内容立即进入信息流；驳回后内容仅作者可见，作者可申诉一次，申诉进入复审队列；下架用于已发布内容的追责处理，下架后原帖保留在后台供取证，前台显示“内容已下架”。审核员每次处置必须留下原因，原因选项与规则库对应，便于后续统计哪类规则误判率高。审核操作本身也写入操作日志，包含操作人、时间、内容 ID 与处置结果。

| 等级 | 判定条件 | 系统动作 | 人工介入 |
|----|----|----|----|
| L1 正常 | 无规则命中，情绪中性或正向 | 直接发布 | 无需 |
| L2 关注 | 命中弱规则，或负面情绪但无攻击对象 | 发布，标记待观察 | 抽样复核 |
| L3 预警 | 命中疑似违规规则，置信度 0.5—0.8 | 暂不发布，进入队列 | 必须复核 |
| L4 紧急 | 命中明确违规词库，或涉及人身安全、群体性事件 | 直接拦截，通知管理员 | 立即处置 |

风险等级与处置策略

审核链路与发帖链路解耦：机器审核超时 2 秒未返回时，内容先进入“审核中”状态并展示给作者本人，后台继续判定，避免审核服务抖动导致发帖失败。图片审核与文本审核并行，任一命中即进入人工队列。

#### <span class="mod-id">5.1.5</span>账号与权限

系统不开放校外注册，账号来源只有一个：校园统一身份认证。学生首次登录使用学号与统一身份认证口令完成绑定，绑定后生成站内账号，此后可保持统一认证登录，也可设置站内独立口令作为备用方式。教职工账号由信息中心统一开通，不经过学生注册流程。这样做的目的是保证“一个学号一个账号”，避免匿名社区出现批量小号刷量。

账号状态分五种：待激活、正常、禁言、封禁、已注销。禁言只限制发帖与评论，仍可浏览与点赞；封禁同时限制登录，仅用于涉及人身安全、违法内容或恶意刷量的情形；注销进入 7 天冷静期，期间可撤销，期满后账号去标识化，历史内容保留但不再关联真实身份，统计口径不受影响。

| 状态 | 可登录 | 可发布 / 评论 | 进入条件 | 退出条件 |
|----|----|----|----|----|
| 待激活 | 是 | 否 | 首次统一认证通过，未完成资料确认 | 确认昵称与院系后转正常 |
| 正常 | 是 | 是 | 完成激活 | 违规处置或主动注销 |
| 禁言 | 是 | 否 | 审核员判定违规，可选 1 / 7 / 30 天 | 到期自动解除或申诉通过 |
| 封禁 | 否 | 否 | 严重违规，需管理员二次确认并填写理由 | 人工复核解封 |
| 已注销 | 否 | 否 | 用户主动申请，7 天冷静期结束 | 不可恢复 |

账号状态与权限

权限按角色而非按人配置：学生只能操作自己的内容；审核员可处置内容但看不到手机号等隐私字段；管理员可配置区块、导出报表；运维只能看服务指标，看不到正文。所有越权请求在网关层拦截并记录，前端隐藏入口只作为体验优化，不作为安全边界。登录态采用短期令牌加刷新令牌，注销、导出、批量删除等敏感操作需要二次认证。

</div>

<div id="analytics" class="section">

### <span class="mod-id">5.2</span>校园舆情数据分析

分析模块回答三个问题：现在有多少人在说、说的是什么情绪、哪一条正在变热。三个问题对应统计、情绪、热点三块能力，数据来源统一为帖子与互动的行为流，口径在后台固定，不随页面变化。

#### <span class="mod-id">5.2.1</span>舆情数据统计

<div class="proto" proto="stats">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">舆情看板 · 数据统计</span> <span class="proto__badge">交互原型 · 切换时间范围</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

舆情中心

</div>

<span class="on">数据概览</span>情绪分析热点榜单孪生沙盘

<div class="ui-right">

数据延迟 12s

</div>

</div>

<div class="ui-main">

<div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:14px;">

<div class="chips" group="statRange">

今日

近 7 天

近 30 天

</div>

全部区域 宿舍区 教学楼 A 第三食堂 图书馆 操场 <span style="margin-left:auto;font-size:11.5px;color:var(--page-text-muted);">口径：发布量含转发生成的内容</span>

</div>

<div class="kpi-grid" style="margin-top:0;">

<div class="kpi">

<div class="kpi__label">

发布量

</div>

<div id="kPosts" class="kpi__value">

3,482

</div>

<div class="kpi__note">

较昨日 <span style="color:var(--positive)">+18.4%</span>

</div>

</div>

<div class="kpi">

<div class="kpi__label">

浏览量

</div>

<div id="kViews" class="kpi__value">

128.6万

</div>

<div class="kpi__note">

较昨日 <span style="color:var(--positive)">+22.1%</span>

</div>

</div>

<div class="kpi">

<div class="kpi__label">

互动量

</div>

<div id="kActs" class="kpi__value">

9.7万

</div>

<div class="kpi__note">

点赞 + 评论 + 收藏

</div>

</div>

<div class="kpi">

<div class="kpi__label">

转发量

</div>

<div id="kShares" class="kpi__value">

1.2万

</div>

<div class="kpi__note">

较昨日 <span style="color:var(--negative)">-3.6%</span>

</div>

</div>

</div>

<div class="figure" style="margin:14px 0 16px;">

<div class="figure__title">

分时发帖量（24 小时）

</div>

<div id="statBars" class="bars" style="display:flex;align-items:flex-end;gap:3px;height:132px;border-bottom:1px solid var(--page-border);padding-top:6px;">

</div>

<div style="display:flex;justify-content:space-between;font-size:10px;color:var(--chart-axis);margin-top:4px;">

00040812162023

</div>

21:00—22:00 为全天峰值，与晚自习结束时间吻合；午间次峰出现在 12:00 前后。

</div>

| 区块     | 发布量 | 互动量 | 热度值 | 环比   |
|----------|--------|--------|--------|--------|
| 宿舍区   | 1,186  | 4.2 万 | **92** | +34.2% |
| 教学楼 A | 864    | 2.6 万 | **68** | +6.1%  |
| 第三食堂 | 612    | 1.8 万 | **55** | -2.4%  |
| 图书馆   | 528    | 1.1 万 | **42** | +1.8%  |
| 操场     | 292    | 0.4 万 | **24** | -8.7%  |

区域热度排行（同一统计窗口） {style="margin-bottom:0;"}

</div>

</div>

</div>

原型说明：切换“今日 / 近 7 天 / 近 30 天”会同时刷新 KPI 与分时柱状图；区域筛选只作用于当前页的表格与图表，不影响全局口径。

#### 页面布局

看板自上而下分四段：筛选条、KPI 指标行、分时趋势图、区域排行表。筛选条固定在顶部，包含时间范围与区域两个维度；KPI 行固定四张卡，分别是发布量、浏览量、互动量、转发量，每张卡带环比；趋势图默认展示 24 小时分时数据，鼠标悬停显示该小时的具体数值；区域排行表按热度值倒序，展示发布量、互动量、热度值与环比四个指标。

#### 业务逻辑

统计口径在系统内固定：发布量包含原创帖与转发生成的帖子，不含草稿与被驳回内容；浏览量按去重用户计，同一用户 10 分钟内重复浏览只计一次；互动量为点赞、评论、收藏之和，转发单列；环比的计算基准是上一周期的同长度窗口，例如“今日”对比昨日同一时段，而不是对比昨天全天，避免早晚高峰造成的失真。数据链路是行为事件先进消息队列，由聚合任务按分钟粒度汇总成时序数据，页面读取聚合结果而不是实时扫表，因此页面上标注“数据延迟 12s”属于正常现象，不视为故障。区域维度来自帖子发布时绑定的区块，帖子被移动或删除后，历史统计不回滚，保证报表可复现。报表支持导出 CSV，导出内容与当前筛选条件一致，导出任务异步执行，完成后在消息中心通知。

| 指标 | 定义 | 去重规则 | 更新频率 |
|----|----|----|----|
| 发布量 | 审核通过并进入信息流的帖子数 | 不适用 | 每分钟 |
| 浏览量 | 帖子详情被打开的次数 | 同一用户 10 分钟一次 | 每分钟 |
| 互动量 | 点赞 + 评论 + 收藏 | 点赞按用户去重 | 每分钟 |
| 转发量 | 转发动作次数 | 同一用户 24 小时一次 | 每分钟 |
| 热度值 | 区块综合活跃度，0—100 | 按区块聚合 | 热点区块 5 秒，普通区块 30 秒 |

统计指标定义

#### <span class="mod-id">5.2.2</span>情绪智能分析

<div class="proto" proto="sentiment">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">舆情中心 · 情绪分析</span> <span class="proto__badge">交互原型 · 点击条目查看依据</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

舆情中心

</div>

数据概览<span class="on">情绪分析</span>热点榜单孪生沙盘

<div class="ui-right">

近 24 小时 · 3,482 条

</div>

</div>

<div class="ui-main">

<div style="display:grid;grid-template-columns:190px 1fr;gap:18px;align-items:center;">

<div style="text-align:center;">

![](data:image/svg+xml;base64,PHN2ZyB2aWV3Ym94PSIwIDAgMTQwIDE0MCIgc3R5bGU9IndpZHRoOjEwMCU7bWF4LXdpZHRoOjE3MHB4O2hlaWdodDphdXRvOyIgcm9sZT0iaW1nIiBhcmlhLWxhYmVsPSLmg4Xnu6rliIbluIPnjq/lvaLlm77vvJrmraPlkJEgNjIl77yM5Lit5oCnIDI4Je+8jOi0n+mdoiAxMCUiPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjcwIiBjeT0iNzAiIHI9IjU0IiBmaWxsPSJub25lIiBzdHJva2U9IiNFREY0RjEiIHN0cm9rZS13aWR0aD0iMTgiPjwvY2lyY2xlPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjcwIiBjeT0iNzAiIHI9IjU0IiBmaWxsPSJub25lIiBzdHJva2U9IiMzN0IyNEQiIHN0cm9rZS13aWR0aD0iMTgiIHN0cm9rZS1kYXNoYXJyYXk9IjIxMC40IDMzOS4zIiB0cmFuc2Zvcm09InJvdGF0ZSgtOTAgNzAgNzApIj48L2NpcmNsZT4KICAgICAgICAgICAgICA8Y2lyY2xlIGN4PSI3MCIgY3k9IjcwIiByPSI1NCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjOTNBNUEwIiBzdHJva2Utd2lkdGg9IjE4IiBzdHJva2UtZGFzaGFycmF5PSI5NS4wIDMzOS4zIiBzdHJva2UtZGFzaG9mZnNldD0iLTIxMC40IiB0cmFuc2Zvcm09InJvdGF0ZSgtOTAgNzAgNzApIj48L2NpcmNsZT4KICAgICAgICAgICAgICA8Y2lyY2xlIGN4PSI3MCIgY3k9IjcwIiByPSI1NCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjRjAzRTNFIiBzdHJva2Utd2lkdGg9IjE4IiBzdHJva2UtZGFzaGFycmF5PSIzMy45IDMzOS4zIiBzdHJva2UtZGFzaG9mZnNldD0iLTMwNS40IiB0cmFuc2Zvcm09InJvdGF0ZSgtOTAgNzAgNzApIj48L2NpcmNsZT4KICAgICAgICAgICAgICA8dGV4dCB4PSI3MCIgeT0iNjYiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MjBweDtmb250LXdlaWdodDo3MDA7ZmlsbDojMTYyMTFFOyI+NjIlPC90ZXh0PgogICAgICAgICAgICAgIDx0ZXh0IHg9IjcwIiB5PSI4NCIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZTo5cHg7ZmlsbDojNjY3QTc0OyI+5q2j5ZCR5Y2g5q+UPC90ZXh0PgogICAgICAgICAgICA8L3N2Zz4=)

<div class="legend" style="justify-content:center;margin-top:6px;">

正向 62% 中性 28% 负面 10%

</div>

</div>

<div>

<div style="font-size:12.5px;color:var(--page-text-muted);margin-bottom:8px;">

按区域看，宿舍区负面占比最高，是当前唯一超过 20% 的区块。

</div>

<div class="sent-row" sent="1" style="padding:8px 10px;border:1px solid var(--page-border);border-radius:8px;margin-bottom:6px;cursor:pointer;">

<div style="display:flex;align-items:center;gap:8px;font-size:12.5px;">

**宿舍区**<span class="tag tag--neg">负面 21%</span><span style="margin-left:auto;color:var(--page-text-muted);font-size:11.5px;">486 条</span>

</div>

<div class="sbar">

</div>

</div>

<div class="sent-row" sent="2" style="padding:8px 10px;border:1px solid var(--page-border);border-radius:8px;margin-bottom:6px;cursor:pointer;">

<div style="display:flex;align-items:center;gap:8px;font-size:12.5px;">

**第三食堂**<span class="tag tag--warn">负面 14%</span><span style="margin-left:auto;color:var(--page-text-muted);font-size:11.5px;">268 条</span>

</div>

<div class="sbar">

</div>

</div>

<div class="sent-row" sent="3" style="padding:8px 10px;border:1px solid var(--page-border);border-radius:8px;cursor:pointer;">

<div style="display:flex;align-items:center;gap:8px;font-size:12.5px;">

**教学楼 A**<span class="tag tag--pos">负面 9%</span><span style="margin-left:auto;color:var(--page-text-muted);font-size:11.5px;">312 条</span>

</div>

<div class="sbar">

</div>

</div>

</div>

</div>

<div style="margin-top:14px;border-top:1px solid var(--page-border);padding-top:12px;">

<div style="font-size:12.5px;font-weight:600;margin-bottom:6px;">

待关注内容（负面 + 高传播）

</div>

<div class="sent-item" detail="诉求型负面：对后勤响应速度不满，未指向具体个人，建议按 L2 处理，由后勤口径回应即可。" style="display:flex;gap:8px;align-items:center;padding:8px 0;border-bottom:1px solid var(--page-border);cursor:pointer;font-size:12.5px;">

<span class="tag tag--neg">负面 0.86</span><span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">3 号楼热水停了三天，没人给个说法</span><span class="tag tag--warn">L3</span>

</div>

<div class="sent-item" detail="价格类负面：情绪明确但传播范围集中在食堂相关帖子，扩散风险低，建议 L2 关注并准备统一答复。" style="display:flex;gap:8px;align-items:center;padding:8px 0;border-bottom:1px solid var(--page-border);cursor:pointer;font-size:12.5px;">

<span class="tag tag--neg">负面 0.79</span><span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">二楼窗口涨价了，分量还变少了</span><span class="tag tag--warn">L2</span>

</div>

<div class="sent-item" detail="中性偏负：信息求证型内容，暂不构成风险，但若出现官方通知需及时同步，避免传言扩散。" style="display:flex;gap:8px;align-items:center;padding:8px 0;cursor:pointer;font-size:12.5px;">

<span class="tag">中性 0.64</span><span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">听说下周三开始查寝，有知道的吗</span><span class="tag">L1</span>

</div>

<div id="sentDetail" class="twin-hint" hidden="">

</div>

</div>

</div>

</div>

</div>

原型说明：点击待关注条目展开分析依据；区域条形图按正向、中性、负面三段堆叠，点击某区域可跳转到该区域的热点列表。

#### 页面布局与业务逻辑

情绪分析页左侧是整体分布环形图，右侧是区域情绪对比，底部是待关注内容列表。环形图展示近 24 小时全部内容的情绪占比；区域对比用堆叠条展示每个区块的正向、中性、负面比例，条越长代表该区域内容量越大，负面段越宽代表风险越集中；待关注列表只收录负面情绪且传播速度超过基线的帖子，按风险等级排序。点击任一区域或条目，下方展开该对象的分析依据，包括命中的情绪词、判定置信度、建议处置等级。

情绪判定采用三分类模型，输出极性与置信度。置信度低于 0.6 的内容统一归为中性，不做强判，避免误伤正常的吐槽与调侃。风险等级在情绪基础上叠加两个因子：是否包含明确攻击对象、单位时间互动增速。含明确攻击对象且增速超过同区域基线 3 倍的内容直接进入 L3 以上；仅有负面情绪但属于诉求表达的内容停留在 L2，交由对应部门回应即可。模型对校园语境有专门优化，例如“卷”“寄”“破防”这类词在校园语境下多为中性调侃，不应判为负面，这类词的判定结果需要人工抽样校验并回流到词表。所有判定结果保留原始文本与模型版本号，便于事后复核与模型迭代对比。

| 情绪极性 | 附加条件                         | 风险等级 | 建议动作                 |
|----------|----------------------------------|----------|--------------------------|
| 正向     | —                                | L1       | 无需处理，可作为正面素材 |
| 中性     | 置信度 \< 0.6                    | L1       | 不干预，纳入统计         |
| 负面     | 无明确对象，增速正常             | L2       | 关注，准备统一口径       |
| 负面     | 有明确对象或增速 ≥3 倍基线       | L3       | 预警，通知对应部门       |
| 负面     | 涉及人身安全、群体事件、明确违规 | L4       | 立即处置并上报           |

情绪与风险等级映射

#### <span class="mod-id">5.2.3</span>热点挖掘与榜单

<div class="proto" proto="hot">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">舆情中心 · 热点榜单</span> <span class="proto__badge">交互原型 · 点击展开事件</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

舆情中心

</div>

数据概览情绪分析<span class="on">热点榜单</span>孪生沙盘

<div class="ui-right">

每 60 秒刷新

</div>

</div>

<div class="ui-main">

<div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:10px;">

<div class="chips" group="hotRange">

实时

近 1 小时

近 24 小时

</div>

<span style="margin-left:auto;font-size:11.5px;color:var(--page-text-muted);">爆量判定：增速 ≥3 倍基线</span>

</div>

<div id="hotList">

<div class="hot-item" hot="1" style="padding:10px 0;border-bottom:1px solid var(--page-border);cursor:pointer;">

<div style="display:flex;align-items:center;gap:10px;">

<span style="width:18px;font-size:15px;font-weight:700;color:var(--danger);font-variant-numeric:tabular-nums;">1</span>

<div style="flex:1;min-width:0;">

<div style="font-size:13px;font-weight:600;margin-bottom:3px;">

宿舍区 3 号楼热水停供

</div>

<div style="display:flex;align-items:center;gap:8px;font-size:11.5px;color:var(--page-text-muted);">

<span class="tag tag--mute">宿舍区</span>486 条讨论<span style="color:var(--negative)">+312%</span>

</div>

<div style="height:5px;background:var(--page-surface);border-radius:3px;margin-top:6px;overflow:hidden;">

</div>

</div>

<div style="text-align:right;flex:none;">

<div style="font-size:16px;font-weight:700;font-variant-numeric:tabular-nums;">

96

</div>

<div style="font-size:10.5px;color:var(--page-text-muted);">

热度

</div>

</div>

</div>

<div class="hot-detail" hidden="" style="font-size:12px;color:var(--page-text-secondary);background:var(--page-surface);border-radius:8px;padding:9px 11px;margin-top:8px;line-height:1.7;">

首次出现 21:26，21:38 进入榜单，当前仍以每分钟约 18 条的速度增长。负面占比 21%，主要诉求集中在恢复时间不明确。关联区块：宿舍区；建议处置：L3，通知后勤并准备统一回复。

</div>

</div>

<div class="hot-item" hot="2" style="padding:10px 0;border-bottom:1px solid var(--page-border);cursor:pointer;">

<div style="display:flex;align-items:center;gap:10px;">

<span style="width:18px;font-size:15px;font-weight:700;color:var(--warning);font-variant-numeric:tabular-nums;">2</span>

<div style="flex:1;min-width:0;">

<div style="font-size:13px;font-weight:600;margin-bottom:3px;">

第三食堂窗口调价讨论

</div>

<div style="display:flex;align-items:center;gap:8px;font-size:11.5px;color:var(--page-text-muted);">

<span class="tag tag--mute">第三食堂</span>268 条讨论<span style="color:var(--negative)">+86%</span>

</div>

<div style="height:5px;background:var(--page-surface);border-radius:3px;margin-top:6px;overflow:hidden;">

</div>

</div>

<div style="text-align:right;flex:none;">

<div style="font-size:16px;font-weight:700;font-variant-numeric:tabular-nums;">

72

</div>

<div style="font-size:10.5px;color:var(--page-text-muted);">

热度

</div>

</div>

</div>

<div class="hot-detail" hidden="" style="font-size:12px;color:var(--page-text-secondary);background:var(--page-surface);border-radius:8px;padding:9px 11px;margin-top:8px;line-height:1.7;">

价格类讨论，情绪以抱怨为主但无攻击对象，传播集中在食堂相关帖子。当前热度增速已放缓，建议 L2 关注。

</div>

</div>

<div class="hot-item" hot="3" style="padding:10px 0;border-bottom:1px solid var(--page-border);cursor:pointer;">

<div style="display:flex;align-items:center;gap:10px;">

<span style="width:18px;font-size:15px;font-weight:700;color:var(--page-text-muted);font-variant-numeric:tabular-nums;">3</span>

<div style="flex:1;min-width:0;">

<div style="font-size:13px;font-weight:600;margin-bottom:3px;">

期末周图书馆占座攻略

</div>

<div style="display:flex;align-items:center;gap:8px;font-size:11.5px;color:var(--page-text-muted);">

<span class="tag tag--mute">图书馆</span>154 条讨论<span style="color:var(--positive)">+42%</span>

</div>

<div style="height:5px;background:var(--page-surface);border-radius:3px;margin-top:6px;overflow:hidden;">

</div>

</div>

<div style="text-align:right;flex:none;">

<div style="font-size:16px;font-weight:700;font-variant-numeric:tabular-nums;">

54

</div>

<div style="font-size:10.5px;color:var(--page-text-muted);">

热度

</div>

</div>

</div>

<div class="hot-detail" hidden="" style="font-size:12px;color:var(--page-text-secondary);background:var(--page-surface);border-radius:8px;padding:9px 11px;margin-top:8px;line-height:1.7;">

正向内容为主，可作为校园生活类选题。无需处置。

</div>

</div>

<div class="hot-item" hot="4" style="padding:10px 0;cursor:pointer;">

<div style="display:flex;align-items:center;gap:10px;">

<span style="width:18px;font-size:15px;font-weight:700;color:var(--page-text-muted);font-variant-numeric:tabular-nums;">4</span>

<div style="flex:1;min-width:0;">

<div style="font-size:13px;font-weight:600;margin-bottom:3px;">

教学楼 A 空调温度争议

</div>

<div style="display:flex;align-items:center;gap:8px;font-size:11.5px;color:var(--page-text-muted);">

<span class="tag tag--mute">教学楼 A</span>96 条讨论<span style="color:var(--positive)">+18%</span>

</div>

<div style="height:5px;background:var(--page-surface);border-radius:3px;margin-top:6px;overflow:hidden;">

</div>

</div>

<div style="text-align:right;flex:none;">

<div style="font-size:16px;font-weight:700;font-variant-numeric:tabular-nums;">

32

</div>

<div style="font-size:10.5px;color:var(--page-text-muted);">

热度

</div>

</div>

</div>

<div class="hot-detail" hidden="" style="font-size:12px;color:var(--page-text-secondary);background:var(--page-surface);border-radius:8px;padding:9px 11px;margin-top:8px;line-height:1.7;">

尚未达到爆量阈值，处于观察期。若增速继续上升，将在下一轮刷新时进入前三。

</div>

</div>

</div>

</div>

</div>

</div>

原型说明：点击任一榜单条目展开事件摘要；热度条长度与热度值对应，榜单按热度倒序，每 60 秒自动刷新一次。

#### 页面布局与业务逻辑

榜单采用列表而非卡片瀑布，一屏可看到四条以上，符合管理员在事件期快速扫读的需求。每条包含排名、标题、所属区块、讨论量、增速、热度条与热度值。前三名的排名数字使用语义色区分，其余使用中性色，避免整页过于花哨。点击条目就地展开事件摘要，摘要包含首次出现时间、上榜时间、当前增速、情绪构成、建议处置等级，管理员不需要跳到别的页面就能做出初步判断。

热点识别采用“双阈值 + 冷却”机制。第一条阈值是增速：帖子在 5 分钟窗口内的互动增量超过该区块过去 7 天同时段均值的 3 倍；第二条阈值是绝对量：互动总数达到 50 以上，避免小样本造成的假热点。两条同时满足才进入候选池。冷却机制用于防止同一事件被多条帖子重复占榜：同一区块、相似文本的候选帖在 30 分钟内合并为一个事件，热度取合并后的总量。榜单排序按热度值，热度值由互动量、增速、情绪风险三个维度加权，负面高风险事件在同等热度下优先展示，因为它更需要被看到。榜单每 60 秒重算一次，重算不阻塞页面，前端通过长轮询或推送拿到最新结果。

| 参数       | 取值      | 说明                            |
|------------|-----------|---------------------------------|
| 统计窗口   | 5 分钟    | 滚动窗口，每 60 秒计算一次      |
| 增速阈值   | ≥3 倍基线 | 基线为同区块过去 7 天同时段均值 |
| 绝对量阈值 | 互动 ≥50  | 点赞、评论、转发加权后          |
| 事件合并   | 30 分钟   | 同区块相似文本合并为同一事件    |
| 榜单容量   | 前 20 条  | 页面默认展示前 4 条，可展开     |

热点判定参数

榜单与沙盘共用同一份热点事件数据，管理员在榜单里点开某条事件后，可以直接跳转到孪生沙盘中对应区块，两处不重复计算，避免出现“榜单第一但沙盘不热”的口径冲突。

</div>

<div id="twin-module" class="section">

### <span class="mod-id">5.3</span>数字孪生可视化

孪生沙盘不是一张装饰性的三维地图，而是舆情数据的空间索引。它把“哪条帖子在热”转换成“哪块区域在热”，让管理员在看数据之前先看到形状：哪个区块颜色变深、哪个区块有红点在闪、热度是在爬坡还是在退潮。

<div class="proto" proto="twin">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">孪生沙盘 · 实时态势</span> <span class="proto__badge">交互原型 · 点击区块 / 切换图层 / 态势推演</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

孪生沙盘

</div>

数据概览情绪分析热点榜单<span class="on">孪生沙盘</span>

<div class="ui-right">

<span style="color:var(--positive)">●</span> 实时同步 · <span id="twinTick">2 秒前更新</span>

</div>

</div>

<div class="twin">

<div class="twin__map">

<div style="display:flex;gap:6px;padding:8px 8px 0;position:relative;z-index:2;">

热力图层

情绪图层

双图层

</div>

![](data:image/svg+xml;base64,PHN2ZyB2aWV3Ym94PSIwIDAgNTYwIDMzMCIgc3R5bGU9IndpZHRoOjEwMCU7aGVpZ2h0OmF1dG87ZGlzcGxheTpibG9jazsiIHJvbGU9ImltZyIgYXJpYS1sYWJlbD0i6L276YeP5YyW5qCh5Zut5a2q55Sf5rKZ55uY77yM5LqU5Liq5Yy65Z2X5oyJ54Ot5bqm552A6ImyIj4KICAgICAgICAgICAgPGVsbGlwc2UgY3g9IjI4NSIgY3k9IjMwMCIgcng9IjI0NSIgcnk9IjI2IiBmaWxsPSJyZ2JhKDE0LDE1OSwxMTgsLjA2KSI+PC9lbGxpcHNlPgogICAgICAgICAgICA8ZWxsaXBzZSBjeD0iMjg1IiBjeT0iMzAwIiByeD0iMTgwIiByeT0iMTYiIGZpbGw9InJnYmEoMTQsMTU5LDExOCwuMDUpIj48L2VsbGlwc2U+CgogICAgICAgICAgICA8IS0tIOWbvuS5pummhiAtLT4KICAgICAgICAgICAgPGcgY2xhc3M9ImJsayBoMiIgZGF0YS1ibG9jaz0ibGliIj4KICAgICAgICAgICAgICA8cG9seWdvbiBjbGFzcz0ibGVmdCIgcG9pbnRzPSIzMzMsODUgMzk1LDExNiAzOTUsMTU4IDMzMywxMjciPjwvcG9seWdvbj4KICAgICAgICAgICAgICA8cG9seWdvbiBjbGFzcz0icmlnaHQiIHBvaW50cz0iNDU3LDg1IDM5NSwxMTYgMzk1LDE1OCA0NTcsMTI3Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9InRvcCIgcG9pbnRzPSIzOTUsNTQgNDU3LDg1IDM5NSwxMTYgMzMzLDg1Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHRleHQgeD0iMzk1IiB5PSI4OSIgdGV4dC1hbmNob3I9Im1pZGRsZSI+5Zu+5Lmm6aaGPC90ZXh0PgogICAgICAgICAgICA8L2c+CiAgICAgICAgICAgIDwhLS0g5pWZ5a2m5qW8QSAtLT4KICAgICAgICAgICAgPGcgY2xhc3M9ImJsayBoNCIgZGF0YS1ibG9jaz0idGVhY2giPgogICAgICAgICAgICAgIDxwb2x5Z29uIGNsYXNzPSJsZWZ0IiBwb2ludHM9IjEzNywxMDUgMjE1LDE0NCAyMTUsMTk2IDEzNywxNTciPjwvcG9seWdvbj4KICAgICAgICAgICAgICA8cG9seWdvbiBjbGFzcz0icmlnaHQiIHBvaW50cz0iMjkzLDEwNSAyMTUsMTQ0IDIxNSwxOTYgMjkzLDE1NyI+PC9wb2x5Z29uPgogICAgICAgICAgICAgIDxwb2x5Z29uIGNsYXNzPSJ0b3AiIHBvaW50cz0iMjE1LDY2IDI5MywxMDUgMjE1LDE0NCAxMzcsMTA1Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHRleHQgeD0iMjE1IiB5PSIxMDkiIHRleHQtYW5jaG9yPSJtaWRkbGUiPuaVmeWtpualvCBBPC90ZXh0PgogICAgICAgICAgICA8L2c+CiAgICAgICAgICAgIDwhLS0g5pON5Zy6IC0tPgogICAgICAgICAgICA8ZyBjbGFzcz0iYmxrIGgxIiBkYXRhLWJsb2NrPSJmaWVsZCI+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9ImxlZnQiIHBvaW50cz0iMzQ0LDE5MCA0MjAsMjI4IDQyMCwyNDIgMzQ0LDIwNCI+PC9wb2x5Z29uPgogICAgICAgICAgICAgIDxwb2x5Z29uIGNsYXNzPSJyaWdodCIgcG9pbnRzPSI0OTYsMTkwIDQyMCwyMjggNDIwLDI0MiA0OTYsMjA0Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9InRvcCIgcG9pbnRzPSI0MjAsMTUyIDQ5NiwxOTAgNDIwLDIyOCAzNDQsMTkwIj48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHRleHQgeD0iNDIwIiB5PSIxOTQiIHRleHQtYW5jaG9yPSJtaWRkbGUiPuaTjeWcujwvdGV4dD4KICAgICAgICAgICAgPC9nPgogICAgICAgICAgICA8IS0tIOesrOS4iemjn+WggiAtLT4KICAgICAgICAgICAgPGcgY2xhc3M9ImJsayBoMyIgZGF0YS1ibG9jaz0iY2FudGVlbiI+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9ImxlZnQiIHBvaW50cz0iMjM2LDE5NSAzMDAsMjI3IDMwMCwyNjUgMjM2LDIzMyI+PC9wb2x5Z29uPgogICAgICAgICAgICAgIDxwb2x5Z29uIGNsYXNzPSJyaWdodCIgcG9pbnRzPSIzNjQsMTk1IDMwMCwyMjcgMzAwLDI2NSAzNjQsMjMzIj48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9InRvcCIgcG9pbnRzPSIzMDAsMTYzIDM2NCwxOTUgMzAwLDIyNyAyMzYsMTk1Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHRleHQgeD0iMzAwIiB5PSIxOTkiIHRleHQtYW5jaG9yPSJtaWRkbGUiPuesrOS4iemjn+WggjwvdGV4dD4KICAgICAgICAgICAgPC9nPgogICAgICAgICAgICA8IS0tIOWuv+iIjeWMuiAtLT4KICAgICAgICAgICAgPGcgY2xhc3M9ImJsayBoNSBzZWwiIGRhdGEtYmxvY2s9ImRvcm0iPgogICAgICAgICAgICAgIDxwb2x5Z29uIGNsYXNzPSJsZWZ0IiBwb2ludHM9IjY0LDIwMCAxNTAsMjQzIDE1MCwzMDEgNjQsMjU4Ij48L3BvbHlnb24+CiAgICAgICAgICAgICAgPHBvbHlnb24gY2xhc3M9InJpZ2h0IiBwb2ludHM9IjIzNiwyMDAgMTUwLDI0MyAxNTAsMzAxIDIzNiwyNTgiPjwvcG9seWdvbj4KICAgICAgICAgICAgICA8cG9seWdvbiBjbGFzcz0idG9wIiBwb2ludHM9IjE1MCwxNTcgMjM2LDIwMCAxNTAsMjQzIDY0LDIwMCI+PC9wb2x5Z29uPgogICAgICAgICAgICAgIDx0ZXh0IHg9IjE1MCIgeT0iMjA0IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIj7lrr/oiI3ljLo8L3RleHQ+CiAgICAgICAgICAgIDwvZz4KCiAgICAgICAgICAgIDwhLS0g5oOF57uq54K55L2NIC0tPgogICAgICAgICAgICA8ZyBpZD0ic2VudERvdHMiPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjM5NSIgY3k9Ijc0IiByPSIzLjUiIGZpbGw9IiMzN0IyNEQiPjwvY2lyY2xlPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjIxNSIgY3k9IjkyIiByPSIzLjUiIGZpbGw9IiMzN0IyNEQiPjwvY2lyY2xlPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjI1NSIgY3k9IjExOCIgcj0iMy41IiBmaWxsPSIjOTNBNUEwIj48L2NpcmNsZT4KICAgICAgICAgICAgICA8Y2lyY2xlIGN4PSI0MjAiIGN5PSIxODIiIHI9IjMuNSIgZmlsbD0iIzM3QjI0RCI+PC9jaXJjbGU+CiAgICAgICAgICAgICAgPGNpcmNsZSBjeD0iMzMwIiBjeT0iMTkwIiByPSIzLjUiIGZpbGw9IiM5M0E1QTAiPjwvY2lyY2xlPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjM1NSIgY3k9IjIwNyIgcj0iMy41IiBmaWxsPSIjRjAzRTNFIj48L2NpcmNsZT4KICAgICAgICAgICAgICA8Y2lyY2xlIGN4PSIxMDUiIGN5PSIyMDMiIHI9IjMuNSIgZmlsbD0iIzM3QjI0RCI+PC9jaXJjbGU+CiAgICAgICAgICAgICAgPGNpcmNsZSBjeD0iMTk4IiBjeT0iMjEyIiByPSIzLjUiIGZpbGw9IiNGMDNFM0UiPjwvY2lyY2xlPgogICAgICAgICAgICAgIDxjaXJjbGUgY3g9IjE5OCIgY3k9IjIxMiIgcj0iNCIgZmlsbD0ibm9uZSIgc3Ryb2tlPSIjRjAzRTNFIiBzdHJva2Utd2lkdGg9IjEuMiIgY2xhc3M9InB1bHNlIj48L2NpcmNsZT4KICAgICAgICAgICAgPC9nPgogICAgICAgICAgPC9zdmc+)

<div class="twin-legend">

热度 <span class="heatbar"></span> 低 → 高 <span style="margin-left:auto;display:inline-flex;gap:10px;"> 正向 中性 负面 </span>

</div>

</div>

<div class="twin__panel">

宿舍区

最近更新 2 秒前 · 数据来源：该区块近 30 分钟行为

<div class="prow">

热度指数<span id="pHeat">92 / 100</span>

</div>

<div class="prow">

讨论量（30 分钟）<span id="pPosts">486 条</span>

</div>

<div class="prow">

负面占比<span id="pNeg" style="color:var(--negative)">21%</span>

</div>

<div style="margin-top:10px;">

<div style="display:flex;justify-content:space-between;font-size:11px;color:var(--page-text-muted);">

情绪构成<span id="pSentText">正 42 / 中 37 / 负 21</span>

</div>

<div id="pSentBar" class="sbar">

</div>

</div>

<div class="mini-wrap">

<img src="data:image/svg+xml;base64,PHN2ZyBjbGFzcz0ibWluaSIgdmlld2JveD0iMCAwIDIyMCA3MiIgcm9sZT0iaW1nIiBhcmlhLWxhYmVsPSLor6XljLrlnZfov5EgMzAg5YiG6ZKf54Ot5bqm5Y+Y5YyW5puy57q/Ij4KICAgICAgICAgICAgICA8bGluZSB4MT0iOCIgeTE9IjYyIiB4Mj0iMjEyIiB5Mj0iNjIiIHN0cm9rZT0idmFyKC0tY2hhcnQtZ3JpZCkiIHN0cm9rZS13aWR0aD0iMSI+PC9saW5lPgogICAgICAgICAgICAgIDxsaW5lIHgxPSI4IiB5MT0iMzUiIHgyPSIyMTIiIHkyPSIzNSIgc3Ryb2tlPSJ2YXIoLS1jaGFydC1ncmlkKSIgc3Ryb2tlLXdpZHRoPSIxIiBzdHJva2UtZGFzaGFycmF5PSIyIDQiPjwvbGluZT4KICAgICAgICAgICAgICA8cGF0aCBpZD0ibWluaUFyZWEiIGQgZmlsbD0icmdiYSgxOCwxODQsMTM0LC4xNCkiIC8+CiAgICAgICAgICAgICAgPHBhdGggaWQ9Im1pbmlMaW5lIiBkIGZpbGw9Im5vbmUiIHN0cm9rZT0idmFyKC0tY2hhcnQtc2VyaWVzLTEpIiBzdHJva2Utd2lkdGg9IjIiIHN0cm9rZS1saW5lY2FwPSJyb3VuZCIgLz4KICAgICAgICAgICAgICA8cGF0aCBpZD0ibWluaVByb2oiIGQgZmlsbD0ibm9uZSIgc3Ryb2tlPSJ2YXIoLS1jaGFydC1uZWdhdGl2ZSkiIHN0cm9rZS13aWR0aD0iMiIgc3Ryb2tlLWRhc2hhcnJheT0iNCAzIiBzdHJva2UtbGluZWNhcD0icm91bmQiIHN0eWxlPSJkaXNwbGF5Om5vbmU7IiAvPgogICAgICAgICAgICAgIDxjaXJjbGUgaWQ9Im1pbmlEb3QiIGN4PSIyMTIiIGN5PSI4IiByPSIzIiBmaWxsPSJ2YXIoLS1jaGFydC1zZXJpZXMtMSkiPjwvY2lyY2xlPgogICAgICAgICAgICA8L3N2Zz4=" class="mini" />

<div class="mini-cap">

近 30 分钟热度曲线 · 每 5 分钟一个采样点

</div>

</div>

<div class="prow" style="border-bottom:none;padding-bottom:2px;">

当前热点<span id="pHot" style="font-weight:600;">3 号楼热水停供</span>

</div>

<div id="pTwinHint" class="twin-hint" hidden="">

</div>

<div style="display:flex;gap:8px;margin-top:10px;flex-wrap:wrap;">

态势推演

查看该区动态

</div>

</div>

</div>

</div>

</div>

原型说明：点击任一区块切换右侧详情；切换“情绪图层”后区块底色转为中性、情绪点位放大；“态势推演”会在曲线上追加未来 30 分钟的虚线预测并给出风险提示。

#### <span class="mod-id">5.3.1</span>场景映射与热力渲染

#### 页面布局

沙盘占据页面主区域，采用 2.5D 等距视角，五个区块按真实相对方位摆放：宿舍区在左下，教学楼 A 在左上，图书馆在右上，第三食堂在中下，操场在右侧。右侧固定为详情面板，宽度约占三分之一，滚动时跟随当前选中区块。左上角为图层切换，左下角为热度色阶与情绪图例。整个沙盘不使用贴图与真实建筑模型，用纯色块加轻微明暗区分体块，保证首屏加载不依赖大体积资源。

#### 业务逻辑

帖子在发布时绑定区块，此后所有互动事件都带上该区块标识，聚合服务按区块累计加权互动量。热度值不是绝对值，而是相对值：以该区块过去 7 天同时段的 95 分位互动量作为满分基准，当前窗口的加权互动量除以基准再乘 100，封顶 100。这样做的原因是五个区块的体量差异很大，宿舍区天然比操场活跃，用绝对量着色会让操场永远是浅色，失去观察意义。热度分五档映射到五个色阶，每档 20 分，色阶之间不设渐变过渡，避免相邻区块颜色过于接近而无法区分。当某区块热度较上一采样点上涨超过 15 分时，区块边缘出现一次呼吸式高亮，提示“正在变热”，这个高亮只持续 3 秒，不常驻。

| 行为     | 权重           | 说明                               |
|----------|----------------|------------------------------------|
| 发布     | 3              | 原创帖与转发帖均计，被驳回内容不计 |
| 评论     | 3              | 一级评论计 3，回复计 1.5           |
| 点赞     | 1              | 按用户去重                         |
| 转发     | 5              | 传播行为，权重最高                 |
| 浏览     | 0.05           | 防止刷浏览量导致热度虚高           |
| 时间衰减 | 半衰期 30 分钟 | 30 分钟前的行为权重减半            |

热度计算权重

区块与真实地点的对应关系由管理员在后台维护，支持增删区块与调整显示位置。新增区块时只需在底图上划定一个区域并命名，不需要重新建模，这是“轻量化”的具体含义：孪生底座是一张可编辑的分区底图，不是一套三维资产。帖子发布时的位置选项同步读取这份配置，保证前台可选位置与沙盘区块始终一致。

#### <span class="mod-id">5.3.2</span>情绪点位与预警

热力回答“哪里热闹”，情绪点位回答“热闹是好事还是坏事”。每个区块上叠加若干情绪点，点的颜色对应正向、中性、负面，点的大小对应讨论量，负面点带有脉冲动画。点位不是每条帖子一个点，而是按聚类后的讨论簇展示，避免一个爆帖把整块区域铺满红点。当某区块负面占比超过 20% 且热度进入前二档时，该区块边框转为警示色，同时右侧面板顶部出现风险提示条，提示条文案直接给出建议动作，例如“建议联系后勤确认恢复时间”，而不是只显示一个红色图标。

情绪图层的设计有一个取舍：默认只显示热力，情绪点位以小点形式叠加，用户切换到“情绪图层”后区块底色转为中性灰绿，点位放大并显示数量标签。原因是同时用颜色表达热度和情绪，会让色阶互相干扰，管理员难以判断“深色是因为热还是因为负面”。两个图层分开后，每个图层只承载一种信息，读图成本明显下降。

#### <span class="mod-id">5.3.3</span>热点事件溯源

点击区块后，右侧面板展示该区块的完整切片：热度指数、30 分钟讨论量、负面占比、情绪构成、热度曲线、当前热点标题。点击“查看该区动态”进入该区块的动态列表，列表默认按热度排序，可按时间倒序切换，每条动态展示情绪标签与互动量。曲线支持拖拽选择时间区间，选中后列表与统计同步过滤，用于回答“这波热度是从几点开始起来的”。溯源不改变任何数据，只做读取与筛选，因此不会因为管理员的操作影响线上统计。

溯源链路要能回答三个具体问题：第一，事件的第一条帖子是什么时候出现的，这决定了响应是否及时；第二，热度上升期的主要传播节点是哪些帖子，这决定了回应应该挂在哪条内容下；第三，负面情绪集中在哪个诉求上，这决定了回应的内容重点。面板为此保留“首次出现时间”“上榜时间”“峰值时间”三个时间戳，并在动态列表中标记首发帖。

#### <span class="mod-id">5.3.4</span>轻量化态势推演

推演基于最近 30 分钟的采样点做线性外推，输出未来 30 分钟与 60 分钟的热度区间，而不是一个确定值。计算时取最近 6 个采样点的斜率，叠加该区块历史同时段的波动幅度作为上下界，得到“预计 78—92”这样的区间。区间上界超过 85 且负面占比大于 15% 时，判定为扩散风险较高，面板给出红色提示与建议动作；区间整体下行时，提示“热度正在回落，可转入常规回应”。

推演结果必须标注为估算，界面上用虚线与“推演”标签区分于实测曲线，避免被当成确定预测。推演只在管理员点击后计算，不常驻刷新，原因是一旦常驻，页面会不断给出变化的风险提示，反而制造焦虑。每次推演记录当时的输入数据与输出区间，事件结束后可回看推演是否准确，这是后续调参的依据。

| 推演结果 | 判定条件                 | 界面提示   | 建议动作                   |
|----------|--------------------------|------------|----------------------------|
| 快速升温 | 上界 \>85 且负面 \>15%   | 红色提示条 | 通知对应部门，准备统一回应 |
| 温和上升 | 上界 60—85               | 黄色提示条 | 持续观察，30 分钟后复看    |
| 趋于平稳 | 区间波动 \<10 分         | 无提示     | 按常规节奏处理             |
| 热度回落 | 下界低于当前值 10 分以上 | 灰色提示条 | 转入常规回应，整理复盘     |

推演输出与建议动作

</div>

<div id="admin" class="section">

### <span class="mod-id">5.4</span>后台管理

后台面向管理员与运维，承担三件事：处置内容、看全局数据、盯系统健康度。它不追求功能多，追求在事件发生时能一屏看完关键状态。

<div class="proto" proto="admin">

<div class="proto__bar">

<div class="proto__dots">

</div>

<span class="proto__title">管理后台 · 数据看板与系统监控</span> <span class="proto__badge">交互原型 · 可确认告警</span>

</div>

<div class="ui">

<div class="ui-top">

<div class="ui-brand">

管理后台

</div>

<span class="on">运行总览</span>内容管理用户管理区块配置告警中心

<div class="ui-right">

运维值班 · 张工

</div>

</div>

<div class="ui-body">

<div class="side-label">

监控

</div>

<a href="#" class="on">运行总览</a> [流量监控](#) [服务状态](#)

<div class="side-label">

运营

</div>

[内容管理](#) [用户管理](#) [孪生区块](#)

<div class="ui-main">

<div class="kpi-grid" style="margin:0 0 14px;">

<div class="kpi">

<div class="kpi__label">

当前在线

</div>

<div class="kpi__value">

24,318

</div>

<div class="kpi__note">

峰值 41,206（21:48）

</div>

</div>

<div class="kpi">

<div class="kpi__label">

入口 QPS

</div>

<div class="kpi__value">

86,420

</div>

<div class="kpi__note">

限流阈值 120,000

</div>

</div>

<div class="kpi">

<div class="kpi__label">

P95 延迟

</div>

<div class="kpi__value">

168ms

</div>

<div class="kpi__note">

目标 ≤200ms

</div>

</div>

<div class="kpi">

<div class="kpi__label">

可用性（本月）

</div>

<div class="kpi__value">

99.98%

</div>

<div class="kpi__note">

目标 ≥99.95%

</div>

</div>

</div>

<div style="display:grid;grid-template-columns:1fr 1fr;gap:14px;">

<div>

<div style="font-size:12.5px;font-weight:600;margin-bottom:6px;">

服务健康度

</div>

<div class="health-row">

<span class="dot dot--ok"></span><span class="hname">接入网关</span><span class="hval">P95 24ms</span>

</div>

<div class="health-row">

<span class="dot dot--ok"></span><span class="hname">动态服务</span><span class="hval">P95 86ms</span>

</div>

<div class="health-row">

<span class="dot dot--ok"></span><span class="hname">互动服务</span><span class="hval">P95 62ms</span>

</div>

<div class="health-row">

<span class="dot dot--warn"></span><span class="hname">孪生聚合</span><span class="hval">P95 310ms</span>

</div>

<div class="health-row">

<span class="dot dot--ok"></span><span class="hname">推送网关</span><span class="hval">在线 24,102</span>

</div>

</div>

<div>

<div style="font-size:12.5px;font-weight:600;margin-bottom:6px;">

告警（<span id="alarmCount">3</span>）

</div>

<div id="alarmList">

<div class="alarm">

<span class="tag tag--warn">警告</span>

<div class="alarm__body">

孪生聚合 P95 超过 300ms，已连续 3 个周期\
<span class="alarm__time">21:47 · 自动降级为 5 秒批量推送</span>

</div>

确认

</div>

<div class="alarm">

<span class="tag tag--warn">警告</span>

<div class="alarm__body">

宿舍区互动写入队列积压 12,400 条\
<span class="alarm__time">21:44 · 消费者已自动扩容至 8 实例</span>

</div>

确认

</div>

<div class="alarm">

<span class="tag tag--info">提示</span>

<div class="alarm__body">

缓存命中率低于 95%，当前 94.2%\
<span class="alarm__time">21:39 · 已触发热点数据预热</span>

</div>

确认

</div>

</div>

</div>

</div>

</div>

</div>

</div>

</div>

原型说明：告警可逐条确认，确认后从列表移除并同步计数；服务健康度用颜色区分正常、警告、异常三态，鼠标悬停显示最近 5 分钟延迟。

#### 页面布局与业务逻辑

运行总览分四块：顶部四张 KPI 卡（在线人数、入口 QPS、P95 延迟、可用性），左下方服务健康度列表，右下方告警列表，再往下是流量曲线与内容处置快捷入口。服务健康度按服务维度列出 P95 延迟与实例状态，正常为绿色、延迟超阈值为黄色、不可用为红色，三态之外的细节通过悬停查看。告警列表按严重程度与时间排序，每条包含等级、描述、发生时间、系统已采取的动作与确认按钮，确认后进入已处理列表，不直接删除，保留 30 天供复盘。

内容管理部分提供审核、下架、置顶、推荐四类操作，列表支持按圈子、区块、风险等级、时间筛选，支持批量处置。置顶与推荐有名额限制，每个圈子最多置顶 3 条，推荐位每 2 小时轮换一次，避免长期占用。用户管理支持查看用户违规记录、禁言、封禁，禁言时长可选 1 天、7 天、30 天，封禁需要填写理由并二次确认。所有处置动作都写入操作日志，日志包含操作人、对象、动作、原因、时间，且不可删除，这是校园场景下应对申诉与审计的基本要求。

| 角色 | 可见范围 | 可操作 | 数据隔离 |
|----|----|----|----|
| 内容审核员 | 待复核队列、已处置记录 | 通过、驳回、下架 | 不可见系统监控与用户隐私字段 |
| 校方管理员 | 全量舆情数据与内容 | 全部内容操作、区块配置、导出报表 | 无隔离，操作全量留痕 |
| 运维值班 | 服务监控、告警、容量 | 确认告警、触发降级与扩容 | 不可见内容正文与用户身份 |

后台角色权限

#### 边界与异常

监控数据本身也可能延迟或缺失。当监控采集链路中断超过 1 分钟，页面顶部显示“监控数据可能不是最新”，并展示最后一次成功采集的时间，而不是继续显示过期数值让人误判。告警风暴时，同一根因的告警自动合并为一条，并在描述中标注影响范围，避免值班人员被几十条重复告警淹没。所有降级开关需要二次确认，且 30 分钟后自动恢复，防止值班人员忘记回滚。

</div>

<div id="performance" class="section">

<div class="sec-head">

<span class="sec-kicker">06</span>

## 高并发与高可靠性能需求

</div>

性能需求不是一句“支持高并发”，而是一组互相牵制的约束：峰值流量、响应时间、可用性、成本。校园场景的特点是峰值极陡但持续时间短，因此架构重点不在平均吞吐，而在尖峰时刻能不能稳住，以及稳不住时先牺牲什么。

<figure class="figure">
<div class="figure__title">
系统分层架构与请求路径
</div>
<img src="data:image/svg+xml;base64,PHN2ZyB2aWV3Ym94PSIwIDAgOTAwIDQ2MiIgc3R5bGU9IndpZHRoOjEwMCU7aGVpZ2h0OmF1dG87ZGlzcGxheTpibG9jazsiIHJvbGU9ImltZyIgYXJpYS1sYWJlbD0i57O757uf5p625p6E77ya5a6i5oi356uv44CB5o6l5YWl5bGC44CB5bqU55So5pyN5Yqh44CB5Lit6Ze05Lu244CB5a2Y5YKo5LqU5bGC57uT5p6EIj4KICAgICAgPGRlZnM+CiAgICAgICAgPG1hcmtlciBpZD0iYXIiIHZpZXdib3g9IjAgMCAxMCAxMCIgcmVmeD0iOCIgcmVmeT0iNSIgbWFya2Vyd2lkdGg9IjYiIG1hcmtlcmhlaWdodD0iNiIgb3JpZW50PSJhdXRvLXN0YXJ0LXJldmVyc2UiPgogICAgICAgICAgPHBhdGggZD0iTTAsMCBMMTAsNSBMMCwxMCB6IiBmaWxsPSIjOUFBOUE0IiAvPgogICAgICAgIDwvbWFya2VyPgogICAgICA8L2RlZnM+CgogICAgICA8dGV4dCB4PSIyNCIgeT0iMjIiIHN0eWxlPSJmb250LXNpemU6MTFweDtmaWxsOiM2NjdBNzQ7bGV0dGVyLXNwYWNpbmc6LjA4ZW07Ij7lrqLmiLfnq688L3RleHQ+CiAgICAgIDxyZWN0IHg9IjcwIiB5PSIzMiIgd2lkdGg9IjIwMCIgaGVpZ2h0PSI0NiIgcng9IjgiIGZpbGw9IiNGNkY5RjgiIHN0cm9rZT0iI0Q5RTVFMCIgLz4KICAgICAgPHRleHQgeD0iMTcwIiB5PSI2MCIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7lrabnlJ/nq68gQXBwIC8gSDU8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjM1MCIgeT0iMzIiIHdpZHRoPSIyMDAiIGhlaWdodD0iNDYiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjQ1MCIgeT0iNjAiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MTJweDtmaWxsOiMxNjIxMUU7Zm9udC13ZWlnaHQ6NjAwOyI+566h55CG5ZCO5Y+wPC90ZXh0PgogICAgICA8cmVjdCB4PSI2MzAiIHk9IjMyIiB3aWR0aD0iMjAwIiBoZWlnaHQ9IjQ2IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI3MzAiIHk9IjYwIiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPuWkp+WxjyAvIOa8lOekuuerrzwvdGV4dD4KCiAgICAgIDxsaW5lIHgxPSIxNzAiIHkxPSI3OCIgeDI9IjE3MCIgeTI9IjEwNiIgc3Ryb2tlPSIjOUFBOUE0IiBzdHJva2Utd2lkdGg9IjEuMiIgbWFya2VyLWVuZD0idXJsKCNhcikiPjwvbGluZT4KICAgICAgPGxpbmUgeDE9IjQ1MCIgeTE9Ijc4IiB4Mj0iNDUwIiB5Mj0iMTA2IiBzdHJva2U9IiM5QUE5QTQiIHN0cm9rZS13aWR0aD0iMS4yIiBtYXJrZXItZW5kPSJ1cmwoI2FyKSI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNzMwIiB5MT0iNzgiIHgyPSI3MzAiIHkyPSIxMDYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CgogICAgICA8dGV4dCB4PSIyNCIgeT0iMTAyIiBzdHlsZT0iZm9udC1zaXplOjExcHg7ZmlsbDojNjY3QTc0O2xldHRlci1zcGFjaW5nOi4wOGVtOyI+5o6l5YWl5bGCPC90ZXh0PgogICAgICA8cmVjdCB4PSIzMCIgeT0iMTEwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjQ4IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIxMjUiIHk9IjEzOSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij5DRE4gLyDpnZnmgIHotYTmupA8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjI1MCIgeT0iMTEwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjQ4IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIzNDUiIHk9IjEzMyIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7otJ/ovb3lnYfooaE8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjM0NSIgeT0iMTQ4IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEwcHg7ZmlsbDojNjY3QTc0OyI+5LiA6Ie05oCn5ZOI5biMIMK3IOWBpeW6t+ajgOafpTwvdGV4dD4KICAgICAgPHJlY3QgeD0iNDcwIiB5PSIxMTAiIHdpZHRoPSIxOTAiIGhlaWdodD0iNDgiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjU2NSIgeT0iMTMzIiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPkFQSSDnvZHlhbM8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjU2NSIgeT0iMTQ4IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEwcHg7ZmlsbDojNjY3QTc0OyI+6ZmQ5rWBIMK3IOmJtOadgyDCtyDnhpTmlq08L3RleHQ+CiAgICAgIDxyZWN0IHg9IjY5MCIgeT0iMTEwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjQ4IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI3ODUiIHk9IjEzMyIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij5XZWJTb2NrZXQg5o6l5YWlPC90ZXh0PgogICAgICA8dGV4dCB4PSI3ODUiIHk9IjE0OCIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMHB4O2ZpbGw6IzY2N0E3NDsiPumVv+i/nuaOpSDCtyDlv4Pot7M8L3RleHQ+CgogICAgICA8bGluZSB4MT0iMTI1IiB5MT0iMTU4IiB4Mj0iMTI1IiB5Mj0iMTg2IiBzdHJva2U9IiM5QUE5QTQiIHN0cm9rZS13aWR0aD0iMS4yIiBtYXJrZXItZW5kPSJ1cmwoI2FyKSI+PC9saW5lPgogICAgICA8bGluZSB4MT0iMzQ1IiB5MT0iMTU4IiB4Mj0iMzQ1IiB5Mj0iMTg2IiBzdHJva2U9IiM5QUE5QTQiIHN0cm9rZS13aWR0aD0iMS4yIiBtYXJrZXItZW5kPSJ1cmwoI2FyKSI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNTY1IiB5MT0iMTU4IiB4Mj0iNTY1IiB5Mj0iMTg2IiBzdHJva2U9IiM5QUE5QTQiIHN0cm9rZS13aWR0aD0iMS4yIiBtYXJrZXItZW5kPSJ1cmwoI2FyKSI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNzg1IiB5MT0iMTU4IiB4Mj0iNzg1IiB5Mj0iMTg2IiBzdHJva2U9IiM5QUE5QTQiIHN0cm9rZS13aWR0aD0iMS4yIiBtYXJrZXItZW5kPSJ1cmwoI2FyKSI+PC9saW5lPgoKICAgICAgPHRleHQgeD0iMjQiIHk9IjE4MCIgc3R5bGU9ImZvbnQtc2l6ZToxMXB4O2ZpbGw6IzY2N0E3NDtsZXR0ZXItc3BhY2luZzouMDhlbTsiPuW6lOeUqOacjeWKoTwvdGV4dD4KICAgICAgPHJlY3QgeD0iMzAiIHk9IjE4OCIgd2lkdGg9IjEzMCIgaGVpZ2h0PSI0NCIgcng9IjgiIGZpbGw9IiNGNkY5RjgiIHN0cm9rZT0iI0Q5RTVFMCIgLz4KICAgICAgPHRleHQgeD0iOTUiIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7liqjmgIHmnI3liqE8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjE3NCIgeT0iMTg4IiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIyMzkiIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7kupLliqjmnI3liqE8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjMxOCIgeT0iMTg4IiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIzODMiIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7lrqHmoLjmnI3liqE8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjQ2MiIgeT0iMTg4IiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI1MjciIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7oiIbmg4XogZrlkIg8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjYwNiIgeT0iMTg4IiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0VBRjdGMiIgc3Ryb2tlPSIjMEU5Rjc2IiAvPgogICAgICA8dGV4dCB4PSI2NzEiIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzA4NkE0RTtmb250LXdlaWdodDo2MDA7Ij7lrarnlJ/ogZrlkIg8L3RleHQ+CiAgICAgIDxyZWN0IHg9Ijc1MCIgeT0iMTg4IiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI4MTUiIHk9IjIxNSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7mjqjpgIHnvZHlhbM8L3RleHQ+CgogICAgICA8cmVjdCB4PSIzMCIgeT0iMjQyIiB3aWR0aD0iMTMwIiBoZWlnaHQ9IjQ0IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI5NSIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPueUqOaIt+acjeWKoTwvdGV4dD4KICAgICAgPHJlY3QgeD0iMTc0IiB5PSIyNDIiIHdpZHRoPSIxMzAiIGhlaWdodD0iNDQiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjIzOSIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPuaQnOe0ouacjeWKoTwvdGV4dD4KICAgICAgPHJlY3QgeD0iMzE4IiB5PSIyNDIiIHdpZHRoPSIxMzAiIGhlaWdodD0iNDQiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjM4MyIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPumAmuefpeacjeWKoTwvdGV4dD4KICAgICAgPHJlY3QgeD0iNDYyIiB5PSIyNDIiIHdpZHRoPSIxMzAiIGhlaWdodD0iNDQiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjUyNyIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPuaKpeihqOS7u+WKoTwvdGV4dD4KICAgICAgPHJlY3QgeD0iNjA2IiB5PSIyNDIiIHdpZHRoPSIxMzAiIGhlaWdodD0iNDQiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjY3MSIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPumFjee9ruS4reW/gzwvdGV4dD4KICAgICAgPHJlY3QgeD0iNzUwIiB5PSIyNDIiIHdpZHRoPSIxMzAiIGhlaWdodD0iNDQiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjgxNSIgeT0iMjY5IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPuebkeaOp+mHh+mbhjwvdGV4dD4KCiAgICAgIDxsaW5lIHgxPSIyMDAiIHkxPSIyODYiIHgyPSIyMDAiIHkyPSIzMTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CiAgICAgIDxsaW5lIHgxPSI0NTAiIHkxPSIyODYiIHgyPSI0NTAiIHkyPSIzMTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CiAgICAgIDxsaW5lIHgxPSI3MDAiIHkxPSIyODYiIHgyPSI3MDAiIHkyPSIzMTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CgogICAgICA8dGV4dCB4PSIyNCIgeT0iMzEyIiBzdHlsZT0iZm9udC1zaXplOjExcHg7ZmlsbDojNjY3QTc0O2xldHRlci1zcGFjaW5nOi4wOGVtOyI+5Lit6Ze05Lu2PC90ZXh0PgogICAgICA8cmVjdCB4PSI1MCIgeT0iMzIwIiB3aWR0aD0iMjUwIiBoZWlnaHQ9IjQ2IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIxNzUiIHk9IjM0MSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7lpJrnuqfnvJPlrZg8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjE3NSIgeT0iMzU2IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEwcHg7ZmlsbDojNjY3QTc0OyI+5pys5Zyw57yT5a2YICsg5YiG5biD5byP57yT5a2YPC90ZXh0PgogICAgICA8cmVjdCB4PSIzMjUiIHk9IjMyMCIgd2lkdGg9IjI1MCIgaGVpZ2h0PSI0NiIgcng9IjgiIGZpbGw9IiNGNkY5RjgiIHN0cm9rZT0iI0Q5RTVFMCIgLz4KICAgICAgPHRleHQgeD0iNDUwIiB5PSIzNDEiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MTJweDtmaWxsOiMxNjIxMUU7Zm9udC13ZWlnaHQ6NjAwOyI+5raI5oGv6Zif5YiXPC90ZXh0PgogICAgICA8dGV4dCB4PSI0NTAiIHk9IjM1NiIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMHB4O2ZpbGw6IzY2N0E3NDsiPuWJiuWzsCDCtyDlvILmraXop6PogKYgwrcg6YeN6K+VPC90ZXh0PgogICAgICA8cmVjdCB4PSI2MDAiIHk9IjMyMCIgd2lkdGg9IjI1MCIgaGVpZ2h0PSI0NiIgcng9IjgiIGZpbGw9IiNGNkY5RjgiIHN0cm9rZT0iI0Q5RTVFMCIgLz4KICAgICAgPHRleHQgeD0iNzI1IiB5PSIzNDEiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MTJweDtmaWxsOiMxNjIxMUU7Zm9udC13ZWlnaHQ6NjAwOyI+5a6e5pe25o6o6YCB6YCa6YGTPC90ZXh0PgogICAgICA8dGV4dCB4PSI3MjUiIHk9IjM1NiIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMHB4O2ZpbGw6IzY2N0E3NDsiPuaMieWMuuWdl+WIhuS4u+mimOaOqOmAgTwvdGV4dD4KCiAgICAgIDxsaW5lIHgxPSIxNzUiIHkxPSIzNjYiIHgyPSIxNzUiIHkyPSIzOTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CiAgICAgIDxsaW5lIHgxPSI0NTAiIHkxPSIzNjYiIHgyPSI0NTAiIHkyPSIzOTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CiAgICAgIDxsaW5lIHgxPSI3MjUiIHkxPSIzNjYiIHgyPSI3MjUiIHkyPSIzOTYiIHN0cm9rZT0iIzlBQTlBNCIgc3Ryb2tlLXdpZHRoPSIxLjIiIG1hcmtlci1lbmQ9InVybCgjYXIpIj48L2xpbmU+CgogICAgICA8dGV4dCB4PSIyNCIgeT0iMzkyIiBzdHlsZT0iZm9udC1zaXplOjExcHg7ZmlsbDojNjY3QTc0O2xldHRlci1zcGFjaW5nOi4wOGVtOyI+5a2Y5YKo5bGCPC90ZXh0PgogICAgICA8cmVjdCB4PSI0MCIgeT0iNDAwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjQ2IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSIxMzUiIHk9IjQyMSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7kuLvlupPvvIjlhpnvvIk8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjEzNSIgeT0iNDM2IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEwcHg7ZmlsbDojNjY3QTc0OyI+5oyB5LmF5YyWIMK3IOWumuaXtuWkh+S7vTwvdGV4dD4KICAgICAgPHJlY3QgeD0iMjUwIiB5PSI0MDAiIHdpZHRoPSIxOTAiIGhlaWdodD0iNDYiIHJ4PSI4IiBmaWxsPSIjRjZGOUY4IiBzdHJva2U9IiNEOUU1RTAiIC8+CiAgICAgIDx0ZXh0IHg9IjM0NSIgeT0iNDIxIiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEycHg7ZmlsbDojMTYyMTFFO2ZvbnQtd2VpZ2h0OjYwMDsiPuS7juW6k++8iOivu++8iTwvdGV4dD4KICAgICAgPHRleHQgeD0iMzQ1IiB5PSI0MzYiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MTBweDtmaWxsOiM2NjdBNzQ7Ij7or7vlhpnliIbnprsgwrcg5aSa5Ymv5pysPC90ZXh0PgogICAgICA8cmVjdCB4PSI0NjAiIHk9IjQwMCIgd2lkdGg9IjE5MCIgaGVpZ2h0PSI0NiIgcng9IjgiIGZpbGw9IiNGNkY5RjgiIHN0cm9rZT0iI0Q5RTVFMCIgLz4KICAgICAgPHRleHQgeD0iNTU1IiB5PSI0MjEiIHRleHQtYW5jaG9yPSJtaWRkbGUiIHN0eWxlPSJmb250LXNpemU6MTJweDtmaWxsOiMxNjIxMUU7Zm9udC13ZWlnaHQ6NjAwOyI+5pe25bqP5bqTPC90ZXh0PgogICAgICA8dGV4dCB4PSI1NTUiIHk9IjQzNiIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMHB4O2ZpbGw6IzY2N0E3NDsiPuiIhuaDheaMh+aghyDCtyDng63luqbph4fmoLc8L3RleHQ+CiAgICAgIDxyZWN0IHg9IjY3MCIgeT0iNDAwIiB3aWR0aD0iMTkwIiBoZWlnaHQ9IjQ2IiByeD0iOCIgZmlsbD0iI0Y2RjlGOCIgc3Ryb2tlPSIjRDlFNUUwIiAvPgogICAgICA8dGV4dCB4PSI3NjUiIHk9IjQyMSIgdGV4dC1hbmNob3I9Im1pZGRsZSIgc3R5bGU9ImZvbnQtc2l6ZToxMnB4O2ZpbGw6IzE2MjExRTtmb250LXdlaWdodDo2MDA7Ij7lr7nosaHlrZjlgqg8L3RleHQ+CiAgICAgIDx0ZXh0IHg9Ijc2NSIgeT0iNDM2IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBzdHlsZT0iZm9udC1zaXplOjEwcHg7ZmlsbDojNjY3QTc0OyI+5Zu+54mHIMK3IOaKpeihqOW9kuahozwvdGV4dD4KICAgIDwvc3ZnPg==" />
<figcaption>请求从接入层进入后按业务分流：读请求走缓存与从库，写请求经消息队列异步落库；孪生聚合单独成服务，避免可视化计算拖慢主链路。</figcaption>
</figure>

### <span class="mod-id">6.1</span>并发与延迟指标

10 万并发是入口层的瞬时 QPS 目标，不是数据库的读写目标。实际到达数据库的写请求要经过网关限流、缓存拦截、消息队列缓冲三层削减，设计上控制在入口流量的 8% 以内。这个比例决定了后面所有容量估算的基础。

<figure class="figure">
<div class="figure__title">
典型校园日入口 QPS 曲线（设计目标值）
</div>
<img src="data:image/svg+xml;base64,PHN2ZyB2aWV3Ym94PSIwIDAgNzAwIDI2OCIgY2xhc3M9ImNoYXJ0IiByb2xlPSJpbWciIGFyaWEtbGFiZWw9IjI0IOWwj+aXtuWFpeWPoyBRUFMg5puy57q/77yM5pma6auY5bOwIDIwIOaXtuiHsyAyMiDml7bovr7liLAgMTAg5LiHIj4KICAgICAgPGxpbmUgeDE9IjQ4IiB5MT0iNTAiIHgyPSI2NjAiIHkyPSI1MCIgY2xhc3M9ImdsIj48L2xpbmU+CiAgICAgIDxsaW5lIHgxPSI0OCIgeTE9Ijk1IiB4Mj0iNjYwIiB5Mj0iOTUiIGNsYXNzPSJnbCI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNDgiIHkxPSIxNDAiIHgyPSI2NjAiIHkyPSIxNDAiIGNsYXNzPSJnbCI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNDgiIHkxPSIxODUiIHgyPSI2NjAiIHkyPSIxODUiIGNsYXNzPSJnbCI+PC9saW5lPgogICAgICA8bGluZSB4MT0iNDgiIHkxPSIyMzAiIHgyPSI2NjAiIHkyPSIyMzAiIGNsYXNzPSJnbCI+PC9saW5lPgogICAgICA8dGV4dCB4PSI0MCIgeT0iNTQiIHRleHQtYW5jaG9yPSJlbmQiIGNsYXNzPSJheCI+MTAwazwvdGV4dD4KICAgICAgPHRleHQgeD0iNDAiIHk9Ijk5IiB0ZXh0LWFuY2hvcj0iZW5kIiBjbGFzcz0iYXgiPjc1azwvdGV4dD4KICAgICAgPHRleHQgeD0iNDAiIHk9IjE0NCIgdGV4dC1hbmNob3I9ImVuZCIgY2xhc3M9ImF4Ij41MGs8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjQwIiB5PSIxODkiIHRleHQtYW5jaG9yPSJlbmQiIGNsYXNzPSJheCI+MjVrPC90ZXh0PgogICAgICA8dGV4dCB4PSI0MCIgeT0iMjM0IiB0ZXh0LWFuY2hvcj0iZW5kIiBjbGFzcz0iYXgiPjA8L3RleHQ+CiAgICAgIDxwYXRoIGQ9Ik00OCwyMTUuNiBMMTAzLjYsMjIxIEwxNTkuMywyMTkuMiBMMjE0LjksMTk3LjYgTDI3MC41LDE1NC40IEwzMjYuMiwxNjUuMiBMMzgxLjgsMTI1LjYgTDQzNy41LDE1OCBMNDkzLjEsMTQ3LjIgTDU0OC43LDExOC40IEw2MDQuNCw1MCBMNjYwLDE1OCBMNjYwLDIzMCBMNDgsMjMwIFoiIGZpbGw9InJnYmEoMTgsMTg0LDEzNCwuMTIpIiAvPgogICAgICA8cGF0aCBkPSJNNDgsMjE1LjYgTDEwMy42LDIyMSBMMTU5LjMsMjE5LjIgTDIxNC45LDE5Ny42IEwyNzAuNSwxNTQuNCBMMzI2LjIsMTY1LjIgTDM4MS44LDEyNS42IEw0MzcuNSwxNTggTDQ5My4xLDE0Ny4yIEw1NDguNywxMTguNCBMNjA0LjQsNTAgTDY2MCwxNTgiIGZpbGw9Im5vbmUiIHN0cm9rZT0iIzEyQjg4NiIgc3Ryb2tlLXdpZHRoPSIyLjQiIHN0cm9rZS1saW5lY2FwPSJyb3VuZCIgc3Ryb2tlLWxpbmVqb2luPSJyb3VuZCIgLz4KICAgICAgPGNpcmNsZSBjeD0iNjA0LjQiIGN5PSI1MCIgcj0iNCIgZmlsbD0iIzEyQjg4NiIgc3Ryb2tlPSIjZmZmIiBzdHJva2Utd2lkdGg9IjIiPjwvY2lyY2xlPgogICAgICA8dGV4dCB4PSI1OTYiIHk9IjM2IiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBjbGFzcz0iYXgtYiI+MTAwLDAwMCBRUFM8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjQ4IiB5PSIyNTAiIGNsYXNzPSJheCI+MDA8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjIxNC45IiB5PSIyNTAiIHRleHQtYW5jaG9yPSJtaWRkbGUiIGNsYXNzPSJheCI+MDY8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjM4MS44IiB5PSIyNTAiIHRleHQtYW5jaG9yPSJtaWRkbGUiIGNsYXNzPSJheCI+MTI8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjU0OC43IiB5PSIyNTAiIHRleHQtYW5jaG9yPSJtaWRkbGUiIGNsYXNzPSJheCI+MTg8L3RleHQ+CiAgICAgIDx0ZXh0IHg9IjY2MCIgeT0iMjUwIiB0ZXh0LWFuY2hvcj0iZW5kIiBjbGFzcz0iYXgiPjIyPC90ZXh0PgogICAgICA8dGV4dCB4PSI1NDguNyIgeT0iMjYyIiB0ZXh0LWFuY2hvcj0ibWlkZGxlIiBjbGFzcz0iYXgiPuaZmumrmOWzsDwvdGV4dD4KICAgIDwvc3ZnPg==" class="chart" />
<figcaption>曲线为设计目标值，用于确定容量与限流阈值，不是实测数据。峰值出现在 20:00—22:00，持续约 40 分钟，之后快速回落。</figcaption>
</figure>

这张曲线决定了扩容策略：如果按峰值配置常驻容量，平时会有七成资源闲置；如果按均值配置，晚高峰必然被打穿。因此采用固定基线加弹性扩容，扩容触发条件为网关 QPS 连续 2 分钟超过基线 1.5 倍，缩容延迟 10 分钟，避免流量抖动导致频繁伸缩。

| 指标 | 目标 | 适用场景 | 验收方式 |
|----|----|----|----|
| 入口 QPS | 100,000 持续 5 分钟 | 晚高峰、考试周 | 全链路压测，错误率 \<0.1% |
| 列表查询 | P95 ≤200ms，P99 ≤400ms | 信息流、热帖、榜单 | 压测 + 生产埋点双口径 |
| 详情页 | P95 ≤250ms | 帖子详情与评论首屏 | 同上 |
| 互动写入 | P95 ≤150ms（同步返回） | 点赞、评论、转发 | 只统计同步段，异步落库不计入 |
| 孪生推送 | 端到端 ≤500ms | 热度与情绪更新 | 行为时间戳到渲染时间戳 |
| 可用性 | ≥99.95% | 核心接口 | 月度统计，故障计入 |
| 缓存命中率 | ≥95% | 热帖、榜单、孪生聚合 | 分类统计，不含空值缓存 |

核心性能指标与验收方式

### <span class="mod-id">6.2</span>流量削峰

削峰的核心是把“用户等待结果”和“数据真正落库”拆开。点赞、浏览、收藏这类操作，用户只需要知道“我点成功了”，不需要等待数据库确认，因此接口在完成身份校验、限流校验、缓存状态变更后即可返回，真正的计数累加通过消息队列异步完成。评论与发布需要返回内容 ID，走同步落库，但这两个动作的绝对量远低于点赞与浏览，不构成主要压力。

消息队列在这里承担三个职责：缓冲、重试、顺序。缓冲让突发流量在队列里排队而不是直接打到数据库；重试保证消费失败的数据不丢，超过重试次数的消息进入死信队列并告警；顺序保证同一用户对同一帖子的点赞与取消按发生顺序处理，否则会出现“取消了但计数还在”的错乱。消费端按帖子 ID 分区，保证同一帖子的消息落在同一分区，从而获得顺序性。

### <span class="mod-id">6.3</span>多级缓存

缓存分三层。第一层是客户端与 CDN，承载静态资源与图片，这一层命中率最高，也最便宜；第二层是应用进程内的本地缓存，存放配置、区块字典、榜单前 20 名这类极小且高频的数据，过期时间 1—5 秒；第三层是分布式缓存，存放帖子详情、信息流分页、区块聚合结果，过期时间 30 秒到 10 分钟不等，热点数据额外加长。

缓存设计要处理三个问题。一是穿透：查询不存在的帖子时，缓存空值并设置短过期时间，避免每次请求都落到数据库。二是雪崩：过期时间加随机抖动，避免同一时刻大量 key 同时失效。三是热点 key：某个爆帖可能在几分钟内被几十万人访问，单节点缓存会成为瓶颈，因此对超过阈值的 key 自动复制到多个节点，并在本地缓存中保留一份极短过期的副本。缓存与数据库的一致性采用“先更新数据库，再删除缓存，延迟双删”的策略，允许秒级不一致，因为点赞数相差几个对用户体验没有实质影响，但帖子内容必须强一致，内容修改走同步失效。

### <span class="mod-id">6.4</span>限流、熔断与降级

限流分三层：网关按 IP 与用户维度限制请求频率，防止单用户刷量；服务层按接口设置并发上限，保护下游；数据库层设置连接池上限，作为最后一道闸门。限流触发时返回明确的提示与重试时间，而不是直接超时。熔断针对下游依赖，当某个依赖的错误率超过 50% 且持续 10 秒，自动切断对该依赖的调用，走降级逻辑，30 秒后放量试探。

| 级别 | 触发条件 | 保留能力 | 关闭能力 |
|----|----|----|----|
| L0 正常 | — | 全部功能 | 无 |
| L1 轻降级 | 入口 QPS 超过阈值 80% | 发帖、浏览、点赞、评论、沙盘 | 个性化推荐、二级评论、历史曲线回看 |
| L2 中降级 | 核心服务 P95 超 500ms 持续 1 分钟 | 发帖、浏览、沙盘基础热力 | 评论、转发、情绪图层、态势推演 |
| L3 重降级 | 数据库主库不可用或队列严重积压 | 只读浏览、静态榜单 | 所有写操作，提示“系统维护中” |

降级分级与触发条件

降级顺序有明确取舍：可视化能力先于社交能力被关闭，因为沙盘是辅助决策工具，发帖与浏览是用户的基本诉求；写操作最后关闭，因为一旦不能发帖，用户会立刻转向微信群，事后很难拉回。降级开关支持手动触发与自动触发，手动触发需要二次确认，自动触发在恢复后 5 分钟自动回滚。

### <span class="mod-id">6.5</span>数据可靠性

写请求统一走主库，读请求走从库，主从延迟控制在 1 秒以内。对延迟敏感的场景（例如用户刚发的帖子要立刻在自己的信息流里看到），强制读主库，避免“发了但看不到”的困惑。主库采用多副本同步复制，任一节点故障不影响写入；从库故障时自动从负载均衡中摘除，恢复后重新加入。

数据备份采用每日全量加实时增量，全量备份保留 30 天，增量日志保留 7 天，支持按时间点恢复到任意秒。每季度做一次恢复演练，验证备份可用，演练记录留档。核心数据（用户、帖子、评论）不做物理删除，删除操作标记状态位，30 天后由归档任务转入冷存储，既满足用户删除诉求，也满足审计追溯要求。

| 项目         | 估算值          | 说明                           |
|--------------|-----------------|--------------------------------|
| 日活用户     | 1.8 万          | 按在校生 60% 估算              |
| 日均发帖     | 4,000—6,000 条  | 考试周与事件期上浮 50%         |
| 日均互动     | 30 万—50 万次   | 点赞占 80%                     |
| 峰值入口 QPS | 10 万           | 含浏览与静态资源请求           |
| 峰值写 QPS   | 8,000           | 经削峰后到达数据库             |
| 图片存储     | 每日 8—12GB     | 按每帖 1.5 张、单张 300KB 估算 |
| 时序数据     | 每日约 200 万点 | 5 个区块 × 多指标 × 分钟粒度   |

容量估算（以 3 万在校生为基线）

</div>

<div id="twin-spec" class="section">

<div class="sec-head">

<span class="sec-kicker">07</span>

## 数字孪生专项需求

</div>

孪生模块的难点不在画图，而在“实时”与“轻量”这两个约束同时成立。全量实时计算会让聚合服务成为瓶颈，全量定时刷新又会让热点滞后，因此采用按区块分片、按热度分级刷新的策略。

### <span class="mod-id">7.1</span>数据实时映射

映射关系是单向的：真实行为产生事件，事件归集到区块，区块聚合结果驱动沙盘渲染。用户行为不直接操作沙盘，沙盘也不反向影响内容排序，这条单向链路保证了可视化故障不会波及主业务。一个行为事件包含用户 ID、帖子 ID、区块 ID、行为类型、发生时间五个字段，聚合服务只消费这些字段，不读取正文，既降低耦合也减少隐私暴露。

| 用户行为    | 归集区块       | 延迟要求 | 失败处理                   |
|-------------|----------------|----------|----------------------------|
| 发布帖子    | 帖子绑定的区块 | ≤2 秒    | 进入补偿队列，5 分钟内重试 |
| 点赞 / 取消 | 帖子所属区块   | ≤5 秒    | 批量合并后重试             |
| 评论 / 回复 | 帖子所属区块   | ≤2 秒    | 进入补偿队列               |
| 浏览        | 帖子所属区块   | ≤30 秒   | 允许丢弃，按采样统计       |
| 转发        | 帖子所属区块   | ≤2 秒    | 进入补偿队列               |

行为到区块的映射规则

### <span class="mod-id">7.2</span>分片刷新机制

五个区块不是平等对待的。热度进入前二档的区块视为热点区块，聚合结果每 2 秒计算一次并立即推送；其余区块每 30 秒批量计算一次，随下一次推送合并下发。每 5 分钟做一次全量校准，用数据库的真实计数修正聚合过程中的误差。这套策略把计算量从“全量高频”降到“热点高频”，在 10 万并发下仍然可控。

| 区块类型 | 计算频率 | 推送方式 | 适用条件 |
|----|----|----|----|
| 热点区块 | 2 秒 | 增量推送，仅推送变化字段 | 热度 ≥60 或 30 分钟内互动增速 ≥3 倍 |
| 普通区块 | 30 秒 | 批量推送，合并多个区块 | 其余区块 |
| 全量校准 | 5 分钟 | 覆盖推送 | 全部区块，用于修正累计误差 |
| 事件触发 | 立即 | 单条推送 | 新热点上榜、风险等级变化 |

分片刷新策略

### <span class="mod-id">7.3</span>实时推送

推送基于 WebSocket 长连接，按“区块 + 指标”划分主题，前端只订阅当前可见的区块，不订阅全部。这样做的原因是：大屏可能同时展示五个区块，但学生端通常只看自己关心的区域，全量订阅会让推送网关的连接压力成倍增加。推送载荷控制在 2KB 以内，只包含热度值、情绪三项占比、点位坐标与时间戳，不包含帖子正文，正文仍由 HTTP 接口按需拉取。

连接管理有三个细节。心跳间隔 25 秒，连续两次心跳未响应判定断线；断线后指数退避重连，最长间隔 30 秒；重连成功后先拉一次全量快照，再恢复增量订阅，避免断线期间的数据缺口。推送失败不重试同一条消息，而是等下一次聚合结果覆盖，因为孪生数据是状态量而非事件流，旧状态没有重放价值。

| 类型 | 触发时机 | 载荷内容 | 前端行为 |
|----|----|----|----|
| 热度更新 | 热点 2 秒 / 普通 30 秒 | 区块 ID、热度值、时间戳 | 更新区块颜色与详情面板 |
| 情绪更新 | 随热度更新 | 正向、中性、负面占比 | 更新情绪条与点位 |
| 热点上榜 | 事件触发 | 事件 ID、区块、标题、风险等级 | 榜单插入并高亮 |
| 风险升级 | 风险等级变化 | 事件 ID、新等级、建议动作 | 弹出提示条 |
| 全量快照 | 连接建立或重连 | 全部区块当前状态 | 覆盖本地状态 |

推送消息类型

### <span class="mod-id">7.4</span>轻量化落地约束

“轻量化”在这里有可验证的含义：首屏渲染不超过 3 秒，孪生相关资源总体积不超过 1.5MB，不依赖任何外部三维模型文件，不要求独立显卡。实现方式是等距投影加纯色几何体，用 SVG 或 Canvas 绘制，区块的颜色、大小、位置全部由配置驱动。这样做的代价是视觉精度有限，无法表现建筑细节，但换来的是在普通笔记本和手机上都能流畅打开，这对一个校园项目比逼真度更重要。

| 约束项       | 目标值   | 说明                    |
|--------------|----------|-------------------------|
| 首屏渲染     | ≤3 秒    | 4G 网络，含区块数据请求 |
| 资源体积     | ≤1.5MB   | 不含帖子图片            |
| 渲染帧率     | ≥30fps   | 中端手机，动画期间      |
| 推送频率上限 | 2 秒一次 | 单连接，防止前端过载    |
| 区块数量     | 5—12 个  | 超出后需要分层展示      |

孪生模块性能约束

当推送通道不可用时，前端自动降级为每 10 秒轮询一次聚合接口，界面上把“实时同步”标识改为“每 10 秒刷新”，让用户知道当前不是实时状态，而不是静默地展示过期数据。

</div>

<div id="nonfunctional" class="section">

<div class="sec-head">

<span class="sec-kicker">08</span>

## 非功能性需求

</div>

非功能需求在这里都写成可验证的条件，而不是形容词。判断标准是：如果没法用一句话说清“怎么算达标”，这条需求就还需要改。

### <span class="mod-id">8.1</span>易用性

学生端核心路径不超过三步：打开应用看到信息流、点击发布、输入并发送。发帖页的所有必填项在一屏内完成，不需要滚动。首次使用的用户在不看说明的情况下能独立完成发帖与点赞，这是可用性测试的通过标准。管理端的沙盘页面要求新管理员在 3 次点击内定位到任意区块的详情，图表与列表的口径说明就近展示，不藏在帮助文档里。

### <span class="mod-id">8.2</span>扩展性

系统按业务域拆分服务，新增功能以新增服务或新增模块的方式接入，不改动既有服务的核心逻辑。区块配置、圈子配置、审核规则都做成可配置项，新增一个校园区域或一个内容圈子不需要发版。预留三类扩展方向：舆情预警（对接短信与校园通知）、校园活动（活动报名与签到）、用户画像（基于行为标签的推荐），这些能力在数据模型上已经预留字段，但不在本期实现范围。

### <span class="mod-id">8.3</span>安全性

安全需求分四层。接口层做防刷：同一 IP 每分钟请求上限、同一用户点赞频率上限、发布接口接入图形验证码，异常请求直接拒绝并记录。权限层做最小授权：学生只能操作自己的内容，审核员只能处置内容不能查看用户隐私字段，运维只能看监控不能看正文。内容层做风控：机器审核加人工复核，敏感词库每周更新。数据层做加密：传输全程 TLS，手机号与学号在存储时加密，日志中脱敏，任何接口不返回完整学号。

匿名发帖的隐私边界需要单独说明。匿名只对前台生效，后台保留真实用户 ID 用于违规追责，但这条映射关系只有安全管理员在特定流程下才能查询，且每次查询留痕。普通审核员看到的是匿名标识，无法反查身份。这个设计既保护了学生的表达空间，也保留了必要的追责能力，具体边界需要与学校学生管理规定对齐，属于待确认事项。

| 控制项   | 措施                              | 验证方式                     |
|----------|-----------------------------------|------------------------------|
| 接口防刷 | IP + 用户双维度限流，发布接验证码 | 压测脚本模拟刷量，验证拦截率 |
| 越权访问 | 接口级权限校验，资源归属校验      | 越权测试用例覆盖全部写接口   |
| 敏感数据 | 学号手机号加密存储，日志脱敏      | 代码审计 + 日志抽样检查      |
| 内容合规 | 机器审核 + 人工复核 + 词库周更    | 每周抽样 200 条复核准确率    |
| 匿名保护 | 前台不返回身份，后台查询留痕      | 接口返回字段审计             |

安全控制项

### <span class="mod-id">8.4</span>可维护性

代码按业务域分层，模块之间通过接口通信，不共享数据库表。日志统一格式，每条请求日志包含追踪 ID，从网关到数据库可以串起来查。关键链路（发帖、审核、互动写入、孪生聚合）配置独立的监控指标与告警阈值，出现异常时能在 1 分钟内定位到具体服务。配置变更、降级操作、数据修复都必须留操作记录，不允许直接改数据库。

</div>

<div id="pending" class="section">

<div class="sec-head">

<span class="sec-kicker">09</span>

## 待确认事项

</div>

以下问题会实质影响方案，需要在开发启动前与校方确认。在确认之前，相关模块按本文假设推进，假设一旦变化需要重新评估。

| 事项 | 当前假设 | 影响范围 | 确认方 |
|----|----|----|----|
| 10 万并发的来源 | 按全校师生同时在线、人均 3—5 个请求估算 | 容量规划、压测目标、成本 | 信息中心 |
| 校园底图与区块划分 | 使用简化示意图，不涉及真实测绘数据 | 沙盘底座、区块配置 | 宣传部门 / 信息中心 |
| 匿名帖追责边界 | 后台可查，需安全管理员授权并留痕 | 隐私设置、审核流程、合规 | 学工部门 / 法务 |
| 情绪模型选型 | 先接入通用中文情感模型，再用校园语料微调 | 情绪准确率、审核误判率 | 项目组 |
| 标注数据来源 | 从历史帖子中抽样 5,000 条人工标注 | 模型评估基线 | 项目组 / 学生会 |
| 大屏展示场景 | 仅管理端与活动演示使用，不对学生开放 | 权限设计、推送负载 | 宣传部门 |
| 消息队列与缓存选型 | 按团队熟悉度选择，不绑定具体产品 | 部署方案、运维成本 | 信息中心 |

待确认清单

另有两项风险需要提前说明。一是冷启动：系统上线初期内容量不足，热度与榜单会显得冷清，建议先用种子内容与社团账号运营两周，再对外推广。二是算法误判：情绪模型在校园黑话上的准确率通常低于通用语料，上线前两周必须保持人工全量复核，误判样本回流词表，稳定后再切换为抽样复核。

</div>

</div>
