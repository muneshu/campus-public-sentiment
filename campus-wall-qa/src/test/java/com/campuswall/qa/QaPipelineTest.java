package com.campuswall.qa;

import com.campuswall.qa.application.AnswerTask;
import com.campuswall.qa.application.RequestValidator;
import com.campuswall.qa.application.cache.SemanticCache;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.IntentType;
import com.campuswall.qa.domain.model.Message;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.domain.model.Session;
import com.campuswall.qa.domain.model.SessionState;
import com.campuswall.qa.domain.model.TaskState;
import com.campuswall.qa.domain.repository.QaConfigRepository;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.support.Fakes;
import com.campuswall.qa.support.TestKit;

import java.util.ArrayList;
import java.util.List;

/**
 * 问答编排用例：覆盖图册判定表 R1~R5、状态图异常链路与 P3.x 加工协作，
 * 对应 gate-matrix.json 中的 R1~R7 必需条目。
 */
public final class QaPipelineTest {

    /** 一次用例的装配上下文（每个用例独立，避免状态串扰）。 */
    private static final class Wiring {

        private final InMemoryRepositories.InMemorySessionRepository sessions = new InMemoryRepositories.InMemorySessionRepository();
        private final InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        private final InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        private final SemanticCache cache = new SemanticCache();
        private final Fakes.ScriptedAudit audit = new Fakes.ScriptedAudit();
        private final Fakes.ScriptedLlm llm = new Fakes.ScriptedLlm();

        private List<Chunk> chunks = enoughChunks();
        private IntentType intent = IntentType.FACT;
        /** 可选：注入问答配置仓储（默认不注入，走出厂配置）。 */
        private QaConfigRepository configRepository;
        /** 联网知识源替身（默认返回空，按用例注入片段）。 */
        private final Fakes.StubWebKnowledge web = new Fakes.StubWebKnowledge();

        private AnswerTask task(String sessionId, String text) {
            AnswerTask task = new AnswerTask(sessionId, text);
            task.setValidator(new RequestValidator(sessions));
            task.setPreprocessor(new ProblemPreprocessor() {
                @Override
                public Question preprocess(Question question, List<Message> history) {
                    question.normalize();
                    question.setIntent(intent);
                    return question;
                }
            });
            task.setRetriever(new HybridRetrieverService(new Fakes.FixedRetriever(chunks)));
            task.setPromptBuilder(new PromptAssembler("qa-citation-v1"));
            task.setLlmStream(new LlmStreamService(llm));
            task.setCitationService(new AuditCitationService());
            task.setAuditClient(audit);
            task.setCache(cache);
            task.setMessageRepository(messages);
            task.setFeedbackRepository(feedbacks);
            task.setResponseAssembler(new ResponseAssembler());
            task.setQaConfigRepository(configRepository);
            task.setWebKnowledge(web);
            return task;
        }
    }

    /** 内存配置仓储：只控制「知识不足时通用作答」开关，其余取默认值。 */
    private static QaConfigRepository stubConfig(boolean generalAnswerEnabled) {
        QaConfig config = new QaConfig("", "", "", true, 10, QaConfig.STRATEGY_FAQ_FIRST, generalAnswerEnabled)
                .normalized();
        return new QaConfigRepository() {
            @Override
            public QaConfig load() {
                return config;
            }

            @Override
            public QaConfig save(QaConfig next) {
                return next;
            }
        };
    }

    /** 6 条候选切片，得分 0.90~0.40，保证满足判定表条件桩 C3（≥ K 且最高分 ≥ 0.35）。 */
    private static List<Chunk> enoughChunks() {
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            chunks.add(Fakes.chunk("c" + i, "d" + i, "图书馆开放时间说明 " + i, 1.0f - i * 0.1f));
        }
        return chunks;
    }

    /** 组装全部用例。 */
    public List<TestKit.Result> run() {
        TestKit kit = new TestKit();

        kit.add("TC-R1", "R1", () -> {
            Wiring w = new Wiring();
            w.sessions.save(new Session("s-r1", "u1", SessionState.EXPIRED));
            AnswerTask task = w.task("s-r1", "图书馆几点关门");
            task.run();
            TestKit.assertEquals(TaskState.REJECTED, task.getState(), "R1 令牌失效应置为已拒绝");
            TestKit.assertTrue(Boolean.TRUE.equals(task.getAnswer().getIsFallback()), "R1 拒绝话术应标记为兜底");
            TestKit.assertTrue(w.messages.findByMsgId(task.getAnswer().getMsgId()).isEmpty(), "R1 拒绝时不应落库回答");
        });

        kit.add("TC-R2", "R2", () -> {
            Wiring w = new Wiring();
            Answer cached = new Answer("m-cached", "s-r2", "缓存命中的回答");
            w.cache.put(w.cache.key("图书馆几点关门", "s-r2", null), cached);
            AnswerTask task = w.task("s-r2", "图书馆几点关门");
            task.run();
            TestKit.assertEquals(TaskState.COMPLETED, task.getState(), "R2 缓存命中应直接完成");
            TestKit.assertTrue(task.getAnswer() == cached, "R2 应复用缓存回答实例并保持原引用");
        });

        kit.add("TC-R3", "R3", () -> {
            Wiring w = new Wiring();
            AnswerTask task = w.task("s-r3", "图书馆几点关门");
            task.setTopK(5);
            task.run();
            TestKit.assertEquals(TaskState.COMPLETED, task.getState(), "R3 标准路径应完成");
            TestKit.assertFalse(Boolean.TRUE.equals(task.getAnswer().getIsFallback()), "R3 回答不应为兜底");
            TestKit.assertEquals(5, task.getAnswer().citations().size(), "R3 FACT 回答应为 Top-5 候选各标注一条引用");
            TestKit.assertNotNull(task.getAnswer().getLatencyMs(), "R3 应记录端到端时延");
            TestKit.assertTrue(w.messages.findByMsgId(task.getAnswer().getMsgId()).isPresent(), "R3 回答应落库 D2");
            TestKit.assertNotNull(w.cache.get(w.cache.key("图书馆几点关门", "s-r3", IntentType.FACT)), "R3 完成后应写入语义缓存");
        });

        kit.add("TC-R4", "R4", () -> {
            Wiring w = new Wiring();
            w.chunks = List.of(Fakes.chunk("c1", "d1", "只有一条候选", 0.50f));
            AnswerTask task = w.task("s-r4", "食堂几点开门");
            task.run();
            TestKit.assertEquals(TaskState.FALLBACK, task.getState(), "R4 候选不足应兜底");
            TestKit.assertTrue(Boolean.TRUE.equals(task.getAnswer().getIsFallback()), "R4 回答应标记为兜底");
            TestKit.assertTrue(w.feedbacks.updateUnsolvedStatus(task.getAnswer().getMsgId(), "IGNORED"),
                    "R4 兜底应沉淀未解决问答到 D5");
        });

        kit.add("TC-R5", "R5", () -> {
            Wiring w = new Wiring();
            w.intent = IntentType.CHITCHAT;
            AnswerTask task = w.task("s-r5", "你好呀");
            task.run();
            TestKit.assertEquals(TaskState.COMPLETED, task.getState(), "R5 非事实类也应完成");
            TestKit.assertEquals(0, task.getAnswer().citations().size(), "R5 非事实类意图不应标注帖子出处");
        });

        kit.add("TC-R6", "R6", () -> {
            Wiring w = new Wiring();
            w.audit.setStatus(AuditStatus.REVIEW);
            AnswerTask task = w.task("s-r6", "图书馆几点关门");
            task.run();
            TestKit.assertEquals(TaskState.BLOCKED, task.getState(), "审核未放行应置为已拦截");
            TestKit.assertTrue(Boolean.TRUE.equals(task.getAnswer().getIsFallback()), "拦截话术应标记为兜底");
        });

        kit.add("TC-WEB", "R4", () -> {
            Wiring w = new Wiring();
            w.chunks = List.of();
            w.configRepository = stubConfig(true);
            Chunk snippet = Fakes.chunk("web-1", "https://www.cumt.edu.cn/xxgk/xxjj.htm",
                    "学校有全日制普通本科生24000余人，各类博士、硕士研究生15000余人；有教职工3780余人。", 0.85f);
            snippet.setTitle("中国矿业大学 · 学校简介");
            snippet.setSourceUrl("https://www.cumt.edu.cn/xxgk/xxjj.htm");
            snippet.setSourceType("WEB");
            w.web.setChunks(List.of(snippet));
            AnswerTask task = w.task("s-web-1", "矿大有多少师生");
            task.run();
            TestKit.assertEquals(TaskState.COMPLETED, task.getState(), "联网命中后应生成回答");
            TestKit.assertFalse(task.getAnswer().citations().isEmpty(), "联网资料应形成引用");
            TestKit.assertEquals("https://www.cumt.edu.cn/xxgk/xxjj.htm",
                    task.getAnswer().citations().get(0).getPostUrl(), "引用应指向官网来源");
        });

        kit.add("TC-GENERAL", "R4", () -> {
            Wiring on = new Wiring();
            on.chunks = List.of();
            on.configRepository = stubConfig(true);
            AnswerTask general = on.task("s-gen-1", "矿大占地面积");
            general.run();
            TestKit.assertEquals(TaskState.COMPLETED, general.getState(), "知识不足且允许通用作答应完成");
            TestKit.assertTrue(general.getAnswer().getContent().contains("仅供参考"), "通用回答应标注仅供参考");
            TestKit.assertTrue(Boolean.TRUE.equals(general.getAnswer().getIsFallback()), "通用回答应标记为兜底");
            TestKit.assertTrue(general.getAnswer().citations().isEmpty(), "通用回答不引用知识库出处");

            Wiring off = new Wiring();
            off.chunks = List.of();
            off.configRepository = stubConfig(false);
            AnswerTask refused = off.task("s-gen-2", "矿大占地面积");
            refused.run();
            TestKit.assertEquals(TaskState.FALLBACK, refused.getState(), "关闭通用作答应直接拒答");
            TestKit.assertTrue(refused.getAnswer().getContent().contains("没有在校园墙公开内容中找到依据"),
                    "应返回拒答话术");
        });

        kit.add("TC-R7", "R7", () -> {
            Wiring w = new Wiring();
            w.llm.setFail(true);
            AnswerTask task = w.task("s-r7", "图书馆几点关门");
            task.run();
            TestKit.assertEquals(TaskState.FALLBACK, task.getState(), "模型异常应降级为兜底，不阻断问答");
            TestKit.assertTrue(Boolean.TRUE.equals(task.getAnswer().getIsFallback()), "降级回答应标记为兜底");
            TestKit.assertTrue(task.getAnswer().getContent().contains("模型服务暂不可用"), "降级原因应写入回答");
            TestKit.assertFalse(task.getAnswer().citations().isEmpty(), "降级摘要仍应保留知识出处");
        });

        kit.add("TC-RETRY", "R7", () -> {
            Wiring w = new Wiring();
            w.llm.setFail(true);
            AnswerTask task = w.task("s-retry", "图书馆几点关门");
            task.run();
            TestKit.assertEquals(TaskState.FALLBACK, task.getState(), "模型异常降级为兜底");
            w.llm.setFail(false);
            task.retry();
            TestKit.assertEquals(TaskState.FALLBACK, task.getState(), "兜底为终态，不触发隐式重试");
        });

        kit.add("TC-CANCEL", "R7", () -> {
            Wiring w = new Wiring();
            AnswerTask cancelled = w.task("s-cancel", "图书馆几点关门");
            cancelled.cancel();
            TestKit.assertEquals(TaskState.FAILED, cancelled.getState(), "非终态任务取消应置为已失败");

            AnswerTask completed = w.task("s-cancel-2", "图书馆几点关门");
            completed.run();
            completed.cancel();
            TestKit.assertEquals(TaskState.COMPLETED, completed.getState(), "终态任务取消不应改变状态");
        });

        kit.add("TC-STREAM", "R3", () -> {
            Wiring w = new Wiring();
            AnswerTask task = w.task("s-stream", "图书馆几点关门");
            StringBuilder sink = new StringBuilder();
            task.setTokenSink(sink::append);
            task.run();
            TestKit.assertEquals(TaskState.COMPLETED, task.getState(), "SSE 场景任务应完成");
            TestKit.assertTrue(sink.length() > 0, "增量 token 应通过 tokenSink 下发（F10）");
        });

        return kit.run();
    }
}
