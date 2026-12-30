package com.campuswall.qa;

import com.campuswall.qa.api.controller.FeedbackController;
import com.campuswall.qa.api.controller.OpsController;
import com.campuswall.qa.api.controller.QaController;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.FeedbackReq;
import com.campuswall.qa.api.dto.QuestionReq;
import com.campuswall.qa.api.http.QaHttpServer;
import com.campuswall.qa.application.AnswerTask;
import com.campuswall.qa.application.OpsService;
import com.campuswall.qa.application.QaService;
import com.campuswall.qa.application.RequestValidator;
import com.campuswall.qa.application.feedback.FeedbackService;
import com.campuswall.qa.application.index.KnowledgeIndexService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.knowledge.QaConfigService;
import com.campuswall.qa.application.ops.GapAnalysisService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.application.qa.ConversationService;
import com.campuswall.qa.application.qa.FollowUpService;
import com.campuswall.qa.common.TextSimilarity;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.FeedbackType;
import com.campuswall.qa.domain.model.KnowledgeGap;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.domain.repository.QaConfigRepository;
import com.campuswall.qa.infrastructure.audit.AuditAdapter;
import com.campuswall.qa.infrastructure.llm.ModelGateway;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.infrastructure.persistence.KnowledgeBaseSeeder;
import com.campuswall.qa.infrastructure.retrieval.RetrievalService;
import com.campuswall.qa.infrastructure.retrieval.VectorIndex;
import com.campuswall.qa.infrastructure.rules.QaRuleLibrary;
import com.campuswall.qa.support.Fakes;
import com.campuswall.qa.support.TestKit;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 扩展能力用例（MVP-1）：知识缺口看板（B1）、缺口生成 FAQ（B2）、负反馈闭环（B5）、
 * 推荐追问（C3）、多轮上下文（C1）与新增 HTTP 接口契约。
 * <p>全部用例零外部依赖，直接驱动真实实现，纳入 {@link AllTests} 统一执行。</p>
 */
public final class ExtensionTest {

    /** 扩展接口用例使用的本地端口（与 IntegrationTest 的 18080/18083 错开）。 */
    private static final int PORT = 18085;

    public List<TestKit.Result> run() {
        TestKit kit = new TestKit();
        kit.add("TC-GAP", "B1", this::gapClustering);
        kit.add("TC-GAP-WINDOW", "B1", this::gapWindowAndCache);
        kit.add("TC-GAP-NEG", "B1", this::gapNegativeSignal);
        kit.add("TC-GAP-FAQ", "B2", this::gapFaqDraft);
        kit.add("TC-CONV", "C1", this::conversationContext);
        kit.add("TC-CONV-TASK", "C1", this::conversationInTask);
        kit.add("TC-FOLLOWUP", "C3", this::followUps);
        kit.add("TC-ANSWER-META", "C3", this::answerMeta);
        kit.add("TC-NEG-FEEDBACK", "B5", this::negativeFeedbackCapture);
        kit.add("TC-NEG-RESOLVE", "B5", this::negativeResolve);
        kit.add("TC-TEXT-SIM", "B1", this::textSimilarity);
        kit.add("TC-HTTP-EXT", "HTTP", this::httpExtension);
        return kit.run();
    }

    // ---------------------------------------------------------------- B1 缺口

    private void gapClustering() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        GapAnalysisService service = gapService(messages, feedbacks);

        signal(messages, "a1", "校车末班车几点发车？", 0);
        signal(messages, "a2", "校车末班车几点发车", 0);
        signal(messages, "a3", "校车末班车几点发车呢", 0);
        signal(messages, "b1", "图书馆几点关门？", 0);
        Answer rejected = new Answer("r1", "s-gap", "违规内容已拦截");
        rejected.setAuditStatus(AuditStatus.REJECT);
        rejected.setIsFallback(Boolean.TRUE);
        messages.saveAnswerWithCitations(rejected);
        messages.saveQuestionForAnswer("r1", "违规问题");

        List<KnowledgeGap> gaps = service.listGaps(7, 20);
        TestKit.assertEquals(1, gaps.size(), "只有达到 3 条的相似问题应聚合为一个缺口，拦截问答不计入");
        KnowledgeGap gap = gaps.get(0);
        TestKit.assertEquals(3, gap.count(), "簇内应合并 3 条相似兜底信号");
        TestKit.assertEquals("后勤", gap.category(), "校车相关缺口应建议为后勤分类");
        TestKit.assertFalse(gap.samples().isEmpty(), "缺口应携带示例问法");
        TestKit.assertTrue(gap.score() > 0, "缺口排序分应大于 0");
        TestKit.assertTrue(gap.clusterId().startsWith("gap-"), "缺口簇应有稳定标识");
        TestKit.assertEquals(1, service.countGaps(7), "缺口总数应与列表一致");
    }

    private void gapWindowAndCache() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        GapAnalysisService service = gapService(messages, null);

        // 10 天前的信号：7 天窗口不可见，30 天窗口可见
        signal(messages, "w1", "南湖校区快递点在哪里", 10);
        signal(messages, "w2", "南湖校区快递点在哪里？", 10);
        signal(messages, "w3", "南湖校区快递点在哪里呢", 10);
        TestKit.assertEquals(0, service.listGaps(7, 20).size(), "7 天窗口不应包含 10 天前的信号");
        TestKit.assertEquals(1, service.listGaps(30, 20).size(), "30 天窗口应包含 10 天前的信号");

        // 缓存：新增 7 天内的信号后，未失效前不重算；失效后立即出现
        signal(messages, "n1", "校车早班车几点发车？", 0);
        signal(messages, "n2", "校车早班车几点发车", 0);
        signal(messages, "n3", "校车早班车几点发车呢", 0);
        TestKit.assertEquals(0, service.listGaps(7, 20).size(), "缓存有效期内应复用上次结果");
        service.invalidate();
        TestKit.assertEquals(1, service.listGaps(7, 20).size(), "缓存失效后应包含新信号");
    }

    private void gapNegativeSignal() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        GapAnalysisService service = gapService(messages, feedbacks);

        signal(messages, "g1", "助学贷款怎么申请？", 0);
        signal(messages, "g2", "助学贷款怎么申请", 0);
        signal(messages, "g3", "助学贷款怎么申请呢", 0);
        feedbacks.saveNegative(NegativeFeedback.pending("nf-1", "g1", "助学贷款怎么申请？", "旧回答", "答案过时"));

        KnowledgeGap gap = service.listGaps(7, 20).get(0);
        TestKit.assertEquals(1, gap.negativeCount(), "负反馈应计入缺口的点踩数");
        TestKit.assertEquals("奖助", gap.category(), "助学贷款应建议为奖助分类");

        // 负反馈单独也能构成缺口信号（3 条点踩）
        InMemoryRepositories.InMemoryMessageRepository onlyNegatives = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository negativeRepo = new InMemoryRepositories.InMemoryFeedbackRepository();
        GapAnalysisService negativeOnly = gapService(onlyNegatives, negativeRepo);
        negativeRepo.saveNegative(NegativeFeedback.pending("nf-a", "m-a", "浴室热水几点供应？", "旧回答", ""));
        negativeRepo.saveNegative(NegativeFeedback.pending("nf-b", "m-b", "浴室热水几点供应", "旧回答", ""));
        negativeRepo.saveNegative(NegativeFeedback.pending("nf-c", "m-c", "浴室热水几点供应呢", "旧回答", ""));
        List<KnowledgeGap> negativeGaps = negativeOnly.listGaps(7, 20);
        TestKit.assertEquals(1, negativeGaps.size(), "3 条负反馈应聚合为缺口");
        TestKit.assertEquals(3, negativeGaps.get(0).negativeCount(), "负反馈条数应全部计入");
    }

    // ---------------------------------------------------------------- B2 缺口生成 FAQ

    private void gapFaqDraft() {
        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        KnowledgeManageService knowledge = new KnowledgeManageService();
        knowledge.setRepository(knowledgeRepo);
        OpsManageService manage = new OpsManageService();
        manage.setOperationLogRepository(new InMemoryRepositories.InMemoryOperationLogRepository());
        OpsService ops = new OpsService();
        ops.setOpsManageService(manage);
        ops.setKnowledgeManageService(knowledge);

        Map<String, Object> draft = ops.gapFaqDraft("  校车末班车几点发车？ ", "");
        TestKit.assertEquals("校车末班车几点发车？", draft.get("question"), "草稿应保留代表问法并去除首尾空白");
        TestKit.assertEquals("后勤", draft.get("category"), "未指定分类时应按问法给出建议分类");
        TestKit.assertEquals(Boolean.FALSE, draft.get("enabled"), "缺口草稿默认不启用，待补全答案后发布");
        TestKit.assertTrue(draft.get("existing") == null, "同问法不存在时不应回传原条目");
        TestKit.assertThrows(IllegalArgumentException.class, () -> ops.gapFaqDraft("  ", ""),
                "缺口问法为空应校验失败");

        knowledge.saveFaq(new FaqEntry("faq-1", "校车末班车几点发车", "每天 23:00 发车。", "后勤", "", true));
        Map<String, Object> again = ops.gapFaqDraft("校车末班车几点发车？", "后勤");
        TestKit.assertNotNull(again.get("existing"), "同问法已存在时应回传原条目供跳转编辑");
        TestKit.assertEquals(1, ops.listFaqs().size(), "生成草稿不应直接写入知识库");
    }

    // ---------------------------------------------------------------- C1 多轮上下文

    private void conversationContext() {
        ConversationService conversation = new ConversationService();
        TestKit.assertTrue(ConversationService.needsContext("食堂呢"), "指代词应触发上下文补全");
        TestKit.assertTrue(ConversationService.needsContext("在哪"), "过短问题应视为追问");
        TestKit.assertFalse(ConversationService.needsContext("图书馆今天几点关门"), "完整问题不应补全上下文");
        TestKit.assertEquals("图书馆今天几点关门", conversation.contextualQuery("s-c", "图书馆今天几点关门"),
                "无上下文时应原样返回");

        conversation.remember("s-c", "图书馆几点关门？", "22:00 闭馆");
        TestKit.assertEquals("图书馆几点关门？ 食堂呢", conversation.contextualQuery("s-c", "食堂呢"),
                "追问应拼接上一轮问题作为检索上下文");
        for (int i = 2; i <= 8; i++) {
            conversation.remember("s-c", "问题" + i, "回答" + i);
        }
        TestKit.assertEquals(ConversationService.MAX_TURNS, conversation.turnCount("s-c"),
                "上下文最多保留最近 6 轮");
        conversation.clear("s-c");
        TestKit.assertEquals(0, conversation.turnCount("s-c"), "清空后轮数应为 0");
    }

    private void conversationInTask() {
        ConversationService conversation = new ConversationService();
        conversation.remember("s-mt", "图书馆几点关门？", "22:00 闭馆");
        AnswerTask task = task("s-mt", "食堂呢", conversation);
        task.run();
        TestKit.assertTrue(task.getQuestion().getRewritten().contains("图书馆几点关门"),
                "多轮追问的检索问句应包含上一轮实体");
        TestKit.assertEquals("食堂呢", task.getQuestion().getText(), "原文保持不变，FAQ 命中与审核仍按原文");
    }

    // ---------------------------------------------------------------- C3 推荐追问

    private void followUps() {
        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        knowledgeRepo.saveFaq(new FaqEntry("f-1", "图书馆几点开门", "8:00 开门", "图书馆", "", true));
        knowledgeRepo.saveFaq(new FaqEntry("f-2", "图书馆怎么借书", "自助借还机", "图书馆", "", true));
        knowledgeRepo.saveFaq(new FaqEntry("f-3", "食堂几点开门", "6:30 开门", "后勤", "", true));
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        messages.saveQuestion(new Question("h-1", "s-f", "校车几点发车？"));

        FollowUpService service = new FollowUpService();
        service.setKnowledgeRepository(knowledgeRepo);
        service.setMessageRepository(messages);

        Answer pass = new Answer("m-f", "s-f", "8:00-22:00");
        List<String> suggestions = service.suggest("图书馆几点关门？", pass);
        TestKit.assertFalse(suggestions.isEmpty(), "PASS 回答应推荐追问");
        TestKit.assertTrue(suggestions.size() <= 3, "推荐追问最多 3 条");
        TestKit.assertFalse(suggestions.contains("图书馆几点关门？"), "应排除当前问题");
        TestKit.assertTrue(suggestions.contains("图书馆几点开门"), "字面相似的 FAQ 问法应被推荐");

        Answer fallback = new Answer("m-fb", "s-f", "兜底话术");
        fallback.setIsFallback(Boolean.TRUE);
        TestKit.assertTrue(service.suggest("图书馆几点关门？", fallback).isEmpty(), "兜底回答不推荐追问");
        Answer reject = new Answer("m-rj", "s-f", "拦截话术");
        reject.setAuditStatus(AuditStatus.REJECT);
        TestKit.assertTrue(service.suggest("图书馆几点关门？", reject).isEmpty(), "拦截回答不推荐追问");
    }

    private void answerMeta() {
        ResponseAssembler assembler = new ResponseAssembler();
        Question question = new Question("q-meta", "s-meta", "校车几点发车？");
        question.normalize();

        Answer faq = new Answer("m-faq", "s-meta", "7:30 发车");
        faq.addCitation(new com.campuswall.qa.domain.model.Citation("c1", "FAQ", "campus-faq", 1f));
        AnswerResp faqResp = assembler.assemble(question, faq, List.of("校车末班车几点发车？"));
        TestKit.assertEquals("FAQ", faqResp.answerType(), "FAQ 直出应标注 FAQ 类型");
        TestKit.assertEquals(1, faqResp.followUps().size(), "推荐追问应透传到响应");

        Answer rag = new Answer("m-rag", "s-meta", "回答");
        rag.addCitation(new com.campuswall.qa.domain.model.Citation("c2", "p1", "url", 0.5f));
        TestKit.assertEquals("RAG", assembler.assemble(question, rag).answerType(), "知识库回答应标注 RAG");

        Answer fallback = new Answer("m-fb2", "s-meta", "兜底");
        fallback.setIsFallback(Boolean.TRUE);
        TestKit.assertEquals("FALLBACK", assembler.assemble(question, fallback).answerType(), "兜底应标注 FALLBACK");

        Answer review = new Answer("m-rv", "s-meta", "转人工");
        review.setAuditStatus(AuditStatus.REVIEW);
        TestKit.assertEquals("REVIEW", assembler.assemble(question, review).answerType(), "转人工应标注 REVIEW");

        Answer reject = new Answer("m-rj2", "s-meta", "拦截");
        reject.setAuditStatus(AuditStatus.REJECT);
        TestKit.assertEquals("REJECT", assembler.assemble(question, reject).answerType(), "拦截应标注 REJECT");

        AnswerResp empty = assembler.assemble(question, null);
        TestKit.assertEquals("REVIEW", empty.answerType(), "空回答按 REVIEW 处理");
        TestKit.assertTrue(empty.followUps().isEmpty(), "空回答不推荐追问");
    }

    // ---------------------------------------------------------------- B5 负反馈

    private void negativeFeedbackCapture() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        Answer answer = new Answer("m-neg", "s-neg", "旧的回答");
        messages.saveAnswerWithCitations(answer);
        messages.saveQuestionForAnswer("m-neg", "助学金什么时候发");

        FeedbackService service = new FeedbackService();
        service.setFeedbackRepository(feedbacks);
        service.setMessageRepository(messages);

        service.submit(new FeedbackReq("m-neg", FeedbackType.LIKE, 1, ""));
        TestKit.assertEquals(0, feedbacks.countNegative(), "点赞不应计入负反馈");

        service.submit(new FeedbackReq("m-neg", FeedbackType.DISLIKE, -1, "答案过时"));
        service.submit(new FeedbackReq("m-neg", FeedbackType.DISLIKE, -1, "重复点踩"));
        TestKit.assertEquals(1, feedbacks.countNegative(), "同一回答多次点踩只计一条");

        NegativeFeedback item = feedbacks.listNegative(1, 10).get(0);
        TestKit.assertEquals("助学金什么时候发", item.question(), "负反馈应关联提问原文");
        TestKit.assertEquals("旧的回答", item.answer(), "负反馈应保留被点踩回答");
        TestKit.assertEquals("答案过时", item.comment(), "负反馈应保留用户备注");
        TestKit.assertEquals(NegativeFeedback.STATUS_PENDING, item.status(), "新负反馈应为待处理");
        TestKit.assertEquals(1, feedbacks.pendingNegatives().size(), "待处理负反馈应可被缺口分析读取");
    }

    private void negativeResolve() {
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        KnowledgeManageService knowledge = new KnowledgeManageService();
        knowledge.setRepository(knowledgeRepo);
        OpsManageService manage = new OpsManageService();
        manage.setFeedbackRepository(feedbacks);
        manage.setOperationLogRepository(new InMemoryRepositories.InMemoryOperationLogRepository());
        OpsService ops = new OpsService();
        ops.setOpsManageService(manage);
        ops.setKnowledgeManageService(knowledge);

        feedbacks.saveNegative(NegativeFeedback.pending("nf-1", "m-1", "助学金什么时候发", "旧回答", "不对"));
        feedbacks.saveNegative(NegativeFeedback.pending("nf-2", "m-2", "校园卡怎么补办", "旧回答", ""));

        TestKit.assertThrows(IllegalArgumentException.class,
                () -> ops.resolveNegative("nf-1", "FIXED", " ", "奖助"), "修正入库缺标准答案应校验失败");
        TestKit.assertTrue(ops.resolveNegative("absent", "IGNORE", null, null).isEmpty(), "不存在的负反馈应返回空");

        Optional<NegativeFeedback> fixed = ops.resolveNegative("nf-1", "FIXED", "每月 15 日发放。", "奖助");
        TestKit.assertTrue(fixed.isPresent(), "修正入库后应返回最新记录");
        TestKit.assertEquals(NegativeFeedback.STATUS_FIXED, fixed.get().status(), "负反馈应标记已修正");
        TestKit.assertEquals(1, knowledge.listFaqs().size(), "修正入库应沉淀 FAQ");
        TestKit.assertEquals("每月 15 日发放。", knowledge.listFaqs().get(0).answer(), "FAQ 答案应为修正内容");

        ops.resolveNegative("nf-1", "FIXED", "每月 20 日发放。", "奖助");
        TestKit.assertEquals(1, knowledge.listFaqs().size(), "同问法再次修正应覆盖答案而非新增");

        Optional<NegativeFeedback> ignored = ops.resolveNegative("nf-2", "IGNORE", null, "奖助");
        TestKit.assertTrue(ignored.isPresent(), "标记正确应返回最新记录");
        TestKit.assertEquals(NegativeFeedback.STATUS_IGNORED, ignored.get().status(), "标记正确后应关闭负反馈");
        TestKit.assertEquals(0, feedbacks.pendingNegatives().size(), "全部处置后待处理负反馈应为 0");
    }

    private void textSimilarity() {
        TestKit.assertEquals("校车几点发车", TextSimilarity.normalize(" 校车几点发车？！ "), "归一化应去空白与标点");
        TestKit.assertTrue(TextSimilarity.similarity("校车几点发车", "校车几点发车？") > 0.99, "同一问法相似度应接近 1");
        TestKit.assertTrue(TextSimilarity.similarity("校车几点发车", "食堂几点开门") < 0.3, "不同问法相似度应较低");
        TestKit.assertEquals(0.0, TextSimilarity.similarity("", "校车"), "空文本相似度为 0");
        TestKit.assertEquals(0.0, TextSimilarity.similarity("校车", "校园卡丢失以后应该去哪里补办"), "长度差超过 2 倍判为不相似");
    }

    // ---------------------------------------------------------------- HTTP 契约

    private void httpExtension() {
        try {
            doHttpExtension();
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private void doHttpExtension() throws Exception {
        InMemoryRepositories.InMemorySessionRepository sessions = new InMemoryRepositories.InMemorySessionRepository();
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        InMemoryRepositories.InMemoryChunkRepository chunks = new InMemoryRepositories.InMemoryChunkRepository();
        VectorIndex vectorIndex = new VectorIndex("campus_wall_chunks", 1);
        List<Chunk> seed = KnowledgeBaseSeeder.seed();
        chunks.saveAll(seed);
        vectorIndex.upsert(seed);

        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        knowledgeRepo.saveFaq(new FaqEntry("faq-bus", "校车末班车几点发车", "每天 23:00 从北门发车。", "后勤", "", true));
        KnowledgeManageService knowledge = new KnowledgeManageService();
        knowledge.setRepository(knowledgeRepo);
        knowledge.setChunkRepository(chunks);
        knowledge.setChunkIndex(vectorIndex);
        knowledge.rebuildIndex();

        QaConfigRepository configRepo = new InMemoryRepositories.InMemoryQaConfigRepository();
        QaConfigService configService = new QaConfigService();
        configService.setRepository(configRepo);

        QaRuleLibrary rules = new QaRuleLibrary();
        rules.setFaqLibrary(knowledgeRepo);
        AuditAdapter audit = new AuditAdapter();
        audit.setRuleLibrary(rules);

        ConversationService conversation = new ConversationService();
        FollowUpService followUp = new FollowUpService();
        followUp.setKnowledgeRepository(knowledgeRepo);
        followUp.setMessageRepository(messages);

        QaService qaService = new QaService();
        qaService.setValidator(new RequestValidator(sessions));
        qaService.setSessionRepository(sessions);
        qaService.setMessageRepository(messages);
        qaService.setFeedbackRepository(feedbacks);
        qaService.setPreprocessor(new ProblemPreprocessor());
        RetrievalService retrieval = new RetrievalService();
        retrieval.setVectorIndex(vectorIndex);
        retrieval.setChunkRepository(chunks);
        qaService.setRetriever(new HybridRetrieverService(retrieval));
        qaService.setPromptBuilder(new PromptAssembler("qa-citation-v1"));
        qaService.setLlmStream(new LlmStreamService(new ModelGateway()));
        qaService.setCitationService(new AuditCitationService());
        qaService.setAuditClient(audit);
        qaService.setRuleLibrary(rules);
        qaService.setResponseAssembler(new ResponseAssembler());
        qaService.setQaConfigRepository(configRepo);
        qaService.setConversationService(conversation);
        qaService.setFollowUpService(followUp);

        GapAnalysisService gaps = new GapAnalysisService();
        gaps.setMessageRepository(messages);
        gaps.setFeedbackRepository(feedbacks);

        OpsManageService manage = new OpsManageService();
        manage.setFeedbackRepository(feedbacks);
        manage.setMessageRepository(messages);
        manage.setGapAnalysisService(gaps);
        manage.setOperationLogRepository(new InMemoryRepositories.InMemoryOperationLogRepository());
        OpsService ops = new OpsService();
        ops.setOpsManageService(manage);
        ops.setKnowledgeManageService(knowledge);
        ops.setQaConfigService(configService);
        ops.setIndexService(new KnowledgeIndexService());

        FeedbackService feedbackService = new FeedbackService();
        feedbackService.setFeedbackRepository(feedbacks);
        feedbackService.setMessageRepository(messages);

        QaHttpServer server = new QaHttpServer(new QaController(qaService),
                new FeedbackController(feedbackService), new OpsController(ops), PORT, "test-admin");
        server.start();
        try {
            Resp denied = call("GET", "/api/admin/gaps?days=7", null, null);
            TestKit.assertEquals(401, denied.status(), "缺口接口缺少密钥应返回 401");

            Resp badDays = call("GET", "/api/admin/gaps?days=0", null, "test-admin");
            TestKit.assertEquals(400, badDays.status(), "缺口窗口非法应返回 400");

            feedbacks.saveNegative(NegativeFeedback.pending("nf-http", "m-http", "校车末班车几点发车？",
                    "旧回答", "时间不对"));
            Resp gapList = call("GET", "/api/admin/gaps?days=7&limit=20", null, "test-admin");
            TestKit.assertEquals(200, gapList.status(), "缺口看板应返回 200");
            TestKit.assertTrue(gapList.body().contains("\"total\":"), "缺口看板应返回总数");
            TestKit.assertFalse(gapList.body().contains("旧回答"), "缺口看板不得回传被点踩回答原文");

            Resp draftBad = call("POST", "/api/admin/gaps/faq", "{\"question\":\"  \"}", "test-admin");
            TestKit.assertEquals(400, draftBad.status(), "缺口问法为空应返回 400");

            Resp draft = call("POST", "/api/admin/gaps/faq", "{\"question\":\"校车末班车几点发车？\"}", "test-admin");
            TestKit.assertEquals(200, draft.status(), "生成 FAQ 草稿应返回 200");
            TestKit.assertTrue(draft.body().contains("\"question\":\"校车末班车几点发车？\""), "草稿应回传代表问法");
            TestKit.assertTrue(draft.body().contains("\"existing\""), "已存在同问法时应回传原条目");

            Resp negativeDenied = call("GET", "/api/admin/feedback/negative?page=1&size=10", null, null);
            TestKit.assertEquals(401, negativeDenied.status(), "负反馈列表缺少密钥应返回 401");

            Resp negativeList = call("GET", "/api/admin/feedback/negative?page=1&size=10", null, "test-admin");
            TestKit.assertEquals(200, negativeList.status(), "负反馈列表应返回 200");
            TestKit.assertTrue(negativeList.body().contains("校车末班车几点发车？"), "负反馈列表应展示提问");
            TestKit.assertTrue(negativeList.body().contains("\"status\":\"PENDING\""), "负反馈列表应返回处理状态");

            Resp resolveBad = call("POST", "/api/admin/feedback/resolve", "{\"feedbackId\":\"nf-http\"}", "test-admin");
            TestKit.assertEquals(400, resolveBad.status(), "缺少处置结论应返回 400");

            Resp resolveAbsent = call("POST", "/api/admin/feedback/resolve",
                    "{\"feedbackId\":\"absent\",\"verdict\":\"IGNORE\"}", "test-admin");
            TestKit.assertEquals(404, resolveAbsent.status(), "不存在的负反馈应返回 404");

            Resp resolveNoAnswer = call("POST", "/api/admin/feedback/resolve",
                    "{\"feedbackId\":\"nf-http\",\"verdict\":\"FIXED\"}", "test-admin");
            TestKit.assertEquals(400, resolveNoAnswer.status(), "修正入库缺少标准答案应返回 400");

            Resp resolveFixed = call("POST", "/api/admin/feedback/resolve",
                    "{\"feedbackId\":\"nf-http\",\"verdict\":\"FIXED\",\"answer\":\"每天 23:30 从北门发车。\",\"category\":\"后勤\"}",
                    "test-admin");
            TestKit.assertEquals(200, resolveFixed.status(), "负反馈修正入库应返回 200");
            TestKit.assertTrue(resolveFixed.body().contains("\"status\":\"FIXED\""), "修正后负反馈状态应为 FIXED");

            AnswerResp fixedAnswer = qaService.ask(new QuestionReq("s-neg-http", "u-neg-http",
                    "校车末班车几点发车？", null, null, Map.of()));
            TestKit.assertEquals("每天 23:30 从北门发车。", fixedAnswer.answerText(), "修正后的标准答案应可被问答直接命中");
            TestKit.assertEquals("FAQ", fixedAnswer.answerType(), "FAQ 直出应标注回答类型");

            Resp askResp = call("POST", "/api/qa/ask",
                    "{\"sessionId\":\"s-http-ext\",\"userId\":\"u-http-ext\",\"questionText\":\"图书馆开放时间\"}", null);
            TestKit.assertEquals(200, askResp.status(), "问答接口应返回 200");
            TestKit.assertTrue(askResp.body().contains("\"followUps\""), "问答响应应包含推荐追问字段");
            TestKit.assertTrue(askResp.body().contains("\"answerType\""), "问答响应应包含回答类型字段");

            Resp followClick = call("POST", "/api/qa/followup",
                    "{\"question\":\"校车末班车几点发车？\",\"userId\":\"u-http-ext\"}", null);
            TestKit.assertEquals(200, followClick.status(), "追问埋点接口应返回 200");

            Resp followClickBad = call("POST", "/api/qa/followup", "{}", null);
            TestKit.assertEquals(400, followClickBad.status(), "追问内容为空应返回 400");

            Resp logs = call("GET", "/api/admin/logs?category=QA&size=50", null, "test-admin");
            TestKit.assertEquals(200, logs.status(), "日志接口应返回 200");
            TestKit.assertTrue(logs.body().contains("FOLLOWUP_CLICK"), "推荐追问点击应写入问答留痕");

            Resp console = call("GET", "/", null, null);
            TestKit.assertEquals(200, console.status(), "问答控制台应返回 200");
            TestKit.assertTrue(console.body().contains("猜你想问"), "控制台应展示推荐追问区域");
            TestKit.assertTrue(console.body().contains("这个回答有帮助吗"), "控制台应提供负反馈入口");

            Resp admin = call("GET", "/admin", null, null);
            TestKit.assertEquals(200, admin.status(), "管理后台应返回 200");
            TestKit.assertTrue(admin.body().contains("知识缺口"), "管理后台应包含知识缺口菜单");
            TestKit.assertTrue(admin.body().contains("负反馈处理"), "管理后台应包含负反馈处理面板");
            TestKit.assertFalse(admin.body().contains("导出"), "合规要求：不得提供导出入口");
        } finally {
            server.stop();
        }
    }

    // ---------------------------------------------------------------- 组装辅助

    private static GapAnalysisService gapService(InMemoryRepositories.InMemoryMessageRepository messages,
                                                 InMemoryRepositories.InMemoryFeedbackRepository feedbacks) {
        GapAnalysisService service = new GapAnalysisService();
        service.setMessageRepository(messages);
        service.setFeedbackRepository(feedbacks);
        return service;
    }

    /** 写入一条兜底信号：回答 + 提问关联 + 时间偏移（天）。 */
    private static void signal(InMemoryRepositories.InMemoryMessageRepository messages, String msgId,
                               String question, int daysAgo) {
        Answer answer = new Answer(msgId, "s-gap", "暂未收录该问题");
        answer.setIsFallback(Boolean.TRUE);
        answer.setConfidence(0.2f);
        answer.setAuditStatus(AuditStatus.PASS);
        answer.setCreatedAt(LocalDateTime.now().minusDays(daysAgo));
        messages.saveAnswerWithCitations(answer);
        messages.saveQuestionForAnswer(msgId, question);
    }

    /** 最小可运行的问答任务（固定候选切片，验证上下文补全对检索问句的影响）。 */
    private static AnswerTask task(String sessionId, String text, ConversationService conversation) {
        InMemoryRepositories.InMemorySessionRepository sessions = new InMemoryRepositories.InMemorySessionRepository();
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            chunks.add(Fakes.chunk("c" + i, "d" + i, "图书馆开放时间说明 " + i, 1.0f - i * 0.1f));
        }
        AnswerTask task = new AnswerTask(sessionId, text);
        task.setValidator(new RequestValidator(sessions));
        task.setPreprocessor(new ProblemPreprocessor());
        task.setRetriever(new HybridRetrieverService(new Fakes.FixedRetriever(chunks)));
        task.setPromptBuilder(new PromptAssembler("qa-citation-v1"));
        task.setLlmStream(new LlmStreamService(new Fakes.ScriptedLlm()));
        task.setCitationService(new AuditCitationService());
        task.setAuditClient(new Fakes.ScriptedAudit());
        task.setMessageRepository(messages);
        task.setFeedbackRepository(new InMemoryRepositories.InMemoryFeedbackRepository());
        task.setResponseAssembler(new ResponseAssembler());
        task.setConversationService(conversation);
        return task;
    }

    /** 极简 HTTP 调用封装（返回状态码与响应体）。 */
    private static Resp call(String method, String path, String body, String adminKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URI("http://localhost:" + PORT + path).toURL().openConnection();
        conn.setRequestMethod(method);
        if (adminKey != null) {
            conn.setRequestProperty("X-Admin-Key", adminKey);
        }
        if (body != null) {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String text = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        conn.disconnect();
        return new Resp(status, text);
    }

    /** HTTP 调用结果。 */
    private record Resp(int status, String body) {
    }
}
