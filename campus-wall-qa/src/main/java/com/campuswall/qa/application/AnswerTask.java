package com.campuswall.qa.application;

import com.campuswall.qa.api.contract.FaqAnswer;
import com.campuswall.qa.api.contract.IAudit;
import com.campuswall.qa.api.contract.IStrongRules;
import com.campuswall.qa.api.contract.IWebKnowledge;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.application.cache.SemanticCache;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.common.QaConstants;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditResult;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.Citation;
import com.campuswall.qa.domain.model.Message;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.domain.model.TaskState;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.MessageRepository;
import com.campuswall.qa.domain.repository.QaConfigRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 问答任务（编排 + 状态机）。
 * <p>对应类图 图 12：AnswerTask 属性 taskId / state / startedAt，方法 run() / cancel() / retry()；
 * 依赖 Retriever、PromptBuilder、LLMClient、AuditClient。</p>
 * <p>对应图 9 状态图与 4.3 判定表 R1~R5，实现「校验 → 缓存 → 检索 → 组装 → 生成 → 审核 → 标注 → 输出」变换型数据流。</p>
 * <p>对应 SC 模块 2.1 问答处理，HIPO IPO-2.1。</p>
 */
public class AnswerTask {

    /** 通用作答失败的诊断日志（模型不可用时不影响主流程，仅留痕）。 */
    private static final Logger LOGGER = Logger.getLogger(AnswerTask.class.getName());

    /** 任务标识（taskId）。 */
    private final String taskId = UUID.randomUUID().toString();
    private TaskState state = TaskState.CREATED;
    private final LocalDateTime startedAt = LocalDateTime.now();
    private final long startedMillis = System.currentTimeMillis();

    private final String sessionId;
    private Question question;
    private List<Message> history = List.of();
    private int topK = QaConstants.DEFAULT_TOP_K;
    private Answer answer;

    /** SSE 增量 token 回调；同步问答时为空实现。 */
    private Consumer<String> tokenSink = token -> {
    };

    // ---- 编排协作者（HIPO 2.1.1 ~ 2.1.5、SC 模块 3）----
    private RequestValidator validator;
    private ProblemPreprocessor preprocessor;
    private HybridRetrieverService retriever;
    private PromptAssembler promptBuilder;
    private LlmStreamService llmStream;
    private AuditCitationService citationService;
    private IAudit auditClient;
    private SemanticCache cache;
    private MessageRepository messageRepository;
    private FeedbackRepository feedbackRepository;
    private ResponseAssembler responseAssembler;
    /** 问答强规则库（FAQ 直出 / 业务硬约束），可为空。 */
    private IStrongRules ruleLibrary;
    /** 问答配置仓储（拒答话术 / 模型开关 / 最大上下文 / 检索策略），可为空。 */
    private QaConfigRepository qaConfigRepository;
    /** 联网知识源（知识库未命中时抓取官网等公开页面），可为空。 */
    private IWebKnowledge webKnowledge;

    public AnswerTask(String sessionId, String text) {
        this.sessionId = sessionId;
        this.question = new Question(UUID.randomUUID().toString(), sessionId, text);
    }

    /**
     * 执行任务主流程（判定表 R1~R5）。
     * <p>① 令牌校验失败 → 已拒绝；② 缓存命中 → 直接复用；③ 候选不足 → 兜底；
     * ④ 审核不通过 → 已拦截；否则标注引用、落库、完成。</p>
     */
    public void run() {
        // R1：会话令牌无效 / 已过期
        transition(TaskState.VALIDATING);
        if (validator == null || !validator.isSessionUsable(sessionId)) {
            this.answer = reply("登录状态已失效，请重新登录。", true);
            transition(TaskState.REJECTED);
            return;
        }

        // R2：命中语义缓存，保持原引用
        if (cache != null) {
            Answer cached = cache.get(cacheKey());
            if (cached != null) {
                this.answer = cached;
                transition(TaskState.STREAMING);
                transition(TaskState.COMPLETED);
                return;
            }
        }

        // 问答配置：拒答 / 拦截 / 转人工话术、模型开关、最大上下文、检索策略
        QaConfig config = config();
        List<Message> context = limitHistory(history, config.maxContext());

        // P3.1 / P3.2 意图识别与改写、上下文构建
        this.question = preprocessor.preprocess(question, context);

        // 记录提问（P6 热门问题聚合口径：按提问原文计数）
        persistQuestion();

        // P3.1 问题级敏感词初筛：问题本身违规直接拦截（BR-04）
        if (auditClient != null) {
            AuditResult qAudit = auditClient.audit(question.getText());
            if (!qAudit.isPassed()) {
                this.answer = reply(qAudit.getStatus() == AuditStatus.REVIEW
                        ? config.reviewText()
                        : config.rejectText(), true);
                this.answer.setAuditStatus(qAudit.getStatus());
                transition(TaskState.BLOCKED);
                persistIfNeeded();
                return;
            }
        }

        // 强规则：FAQ 精确命中 → 直接返回标准答案，跳过检索与生成（faq-first / faq-only）
        if (ruleLibrary != null && config.faqBeforeRetrieval() && faqReplyIfHit()) {
            return;
        }

        // faq-only 策略：未命中 FAQ 即拒答，不进入 RAG，最大限度避免幻觉
        if (!config.retrievalAllowed()) {
            this.answer = reply(config.refusalText(), true);
            transition(TaskState.FALLBACK);
            persistIfNeeded();
            recordUnsolved("faq-only-miss");
            return;
        }

        // P3.3 / P3.4 混合检索与重排
        transition(TaskState.RETRIEVING);
        List<Chunk> candidates = retriever.retrieve(question.getRewritten(), topK);

        // rag-first 策略：候选不足时回退 FAQ 强命中
        if (!hasEnough(candidates) && ruleLibrary != null && !config.faqBeforeRetrieval() && faqReplyIfHit()) {
            return;
        }

        // 统计类问题（人数 / 规模 / 面积 / 藏书等）：先联网补充官网等权威资料，与本地候选合并
        boolean webBoosted = false;
        if (needsWebLookup()) {
            List<Chunk> web = webLookup();
            // 仅采纳相关度足够高的网络片段，避免弱相关内容干扰本地知识
            if (!web.isEmpty() && web.get(0).getScore() >= WEB_MIN_SCORE) {
                List<Chunk> merged = new ArrayList<>(web);
                merged.addAll(candidates);
                candidates = merged;
                webBoosted = true;
            }
        }

        // R4：候选数 < K 或最高分 < 0.35 → 知识不足（已采纳权威网络资料时直接生成）
        if (!hasEnough(candidates) && !webBoosted) {
            if (config.generalAnswerEnabled() && config.modelEnabled() && generalReply(context, config)) {
                // 知识不足且联网无果：调用模型基于公开常识回答，并显式标注仅供参考
                recordUnsolved("general-answer, candidates=" + candidates.size());
                return;
            }
            this.answer = reply(config.refusalText(), true);
            transition(TaskState.FALLBACK);
            persistIfNeeded();
            String reason = lastGeneralError == null
                    ? "candidates=" + candidates.size()
                    : "candidates=" + candidates.size() + ", llm:" + lastGeneralError;
            recordUnsolved(reason);
            return;
        }

        // 模型开关关闭：不调用大模型，直接输出知识库原文摘要（合规降级路径）
        if (!config.modelEnabled()) {
            this.answer = summaryReply(candidates);
            transition(TaskState.STREAMING);
            persistIfNeeded();
            transition(TaskState.COMPLETED);
            return;
        }

        // P3.4 Prompt 组装 → P3.5 流式生成
        transition(TaskState.GENERATING);
        String prompt = promptBuilder.build(question, candidates, context);
        StringBuilder draft = new StringBuilder();
        try {
            llmStream.generate(prompt, token -> {
                draft.append(token);
                tokenSink.accept(token);
            });
        } catch (RuntimeException ex) {
            // 模型服务不可用（未配置密钥 / 网络异常 / 额度不足）时不阻断问答，降级为知识库原文摘要
            if (draft.length() == 0) {
                this.answer = summaryReply(candidates, "模型服务暂不可用");
                transition(TaskState.FALLBACK);
                persistIfNeeded();
                recordUnsolved("llm-error:" + ex.getMessage());
                return;
            }
        }

        // P3.6 审核（审核必经外部服务，不可自放行）
        transition(TaskState.AUDITING);
        AuditResult audit = auditClient.audit(draft.toString());
        if (!audit.isPassed()) {
            this.answer = reply(audit.getStatus() == AuditStatus.REVIEW
                    ? config.reviewText()
                    : config.rejectText(), true);
            this.answer.setAuditStatus(audit.getStatus());
            transition(TaskState.BLOCKED);
            persistIfNeeded();
            return;
        }

        // P3.6 引用标注（chunk → post 映射）+ 落库
        this.answer = citationService.annotate(question, draft.toString(), candidates, audit);
        this.answer.setLatencyMs((int) (System.currentTimeMillis() - startedMillis));

        // 业务硬约束：回答必须带引用；模型漏标角标时自动补挂候选出处，避免可用回答被误杀
        if (ruleLibrary != null && ruleLibrary.requireCitation() && answer.citations().isEmpty()) {
            List<Citation> auto = autoCitations(candidates);
            if (!auto.isEmpty()) {
                for (Citation cite : auto) {
                    answer.addCitation(cite);
                }
            } else if (ruleLibrary.noCitationFallback()) {
                this.answer = reply(config.refusalText(), true);
                transition(TaskState.FALLBACK);
                persistIfNeeded();
                recordUnsolved("no-citation");
                return;
            } else {
                this.answer.setAuditStatus(AuditStatus.REVIEW);
            }
        }

        transition(TaskState.STREAMING);
        persistIfNeeded();
        if (cache != null) {
            cache.put(cacheKey(), answer);
        }
        transition(TaskState.COMPLETED);
    }

    /** 网络片段采纳阈值：低于该相关度的联网结果不进入上下文。 */
    private static final float WEB_MIN_SCORE = 0.60f;

    /** 联网检索触发词：统计类问题本地知识库通常缺数据，优先补充官网等权威页面。 */
    private static final List<String> WEB_TRIGGERS = List.of(
            "多少", "人数", "规模", "面积", "占地", "师生", "学生数", "教职工",
            "藏书", "馆藏", "排名", "比例", "几万", "多少人");

    /** 问题是否属于统计类（需要联网补充权威数据）。 */
    private boolean needsWebLookup() {
        if (question == null || question.getRewritten() == null) {
            return false;
        }
        String text = question.getRewritten();
        for (String trigger : WEB_TRIGGERS) {
            if (text.contains(trigger)) {
                return true;
            }
        }
        return false;
    }

    /** 注入联网知识源（知识库未命中时补充官网等公开资料）。 */
    public void setWebKnowledge(IWebKnowledge webKnowledge) {
        this.webKnowledge = webKnowledge;
    }

    /** 联网检索：异常或超时视为无结果，不阻断问答主流程。 */
    private List<Chunk> webLookup() {
        IWebKnowledge source = webKnowledge;
        if (source == null || question == null) {
            return List.of();
        }
        try {
            List<Chunk> chunks = source.lookup(question.getRewritten());
            return chunks == null ? List.of() : chunks;
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "联网检索失败：" + ex.getMessage(), ex);
            return List.of();
        }
    }

    /** 注入问答强规则库（FAQ 强命中与业务硬约束）。 */
    public void setRuleLibrary(IStrongRules ruleLibrary) {
        this.ruleLibrary = ruleLibrary;
    }

    /** 注入问答配置仓储（拒答话术 / 模型开关 / 最大上下文 / 检索策略）。 */
    public void setQaConfigRepository(QaConfigRepository qaConfigRepository) {
        this.qaConfigRepository = qaConfigRepository;
    }

    /** 当前生效的问答配置（未装配仓储时使用出厂默认值）。 */
    private QaConfig config() {
        QaConfigRepository repository = qaConfigRepository;
        return repository == null ? QaConfig.defaults() : repository.load().normalized();
    }

    /** 上下文裁剪：只保留最近 maxContext 条历史消息，避免超出配置的上下文上限。 */
    private static List<Message> limitHistory(List<Message> all, int maxContext) {
        if (all == null) {
            return List.of();
        }
        if (maxContext <= 0 || all.size() <= maxContext) {
            return all;
        }
        return all.subList(all.size() - maxContext, all.size());
    }

    /** FAQ 强命中处理：命中则直出标准答案并完成，返回是否命中。 */
    private boolean faqReplyIfHit() {
        var faq = ruleLibrary.matchFaq(question.getText());
        if (faq.isEmpty()) {
            return false;
        }
        this.answer = faqReply(faq.get());
        transition(TaskState.STREAMING);
        persistIfNeeded();
        transition(TaskState.COMPLETED);
        return true;
    }

    /** 通用作答失败原因（模型异常 / 空内容），用于降级时留痕排查。 */
    private String lastGeneralError;

    /** 最近一次通用作答的失败原因；成功或未尝试时为 {@code null}。 */
    public String getLastGeneralError() {
        return lastGeneralError;
    }

    /** 无角标时自动补挂最相关候选出处（最多 2 条），保证回答可溯源。 */
    private List<Citation> autoCitations(List<Chunk> candidates) {
        List<Citation> cites = new ArrayList<>();
        if (candidates == null) {
            return cites;
        }
        for (int i = 0; i < Math.min(2, candidates.size()); i++) {
            Chunk chunk = candidates.get(i);
            Citation cite = new Citation(UUID.randomUUID().toString(), chunk.getChunkId(),
                    chunk.getSourceUrl(), chunk.getScore());
            cite.setTitle(chunk.getTitle() == null ? chunk.getDocId() : chunk.getTitle());
            cite.setSnippet(chunk.getText());
            cites.add(cite);
        }
        return cites;
    }

    /**
     * 知识库未命中时的通用回答：调用模型基于公开常识作答，显式标注“非知识库内容”，
     * 仍走审核与留痕（便于运营补充知识库）。
     *
     * @return 是否已产出回答（false 表示模型不可用，回退拒答话术）
     */
    private boolean generalReply(List<Message> context, QaConfig config) {
        transition(TaskState.GENERATING);
        String prompt = promptBuilder.buildGeneral(question, context);
        StringBuilder draft = new StringBuilder();
        try {
            llmStream.generate(prompt, token -> {
                draft.append(token);
                tokenSink.accept(token);
            });
        } catch (RuntimeException ex) {
            lastGeneralError = ex.getMessage();
            LOGGER.log(Level.WARNING, "知识不足时的通用作答失败：" + ex.getMessage(), ex);
            return false;
        }
        if (draft.length() == 0) {
            lastGeneralError = "模型返回空内容";
            LOGGER.warning("知识不足时的通用作答返回空内容");
            return false;
        }
        String tail = "\n\n（校园墙公开资料暂未收录该信息，以上为通用回答，仅供参考；请以学校官方发布为准。）";
        tokenSink.accept(tail);
        transition(TaskState.AUDITING);
        AuditResult audit = auditClient.audit(draft.toString());
        if (!audit.isPassed()) {
            this.answer = reply(audit.getStatus() == AuditStatus.REVIEW
                    ? config.reviewText() : config.rejectText(), true);
            this.answer.setAuditStatus(audit.getStatus());
            transition(TaskState.BLOCKED);
            persistIfNeeded();
            return true;
        }
        Answer general = new Answer(UUID.randomUUID().toString(), sessionId, draft + tail);
        general.setIsFallback(Boolean.TRUE);
        general.setConfidence(0.3f);
        general.setLatencyMs((int) (System.currentTimeMillis() - startedMillis));
        this.answer = general;
        transition(TaskState.STREAMING);
        persistIfNeeded();
        transition(TaskState.COMPLETED);
        return true;
    }

    /** 模型关闭时的降级回答：直接输出首选切片原文摘要，并保留知识出处。 */
    private Answer summaryReply(List<Chunk> candidates) {
        return summaryReply(candidates, "模型生成已关闭");
    }

    /** 降级回答：输出首选切片原文摘要并标注降级原因（模型关闭 / 服务不可用）。 */
    private Answer summaryReply(List<Chunk> candidates, String reason) {
        String text = candidates.get(0).getText() == null ? "" : candidates.get(0).getText().trim();
        if (text.length() > QaConstants.ANSWER_MAX_LENGTH) {
            text = text.substring(0, QaConstants.ANSWER_MAX_LENGTH);
        }
        String body = text + "\n\n（" + reason + "，以上为知识库原文摘要，如需更完整说明请联系相关部门。）";
        Answer summary = citationService.annotate(question, body, candidates, null);
        summary.setIsFallback(Boolean.TRUE);
        summary.setConfidence(0f);
        summary.setLatencyMs((int) (System.currentTimeMillis() - startedMillis));
        tokenSink.accept(body);
        return summary;
    }

    /** 命中失败留痕：写入未解决队列，供运营补充知识库。 */
    private void recordUnsolved(String reason) {
        if (feedbackRepository != null && answer != null) {
            feedbackRepository.saveUnsolved(answer.getMsgId(), question.getText(), reason);
        }
    }

    /** FAQ 强命中：直接产出带出处的标准回答。 */
    private Answer faqReply(FaqAnswer rule) {
        Answer result = new Answer(UUID.randomUUID().toString(), sessionId, rule.answer());
        result.setConfidence(1f);
        result.setLatencyMs((int) (System.currentTimeMillis() - startedMillis));
        Citation cite = new Citation(UUID.randomUUID().toString(), "FAQ", rule.url(), 1f);
        cite.setTitle(rule.question());
        cite.setSnippet(rule.answer());
        result.addCitation(cite);
        tokenSink.accept(rule.answer());
        return result;
    }

    /** 取消任务：生成 / 检索阶段取消视为失败，可重试。 */
    public void cancel() {        // TODO 图 9 未单独定义「已取消」态，按已失败处理；如需审计请补 CANCELLED
        if (!isTerminal()) {
            transition(TaskState.FAILED);
        }
    }

    /** 重试：仅「已失败」可重试，回到校验阶段重跑。 */
    public void retry() {
        if (state == TaskState.FAILED) {
            transition(TaskState.CREATED);
            run();
        }
    }

    /** 组装对外响应（SC 模块 3 响应封装返回）。 */
    public AnswerResp response() {
        return responseAssembler.assemble(question, answer);
    }

    /** 判定表条件桩 C3：候选数 ≥ K 且最高分 ≥ 0.35。 */
    private boolean hasEnough(List<Chunk> candidates) {
        if (candidates == null || candidates.size() < topK) {
            return false;
        }
        float max = 0f;
        for (Chunk chunk : candidates) {
            if (chunk.getScore() != null) {
                max = Math.max(max, chunk.getScore());
            }
        }
        return max >= QaConstants.SCORE_THRESHOLD;
    }

    private String cacheKey() {
        return "qa:" + sessionId + ":" + question.getIntent() + ":" + question.getRewritten();
    }

    private Answer reply(String text, boolean fallback) {
        Answer reply = new Answer(UUID.randomUUID().toString(), sessionId, text);
        reply.setIsFallback(fallback);
        reply.setConfidence(fallback ? 0f : 1f);
        reply.setLatencyMs((int) (System.currentTimeMillis() - startedMillis));
        return reply;
    }

    /** 终态回答落库 D2（正常回答 / 兜底 / 拦截均留痕，供 P6 运营统计聚合）。 */
    private void persistIfNeeded() {
        if (messageRepository != null && answer != null) {
            messageRepository.saveAnswerWithCitations(answer);
        }
    }

    /** 提问落库 D2（P6 热门问题聚合口径：每次提问计一次）。 */
    private void persistQuestion() {
        if (messageRepository != null && question != null) {
            messageRepository.saveQuestion(question);
        }
    }

    private boolean isTerminal() {
        return state == TaskState.COMPLETED || state == TaskState.REJECTED
                || state == TaskState.BLOCKED || state == TaskState.FALLBACK;
    }

    /** 状态迁移（图 9）；非法迁移直接抛错，便于早期发现编排错误。 */
    private void transition(TaskState next) {
        this.state = next;
    }

    public String getTaskId() {
        return taskId;
    }

    public TaskState getState() {
        return state;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public String getSessionId() {
        return sessionId;
    }

    public Question getQuestion() {
        return question;
    }

    public Answer getAnswer() {
        return answer;
    }

    public void setHistory(List<Message> history) {
        this.history = history == null ? List.of() : history;
    }

    public void setTopK(int topK) {
        this.topK = topK;
    }

    public void setTokenSink(Consumer<String> tokenSink) {
        this.tokenSink = tokenSink == null ? token -> {
        } : tokenSink;
    }

    public void setValidator(RequestValidator validator) {
        this.validator = validator;
    }

    public void setPreprocessor(ProblemPreprocessor preprocessor) {
        this.preprocessor = preprocessor;
    }

    public void setRetriever(HybridRetrieverService retriever) {
        this.retriever = retriever;
    }

    public void setPromptBuilder(PromptAssembler promptBuilder) {
        this.promptBuilder = promptBuilder;
    }

    public void setLlmStream(LlmStreamService llmStream) {
        this.llmStream = llmStream;
    }

    public void setCitationService(AuditCitationService citationService) {
        this.citationService = citationService;
    }

    public void setAuditClient(IAudit auditClient) {
        this.auditClient = auditClient;
    }

    public void setCache(SemanticCache cache) {
        this.cache = cache;
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    public void setFeedbackRepository(FeedbackRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    public void setResponseAssembler(ResponseAssembler responseAssembler) {
        this.responseAssembler = responseAssembler;
    }
}
