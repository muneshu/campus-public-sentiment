package com.campuswall.qa.application;

import com.campuswall.qa.application.crawl.CrawlService;
import com.campuswall.qa.application.index.KnowledgeIndexService;
import com.campuswall.qa.application.knowledge.DocParseService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.knowledge.LlmConfigService;
import com.campuswall.qa.application.knowledge.QaConfigService;
import com.campuswall.qa.application.ops.GapAnalysisService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.domain.model.CrawlSource;
import com.campuswall.qa.domain.model.DocParseResult;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.KnowledgeGap;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.RuleRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 运营管理服务（组件图 OpsService / DFD 加工 P6 / SC 模块 2.4）。
 * 对应数据流 F18 管理指令（E2 → P6）、F19 审计日志（P6 → D6）。
 */
public class OpsService {

    private OpsManageService opsManageService;
    private KnowledgeIndexService indexService;
    private KnowledgeManageService knowledgeManageService;
    private QaConfigService qaConfigService;
    private LlmConfigService llmConfigService;
    /** 文档解析服务（B3，可选）。 */
    private DocParseService docParseService;
    /** 官网定时抓取服务（B4，可选）。 */
    private CrawlService crawlService;

    /** 管理指令入口，按指令类型分派（规则维护 / 未解决处理 / 重新索引 / 统计）。 */
    public String handle(String command) {
        // TODO F18：解析指令类型与参数，记录审计日志（D6）
        return command;
    }

    /** UC-04 维护知识库：重建索引并灰度生效。 */
    public String reindex() {
        String result = indexService.rebuildAll();
        record("REINDEX", "知识库检索索引", result);
        return result;
    }

    /** UC-06 配置审核规则：敏感词与拦截动作热更新。 */
    public int updateRules(List<RuleRepository.SensitiveRule> rules) {
        return opsManageService.hotUpdateRules(rules);
    }

    /** UC-06：违禁词库全量列表。 */
    public List<RuleRepository.SensitiveRule> listRules() {
        return opsManageService.listRules();
    }

    /** UC-06：新增或更新词条。 */
    public RuleRepository.SensitiveRule saveRule(RuleRepository.SensitiveRule rule) {
        RuleRepository.SensitiveRule saved = opsManageService.saveRule(rule);
        record("RULE_SAVE", saved.word(), "处置 " + saved.action() + " / " + (saved.enabled() ? "启用" : "停用"));
        return saved;
    }

    /** UC-06：删除词条。 */
    public boolean removeRule(String ruleId) {
        boolean removed = opsManageService.removeRule(ruleId);
        if (removed) {
            record("RULE_DELETE", ruleId, "已删除违禁词");
        }
        return removed;
    }

    /** UC-06：违禁词命中预览。 */
    public List<String> matchWords(String text) {
        return opsManageService.matchWords(text);
    }

    /** UC-05 处理未解决问答：查看队列。 */
    public List<Feedback> listUnsolved(int page, int size) {
        return opsManageService.listUnsolved(page, size);
    }

    /** UC-05 处理未解决问答：补充知识或标记忽略。 */
    public boolean handleUnsolved(String feedbackId, String status) {
        boolean handled = opsManageService.handleUnsolved(feedbackId, status);
        if (handled) {
            record("UNSOLVED_HANDLE", feedbackId, "处理状态 " + status);
        }
        return handled;
    }

    /** 运营统计报表。 */
    public Map<String, Object> statistics() {
        return opsManageService.statistics();
    }

    /** 热门问题：按提问次数取 Top N。 */
    public List<String> hotQuestions(int limit) {
        return opsManageService.hotQuestions(limit);
    }

    /** C3 埋点：推荐追问点击（写入问答留痕，用于统计点击率）。 */
    public void recordFollowUpClick(String question, String userId) {
        if (opsManageService != null) {
            opsManageService.recordFollowUpClick(question, userId);
        }
    }

    /** 热门问题排行榜：问题 + 次数。 */
    public List<HotQuestion> hotRanking(int limit) {
        return opsManageService == null ? List.of() : opsManageService.hotRanking(limit);
    }

    /** 日志分页查询（仅页面查看，不提供导出）。 */
    public List<OperationLog> listLogs(int page, int size, String category, String keyword) {
        return opsManageService == null ? List.of() : opsManageService.listLogs(page, size, category, keyword);
    }

    /** 日志总数。 */
    public int countLogs(String category, String keyword) {
        return opsManageService == null ? 0 : opsManageService.countLogs(category, keyword);
    }

    // ---------------------------------------------------------------- 内容审核

    /** 内容审核：复核队列分页查询。 */
    public List<ReviewItem> listReviews(int page, int size, String status, String keyword) {
        return opsManageService == null ? List.of() : opsManageService.listReviews(page, size, status, keyword);
    }

    /** 内容审核：满足筛选条件的复核条目总数。 */
    public int countReviews(String status, String keyword) {
        return opsManageService == null ? 0 : opsManageService.countReviews(status, keyword);
    }

    /**
     * 内容审核：处置一条复核记录。
     * <p>verdict 支持 APPROVED（通过）/ WRONG（标记错误）/ FIXED（修正入库）；
     * FIXED 时把标准答案沉淀为 FAQ（同问法已存在则覆盖答案），完成后可被问答直接命中。</p>
     *
     * @return 处置后的条目；reviewId 不存在时返回 empty
     */
    public Optional<ReviewItem> handleReview(String reviewId, String verdict, String note,
                                             String correctedAnswer, String category) {
        if (reviewId == null || reviewId.isBlank()) {
            throw new IllegalArgumentException("reviewId 不能为空");
        }
        ReviewItem item = require(opsManageService).findReview(reviewId).orElse(null);
        if (item == null) {
            return Optional.empty();
        }
        String next = normalizeVerdict(verdict);
        if (ReviewItem.STATUS_FIXED.equals(next)) {
            if (correctedAnswer == null || correctedAnswer.isBlank()) {
                throw new IllegalArgumentException("修正入库需填写标准答案");
            }
            FaqEntry saved = saveFaqForQuestion(item.question(), correctedAnswer, category);
            record("REVIEW_FIX", item.question(), "已沉淀 FAQ：" + saved.faqId());
        } else if (ReviewItem.STATUS_WRONG.equals(next)) {
            record("REVIEW_WRONG", item.question(), "标记回答错误，待修正知识");
        } else {
            record("REVIEW_APPROVE", item.question(), "复核通过");
        }
        opsManageService.updateReviewStatus(reviewId, next, note);
        return opsManageService.findReview(reviewId);
    }

    /** 把修正答案沉淀为 FAQ：同问法（归一化后）已存在时覆盖原答案，避免重复条目。 */
    private FaqEntry saveFaqForQuestion(String question, String correctedAnswer, String category) {
        String faqId = findFaqByQuestion(question).map(FaqEntry::faqId).orElse("");
        return require(knowledgeManageService).saveFaq(new FaqEntry(
                faqId, question, correctedAnswer.trim(), category, "", true));
    }

    // ---------------------------------------------------------------- 知识缺口与负反馈

    /** B1 知识缺口：按时间窗取缺口簇。 */
    public List<KnowledgeGap> listGaps(int days, int limit) {
        return opsManageService == null ? List.of() : opsManageService.listGaps(days, limit);
    }

    /** B1 知识缺口：缺口簇总数。 */
    public int countGaps(int days) {
        return opsManageService == null ? 0 : opsManageService.countGaps(days);
    }

    /**
     * B2 缺口 → FAQ 草稿：预填代表问法与建议分类（不直接入库，待运营补全答案后发布）。
     * <p>同问法已存在时回传原条目，页面跳转编辑，避免重复 FAQ。</p>
     */
    public Map<String, Object> gapFaqDraft(String question, String category) {
        String value = question == null ? "" : question.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("缺口问法不能为空");
        }
        String cat = category == null || category.isBlank()
                ? GapAnalysisService.suggestCategory(value) : category.trim();
        FaqEntry existing = findFaqByQuestion(value).orElse(null);
        record("GAP_FAQ_DRAFT", value, existing == null ? "已生成 FAQ 草稿" : "同问法已存在，转编辑：" + existing.faqId());
        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("question", value);
        draft.put("category", cat);
        draft.put("enabled", Boolean.FALSE);
        draft.put("existing", existing == null ? null : faqView(existing));
        return draft;
    }

    /** B5 负反馈：分页列表。 */
    public List<NegativeFeedback> listNegative(int page, int size) {
        return opsManageService == null ? List.of() : opsManageService.listNegative(page, size);
    }

    /** B5 负反馈：总数。 */
    public int countNegative() {
        return opsManageService == null ? 0 : opsManageService.countNegative();
    }

    /**
     * B5 负反馈处置：FIXED 修正入库（沉淀 FAQ 并即时命中）/ IGNORED 标记回答正确后关闭。
     *
     * @return 处置后的记录；feedbackId 不存在时返回 empty
     */
    public Optional<NegativeFeedback> resolveNegative(String feedbackId, String verdict,
                                                      String answer, String category) {
        if (feedbackId == null || feedbackId.isBlank()) {
            throw new IllegalArgumentException("feedbackId 不能为空");
        }
        NegativeFeedback item = require(opsManageService).findNegative(feedbackId).orElse(null);
        if (item == null) {
            return Optional.empty();
        }
        String next = normalizeNegativeVerdict(verdict);
        if (NegativeFeedback.STATUS_FIXED.equals(next)) {
            if (answer == null || answer.isBlank()) {
                throw new IllegalArgumentException("修正入库需填写标准答案");
            }
            FaqEntry saved = saveFaqForQuestion(item.question(), answer, category);
            record("FEEDBACK_FIX", item.question(), "已沉淀 FAQ：" + saved.faqId());
        } else {
            record("FEEDBACK_IGNORE", item.question(), "标记回答正确，关闭负反馈");
        }
        require(opsManageService).updateNegativeStatus(feedbackId, next);
        return require(opsManageService).findNegative(feedbackId);
    }

    /** 负反馈处置结论归一化：FIXED / IGNORED。 */
    private static String normalizeNegativeVerdict(String verdict) {
        String value = verdict == null ? "" : verdict.trim().toUpperCase();
        switch (value) {
            case "FIXED", "FIX" -> {
                return NegativeFeedback.STATUS_FIXED;
            }
            case "IGNORE", "IGNORED", "OK", "APPROVED" -> {
                return NegativeFeedback.STATUS_IGNORED;
            }
            default -> throw new IllegalArgumentException("不支持的处置结论：" + verdict);
        }
    }

    /** 按标准问法（含别名）定位 FAQ，用于缺口草稿去重。 */
    public Optional<FaqEntry> findFaqByQuestion(String question) {
        String key = faqKey(question);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        for (FaqEntry entry : listFaqs()) {
            for (String alias : entry.questions()) {
                if (faqKey(alias).equals(key)) {
                    return Optional.of(entry);
                }
            }
        }
        return Optional.empty();
    }

    /** FAQ 问法归一化键：去空白与常见标点并统一小写。 */
    private static String faqKey(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\s？?。！!，,、~:：\"'（）()\\[\\]]+", "")
                .toLowerCase(java.util.Locale.ROOT);
    }

    /** FAQ 视图（缺口草稿回传既有条目时使用）。 */
    private Map<String, Object> faqView(FaqEntry entry) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("faqId", entry.faqId());
        view.put("question", entry.question());
        view.put("answer", entry.answer());
        view.put("category", entry.category());
        view.put("effectiveAt", entry.effectiveAt());
        view.put("enabled", entry.enabled());
        return view;
    }

    /** 处置结论归一化：兼容页面与接口的不同枚举写法。 */
    private static String normalizeVerdict(String verdict) {
        String value = verdict == null ? "" : verdict.trim().toUpperCase();
        switch (value) {
            case "APPROVED", "PASS" -> {
                return ReviewItem.STATUS_APPROVED;
            }
            case "WRONG", "MISMATCH" -> {
                return ReviewItem.STATUS_WRONG;
            }
            case "FIXED", "FIX" -> {
                return ReviewItem.STATUS_FIXED;
            }
            default -> throw new IllegalArgumentException("不支持的处置结论：" + verdict);
        }
    }

    /** 记录一次管理写操作，落到 D6 审计日志。 */
    private void record(String action, String target, String result) {
        if (opsManageService != null) {
            opsManageService.recordOperation(action, target, result);
        }
    }

    public void setOpsManageService(OpsManageService opsManageService) {
        this.opsManageService = opsManageService;
    }

    public void setIndexService(KnowledgeIndexService indexService) {
        this.indexService = indexService;
    }

    public void setKnowledgeManageService(KnowledgeManageService knowledgeManageService) {
        this.knowledgeManageService = knowledgeManageService;
    }

    public void setQaConfigService(QaConfigService qaConfigService) {
        this.qaConfigService = qaConfigService;
    }

    public void setLlmConfigService(LlmConfigService llmConfigService) {
        this.llmConfigService = llmConfigService;
    }

    /** 注入文档解析服务（B3）。 */
    public void setDocParseService(DocParseService docParseService) {
        this.docParseService = docParseService;
    }

    /** 注入官网定时抓取服务（B4）。 */
    public void setCrawlService(CrawlService crawlService) {
        this.crawlService = crawlService;
    }

    // ---------------------------------------------------------------- 知识库管理

    /** 知识库管理：FAQ 全量列表。 */
    public List<FaqEntry> listFaqs() {
        return knowledgeManageService == null ? List.of() : knowledgeManageService.listFaqs();
    }

    /** 知识库管理：新增或更新 FAQ（保存即命中）。 */
    public FaqEntry saveFaq(FaqEntry entry) {
        FaqEntry saved = require(knowledgeManageService).saveFaq(entry);
        record("FAQ_SAVE", saved.question(), "分类 " + saved.category() + " / " + (saved.enabled() ? "启用" : "停用"));
        return saved;
    }

    /** 知识库管理：删除 FAQ。 */
    public boolean removeFaq(String faqId) {
        boolean removed = knowledgeManageService != null && knowledgeManageService.removeFaq(faqId);
        if (removed) {
            record("FAQ_DELETE", faqId, "已下架 FAQ");
        }
        return removed;
    }

    /** 知识库管理：知识文档全量列表。 */
    public List<KnowledgeEntry> listDocs() {
        return knowledgeManageService == null ? List.of() : knowledgeManageService.listDocs();
    }

    /** 知识库管理：新增或更新文档（保存后重建索引）。 */
    public KnowledgeEntry saveDoc(KnowledgeEntry entry) {
        KnowledgeEntry saved = require(knowledgeManageService).saveDoc(entry);
        record("DOC_SAVE", saved.title(), "分类 " + saved.category() + " / 正文 " + contentLength(saved) + " 字");
        return saved;
    }

    /** 知识库管理：下架文档（删除后重建索引）。 */
    public boolean removeDoc(String docId) {
        boolean removed = knowledgeManageService != null && knowledgeManageService.removeDoc(docId);
        if (removed) {
            record("DOC_DELETE", docId, "已下架文档并重建索引");
        }
        return removed;
    }

    /** 知识库管理：手动重建检索索引。 */
    public String rebuildKnowledgeIndex() {
        String result = require(knowledgeManageService).rebuildIndex();
        record("INDEX_REBUILD", "管理端知识库", result);
        return result;
    }

    /** 知识库管理：管理端维护的切片条数。 */
    public int managedChunkCount() {
        return knowledgeManageService == null ? 0 : knowledgeManageService.managedChunkCount();
    }

    // ---------------------------------------------------------------- 问答配置

    /** 问答配置：读取当前配置。 */
    public QaConfig loadQaConfig() {
        return qaConfigService == null ? QaConfig.defaults() : qaConfigService.load();
    }

    /** 问答配置：保存配置。 */
    public QaConfig saveQaConfig(QaConfig config) {
        QaConfig saved = require(qaConfigService).save(config);
        record("CONFIG_SAVE", "问答配置", "检索策略 " + saved.retrievalStrategy() + " / 上下文 " + saved.maxContext());
        return saved;
    }

    /** 模型服务：读取当前配置。 */
    public LlmSettings loadLlmSettings() {
        return llmConfigService == null ? LlmSettings.defaults() : llmConfigService.load();
    }

    /** 模型服务：配置来源（文件路径或 EMPTY）。 */
    public String llmSource() {
        return llmConfigService == null ? "EMPTY" : llmConfigService.source();
    }

    /** 模型服务：保存配置（密钥留空表示沿用原值），保存后即时生效。 */
    public LlmSettings saveLlmSettings(LlmSettings settings) {
        LlmSettings saved = require(llmConfigService).save(settings);
        record("LLM_SAVE", "模型服务", "模型 " + saved.model() + " / " + (saved.enabled() ? "已接入" : "未配置密钥"));
        return saved;
    }

    /** 模型服务：连通性自检。 */
    public Map<String, Object> testLlm() {
        return require(llmConfigService).test();
    }

    // ---------------------------------------------------------------- 文档解析与定时抓取

    /**
     * B3 文档解析：上传 docx / pdf 抽取正文，结果只回填编辑器，不直接入库。
     *
     * @param fileName 原始文件名（仅展示与后缀判断）
     * @param content  文件内容
     */
    public DocParseResult parseDoc(String fileName, byte[] content) {
        DocParseResult result = require(docParseService).parse(fileName, content);
        record("DOC_PARSE", fileName, "解析器 " + result.parser() + " / 正文 " + result.charCount() + " 字（未入库）");
        return result;
    }

    /** B4 抓取来源：列表 + 最近抓取状态汇总。 */
    public Map<String, Object> sourceSummary() {
        return crawlService == null ? emptySummary() : crawlService.sourceSummary();
    }

    /** B4 抓取来源：新增或更新（URL 白名单校验在抓取服务内完成）。 */
    public Map<String, Object> saveSource(CrawlSource source) {
        CrawlService service = require(crawlService);
        CrawlSource saved = service.saveSource(source);
        record("SOURCE_SAVE", saved.name(), saved.url());
        return service.sourceView(saved);
    }

    /** B4 抓取来源：删除。 */
    public boolean removeSource(String sourceId) {
        boolean removed = crawlService != null && crawlService.removeSource(sourceId);
        if (removed) {
            record("SOURCE_DELETE", sourceId, "已删除抓取来源");
        }
        return removed;
    }

    /** B4 立即抓取单个来源；来源不存在时返回 empty。 */
    public Optional<Map<String, Object>> crawlSource(String sourceId) {
        return crawlService == null ? Optional.empty() : crawlService.crawl(sourceId);
    }

    /** B4 立即抓取全部启用来源（串行限速）。 */
    public List<Map<String, Object>> crawlAllSources() {
        return crawlService == null ? List.of() : crawlService.crawlAll();
    }

    /** 空来源汇总（服务未装配时页面仍可渲染）。 */
    private static Map<String, Object> emptySummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", 0);
        summary.put("enabled", 0);
        summary.put("alert", 0);
        summary.put("items", List.of());
        return summary;
    }

    /** 文档正文字数（操作日志留痕用，正文本身不入日志）。 */
    private static int contentLength(KnowledgeEntry entry) {
        return entry.content() == null ? 0 : entry.content().length();
    }

    /** 装配校验：未装配的服务直接拒绝写操作，避免静默失败。 */
    private static <T> T require(T service) {
        if (service == null) {
            throw new IllegalStateException("管理服务未装配");
        }
        return service;
    }
}
