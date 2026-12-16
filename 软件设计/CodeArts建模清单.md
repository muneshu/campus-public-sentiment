# CodeArts 软件建模重建清单（数字孪生模块）

> 用途：XMI 导入路线已被 CodeArts 的文件校验拦截（只认其自身或 Enterprise Architect 原生导出的完整结构），本清单用于在 CodeArts 里按图重建，元素与关系均与实验三报告中的图 9—图 16 一一对应。

## 一、通用操作步骤

1. 进入 CodeArts 项目 → 左侧"软件建模" → 新建模型工程，命名如"校园舆情-数字孪生-建模"。
2. 工程树右键 →"新建图"，选择图类型（用例图/类图/顺序图/活动图/状态图/组件图/部署图）。
3. 先从调色板把该图的元素一次性拖齐，再统一连线，最后排版，避免边拖边连。
4. 元素命名严格使用本清单名称，7 张图共用同一套名称。
5. 每张图完成后导出 PNG（建议 2 倍图）存档，命名"图9_用例图"等，便于与报告对应。
6. 若某图类型在工程里找不到（如通信图），按清单末尾说明处理，不要自造。

## 二、图 9 用例图

参与者（3 个）：
- 管理员
- 学生
- 运维值班

用例（11 个，名称与编号照抄）：
- UC-01 查看孪生总览
- UC-02 切换统计窗口
- UC-03 区块下钻与溯源
- UC-04 时间轴回放
- UC-05 查看实时事件流
- UC-06 查看全局预警
- UC-07 态势推演
- UC-08 查看情绪点位
- UC-09 校核区块配置
- UC-10 读取窗口数据（系统内部）
- UC-11 生成溯源时间戳（系统内部）

关联关系：
- 管理员 → UC-01、UC-02、UC-03、UC-04、UC-05、UC-06、UC-07、UC-09
- 学生 → UC-01、UC-03、UC-08
- 运维值班 → UC-06、UC-09

包含关系（虚线箭头 <<include>>，箭头指向被包含用例）：
- UC-01 → UC-10
- UC-03 → UC-10
- UC-03 → UC-11

建议布局：管理员在左、学生在右、运维在右下；UC-01～UC-09 居中排两行；UC-10、UC-11 放最下方。

## 三、图 11 类图

共 15 个类，2 个层次：上层 4 个（边界/控制/服务/仓储），中层 5 个（4 个计算服务 + 组装器），下层 6 个（实体）。

### 1. 边界、控制、服务、仓储（4 个）

TwinPage（<<boundary>>）
- 属性：- windowKey: String；- selectedZone: String；- playing: Boolean
- 方法：+ loadOverview()；+ selectZone(id)；+ playTimeline(index)

TwinController（<<control>>）
- 属性：- service: TwinService
- 方法：+ getOverview(window)；+ getZone(id, window)；+ project(id, horizon)

TwinService（<<service>>）
- 属性：- repo: PostRepository；- heat: HeatCalculator；- alert: AlertRule
- 方法：+ buildOverview(window)；+ buildDetail(id)；+ project(id, horizon)

PostRepository（<<repository>>）
- 属性：- db: SQLite
- 方法：+ readWindow(window): Post[]；+ readZone(id, window): Post[]

### 2. 计算与组装（5 个）

HeatCalculator（<<domain service>>）
- 属性：- weights: Map；- maxWeight: Number
- 方法：+ weight(post): Number；+ decay(post, window)；+ normalize(zones)；+ rank(zones)

TimelineBuilder（<<domain service>>）
- 属性：- window: String
- 方法：+ build(window, posts)；+ bucketOf(time)

AlertRule（<<domain service>>）
- 属性：- THRESHOLD: Number
- 方法：+ check(zones, buckets)；+ adviceFor(zone, topic)

ProjectionEngine（<<domain service>>）
- 属性：- windowSize: Number
- 方法：+ fit(trend): Number；+ project(trend, current, neg, horizon)

ViewAssembler（<<assembler>>）
- 属性：- clock: Clock
- 方法：+ assemble(zones, timeline, events, alerts): TwinOverview

### 3. 实体（6 个）

TwinOverview（<<entity>>）
- 属性：+ generatedAt: Timestamp；+ window: String；+ summary: Object；+ zones: ZoneAggregate[]；+ timeline: TimeBucket[]；+ events: EventItem[]；+ alerts: Alert[]

ZoneAggregate（<<entity>>）
- 属性：+ zoneId: String；+ posts: Number；+ heat: Number；+ rank: Number；+ negativeRatio: Number；+ sentiment: Object

TimeBucket（<<entity>>）
- 属性：+ index: Number；+ start: Timestamp；+ end: Timestamp；+ total: Number；+ negative: Number；+ alert: Boolean

Projection（<<entity>>）
- 属性：+ current: Number；+ low: Number；+ high: Number；+ level: Enum；+ advice: String；+ horizon: String

Alert（<<entity>>）
- 属性：+ zoneId: String；+ level: String；+ title: String；+ text: String；+ advice: String

EventItem（<<entity>>）
- 属性：+ postId: Number；+ zoneId: String；+ sentiment: String；+ weight: Number；+ summary: String

### 4. 关系（14 条）

依赖（虚线箭头，箭头指向被依赖方）：
- TwinPage → TwinController
- TwinController → TwinService（连线上标"调用"）
- TwinService → PostRepository
- TwinService → HeatCalculator
- TwinService → TimelineBuilder
- TwinService → AlertRule
- TwinService → ProjectionEngine
- ViewAssembler → TwinOverview（标"组装视图"）
- ProjectionEngine → Projection（标 <<create>>）
- AlertRule → Alert（标 <<create>>）

聚合（空心菱形在整体一端）：
- TwinOverview ◇— ZoneAggregate
- TwinOverview ◇— TimeBucket
- TwinOverview ◇— EventItem
- TwinOverview ◇— Alert

建议布局：TwinPage、TwinController、TwinService、PostRepository 一行；四个计算服务一行；ViewAssembler、TwinOverview、ZoneAggregate、TimeBucket 一行；Projection、Alert、EventItem 放最下。

## 四、图 13 顺序图

生命线（7 条，从左到右）：
管理员、沙盘页面、TwinController、TwinService、PostRepository、HeatCalculator、AlertRule

消息（18 条，编号与内容照抄）：
- 1 打开沙盘：管理员 → 沙盘页面
- 2 GET /api/twin/overview：沙盘页面 → TwinController
- 3 buildOverview(24h)：TwinController → TwinService
- 4 readWindow(24h)：TwinService → PostRepository
- 5 posts[]：PostRepository → TwinService（返回）
- 6 calcHeat(posts)：TwinService → HeatCalculator
- 7 zones[]：HeatCalculator → TwinService（返回）
- 8 checkAlerts(zones)：TwinService → AlertRule
- 9 alerts[]：AlertRule → TwinService（返回）
- 10 TwinOverview：TwinService → TwinController（返回）
- 11 200 JSON：TwinController → 沙盘页面（返回）
- 12 renderTwin()：沙盘页面自调用
- 13 点击宿舍区：管理员 → 沙盘页面
- 14 GET /zones/dorm：沙盘页面 → TwinController
- 15 buildDetail(dorm)：TwinController → TwinService
- 16 ZoneDetail + 三时间戳：TwinService → TwinController（返回）
- 17 200 JSON：TwinController → 沙盘页面（返回）
- 18 renderDetail()：沙盘页面自调用

画法提示：1—11 是总览，12 是自调用，13—18 是下钻；返回消息一律虚线开放箭头，激活条按处理时长拉长。

## 五、图 10 活动图

泳道（3 条）：管理员/前端、孪生服务、数据层

初始节点 → 结束节点的顺序：
管理员/前端泳道：
- 打开沙盘页面
- 请求总览 overview
- 判定"数据可用？"（菱形）
  - 否 → 显示空态/降级快照 → 结束
  - 是 → 进入孪生服务泳道

孪生服务泳道：
- 查询窗口数据（同时向数据层发 SELECT）
- 过滤 rejected/兜底
- 按 zone 聚合互动量
- 计算热度与排名
- 切分时间桶
- 判定预警
- 组装 TwinOverview
- 序列化 JSON 响应

数据层泳道：
- 读取有效帖子（返回 posts[]）

回流到前端：
- 渲染沙盘与时间轴（接收 200 JSON）
- 点击区块查看详情
- 请求区块详情
- 展示详情与三时间戳 → 结束

备注文字（放图底部）：异常分支：上游超时保留上一次快照并提示；窗口内超过 500 条时截断并记录，不阻塞主流程。

## 六、图 12 状态图

状态（8 个）：
- 初始化
- 加载中
- 实时展示
- 回放中
- 区块详情
- 推演中
- 推演展示
- 降级展示

迁移（起点 → 终点：触发条件）：
- 初始化 → 加载中：配置校验通过
- 加载中 → 实时展示：返回 200
- 加载中 → 降级展示：超时或异常
- 降级展示 → 加载中：用户重试
- 实时展示 → 加载中：切换窗口或轮询
- 实时展示 → 回放中：拖动时间轴
- 回放中 → 实时展示：回到最新
- 实时展示 → 区块详情：点击区块
- 区块详情 → 实时展示：取消选中
- 区块详情 → 推演中：点击"态势推演"
- 推演中 → 推演展示：计算完成
- 推演中 → 区块详情：计算异常并提示
- 推演展示 → 区块详情：关闭推演

初始状态箭头指向"初始化"；"降级展示"和"推演展示"可各设一个终止或返回路径，按图中连线走。

## 七、图 15 组件图

组件（10 个）：
- 沙盘前端
- 主应用/API 网关
- 孪生总览服务
- 区块详情服务
- 只读数据访问
- 热度计算
- 时间桶
- 预警组件
- 推演组件
- 规则引擎/AI 服务
- SQLite（数据库，作为数据节点画在底部）

依赖（箭头指向被依赖方，严格单向）：
- 沙盘前端 → 主应用/API 网关
- 主应用/API 网关 → 孪生总览服务
- 主应用/API 网关 → 区块详情服务
- 孪生总览服务 → 热度计算
- 孪生总览服务 → 时间桶
- 孪生总览服务 → 预警组件
- 孪生总览服务 → 视图组装（并入总览服务时可省略）
- 区块详情服务 → 推演组件
- 热度计算、时间桶、预警组件、推演组件、区块详情服务 → 只读数据访问
- 只读数据访问 → SQLite
- 规则引擎/AI 服务 → SQLite（只写标签，不被孪生服务调用）

## 八、图 16 部署图

节点（5 个）：
- 管理员终端（<<device>>）：Chrome/Edge，访问 twin.html/twin.js，HTTPS
- 学生终端（<<device>>）：浏览器，信息流/沙盘入口，HTTP/HTTPS
- 应用服务器（<<server>>，2C4G）：server.js、TwinService、rules-engine.exe、静态资源，对外 HTTPS
- AI 分析服务（<<server>>，Python）：service.py、ai/kb/*.md，localhost:5001
- 数据库节点（<<database>>，SQLite）：campus.db（posts/comments/likes），只读 SQL

连接（协议标注在连线上）：
- 管理员终端 —HTTPS→ 应用服务器
- 学生终端 —HTTP/HTTPS→ 应用服务器
- 应用服务器 —HTTP→ AI 分析服务
- 应用服务器 —SQL→ 数据库节点
- AI 分析服务 —写标签→ 数据库节点

## 九、通信图与结构化图的处理

通信图：
- CodeArts 的图类型里若没有"通信图"，直接用顺序图替代（本清单第四节），在报告与答辩中说明"通信图以顺序图等价表达，消息编号 1—11 对应"。
- 若工程里有"协作图/通信图"图元，按第一节顺序图的 7 个对象与 1—11 条消息画链接与编号即可。

结构化图（上下文图、0 层图、P4/P5/P6 的 1 层图、SC 结构图、HIPO 图）：
- CodeArts 没有数据流图/结构图的图元，不要硬凑。
- 这 5 张图保留在实验三报告中即可，答辩口径："结构化设计用 DFD/SC/HIPO 表达，面向对象设计在 CodeArts 中建模"。

## 十、命名与检查

建模完成后自检四点：
1. 7 张图的元素名称与本清单完全一致，没有同义改名。
2. 类图 15 个类、14 条关系齐全；顺序图 7 条生命线、18 条消息齐全。
3. 组件图依赖方向没有出现"服务反向调用规则引擎/AI"。
4. 导出图片后与报告图 9—图 16 对照，结构一致；若版式不同不影响，结构一致即可。
