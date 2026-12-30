package com.campuswall.qa.application;

import com.campuswall.qa.api.contract.IAudit;
import com.campuswall.qa.api.contract.IQAService;
import com.campuswall.qa.api.contract.IStrongRules;
import com.campuswall.qa.api.contract.IWebKnowledge;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.QuestionReq;
import com.campuswall.qa.application.cache.SemanticCache;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.application.qa.ClarifyService;
import com.campuswall.qa.application.qa.ConversationService;
import com.campuswall.qa.application.qa.FollowUpService;
import com.campuswall.qa.common.QaConstants;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Session;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.MessageRepository;
import com.campuswall.qa.domain.repository.OperationLogRepository;
import com.campuswall.qa.domain.repository.QaConfigRepository;
import com.campuswall.qa.domain.repository.ReviewRepository;
import com.campuswall.qa.domain.repository.SessionRepository;

import java.util.function.Consumer;

/**
 * 问答编排服务（组件图 QAService / SC 模块 2.1）。
 * <p>实现 {@link IQAService} 对外开放；同时作为 {@link AnswerTaskFactory} 负责装配任务协作者。</p>
 */
public class QaService implements IQAService, AnswerTaskFactory {

    private RequestValidator validator;
    private SessionRepository sessionRepository;
    private MessageRepository messageRepository;
    private FeedbackRepository feedbackRepository;

    private ProblemPreprocessor preprocessor;
    private HybridRetrieverService retriever;
    private PromptAssembler promptBuilder;
    private LlmStreamService llmStream;
    private AuditCitationService citationService;
    private IAudit auditClient;
    private ResponseAssembler responseAssembler;
    /** 问答强规则库（可选）。 */
    private IStrongRules ruleLibrary;
    /** 问答配置仓储（拒答话术 / 模型开关 / 最大上下文 / 检索策略，可选）。 */
    private QaConfigRepository qaConfigRepository;
    /** 联网知识源（知识库未命中时的公开网页补充，可选）。 */
    private IWebKnowledge webKnowledge;
    private SemanticCache cache;
    /** 运营日志仓储（问答留痕 D6，可选）。 */
    private OperationLogRepository operationLogRepository;
    /** 人工复核队列（内容审核，可选）。 */
    private ReviewRepository reviewRepository;
    /** 多轮会话上下文（C1，可选）。 */
    private ConversationService conversationService;
    /** 推荐追问服务（C3，可选）。 */
    private FollowUpService followUpService;
    /** 澄清追问服务（C2，可选）。 */
    private ClarifyService clarifyService;

    @Override
    public AnswerResp ask(QuestionReq req) {
        AnswerTask task = newTask(req);
        task.run();
        rememberTurn(task);
        return task.response();
    }

    @Override
    public void askStream(QuestionReq req, Consumer<String> tokenSink, Consumer<AnswerResp> onDone) {
        AnswerTask task = newTask(req);
        task.setTokenSink(tokenSink);
        task.run();
        rememberTurn(task);
        onDone.accept(task.response());
    }

    /** 记录一轮问答上下文：仅审核通过的正常回答参与多轮指代补全。 */
    private void rememberTurn(AnswerTask task) {
        if (conversationService == null || task == null || task.getAnswer() == null || task.getQuestion() == null) {
            return;
        }
        if (task.getAnswer().getAuditStatus() != AuditStatus.PASS) {
            return;
        }
        conversationService.remember(task.getSessionId(), task.getQuestion().getText(),
                task.getAnswer().getContent());
    }

    @Override
    public AnswerTask create(Session session, String text) {
        AnswerTask task = new AnswerTask(session.getSessionId(), text);
        task.setValidator(validator);
        task.setPreprocessor(preprocessor);
        task.setRetriever(retriever);
        task.setPromptBuilder(promptBuilder);
        task.setLlmStream(llmStream);
        task.setCitationService(citationService);
        task.setAuditClient(auditClient);
        task.setCache(cache);
        task.setMessageRepository(messageRepository);
        task.setFeedbackRepository(feedbackRepository);
        task.setResponseAssembler(responseAssembler);
        task.setRuleLibrary(ruleLibrary);
        task.setQaConfigRepository(qaConfigRepository);
        task.setWebKnowledge(webKnowledge);
        task.setOperationLogRepository(operationLogRepository);
        task.setReviewRepository(reviewRepository);
        task.setConversationService(conversationService);
        task.setFollowUpService(followUpService);
        task.setClarifyService(clarifyService);
        task.setUserId(session.getUserId());
        return task;
    }

    /** 1 请求接收与校验 → 2 请求分类调度（ASK 支路）→ 2.1 问答处理。 */
    private AnswerTask newTask(QuestionReq req) {
        validator.validate(req);
        Session session = validator.loadOrCreate(req.sessionId(), req.userId());
        session.setTaskFactory(this);
        AnswerTask task = session.ask(req.questionText());
        task.setTopK(req.topK());
        task.setHistory(sessionRepository.loadHistory(req.sessionId(), QaConstants.HISTORY_LIMIT));
        return task;
    }

    public void setValidator(RequestValidator validator) {
        this.validator = validator;
    }

    public void setSessionRepository(SessionRepository sessionRepository) {
        this.sessionRepository = sessionRepository;
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    public void setFeedbackRepository(FeedbackRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    public void setPreprocessor(ProblemPreprocessor preprocessor) {
        this.preprocessor = preprocessor;
    }

    public void setRetriever(HybridRetrieverService retriever) {
        this.retriever = retriever;
    }

    public HybridRetrieverService getRetriever() {
        return retriever;
    }

    public void setPromptBuilder(PromptAssembler promptBuilder) {
        this.promptBuilder = promptBuilder;
    }

    public void setLlmStream(LlmStreamService llmStream) {
        this.llmStream = llmStream;
    }

    /** 注入联网知识源（知识库未命中时补充官网等公开资料）。 */
    public void setWebKnowledge(IWebKnowledge webKnowledge) {
        this.webKnowledge = webKnowledge;
    }

    public void setCitationService(AuditCitationService citationService) {
        this.citationService = citationService;
    }

    public void setAuditClient(IAudit auditClient) {
        this.auditClient = auditClient;
    }

    public void setResponseAssembler(ResponseAssembler responseAssembler) {
        this.responseAssembler = responseAssembler;
    }

    public void setCache(SemanticCache cache) {
        this.cache = cache;
    }

    /** 注入问答强规则库（FAQ 强命中直出 + 业务硬约束）。 */
    public void setRuleLibrary(IStrongRules ruleLibrary) {
        this.ruleLibrary = ruleLibrary;
    }

    /** 注入问答配置仓储（拒答话术 / 模型开关 / 最大上下文 / 检索策略）。 */
    public void setQaConfigRepository(QaConfigRepository qaConfigRepository) {
        this.qaConfigRepository = qaConfigRepository;
    }

    /** 注入运营日志仓储（问答留痕 D6）。 */
    public void setOperationLogRepository(OperationLogRepository operationLogRepository) {
        this.operationLogRepository = operationLogRepository;
    }

    /** 注入多轮会话上下文（C1 基础多轮）。 */
    public void setConversationService(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    /** 注入推荐追问服务（C3）。 */
    public void setFollowUpService(FollowUpService followUpService) {
        this.followUpService = followUpService;
    }

    /** 注入澄清追问服务（C2）。 */
    public void setClarifyService(ClarifyService clarifyService) {
        this.clarifyService = clarifyService;
    }

    /** 注入人工复核队列（内容审核）。 */
    public void setReviewRepository(ReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }
}
