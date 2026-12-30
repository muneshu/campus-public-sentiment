package com.campuswall.qa.api.controller;

import com.campuswall.qa.application.OpsService;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 管理后台入口（展现层 Admin_UI → OpsService）。
 * 对应用例 UC-04 维护知识库、UC-05 处理未解决问答、UC-06 配置审核规则。
 * <p>涵盖管理后台五大模块中的「知识库管理」与「问答配置」，
 * 统计 / 日志 / 内容审核接口在下一批交付。</p>
 */
public class OpsController {

    private final OpsService opsService;

    public OpsController(OpsService opsService) {
        this.opsService = opsService;
    }

    /** UC-04：重建知识库索引。 */
    public String reindex() {
        return opsService.reindex();
    }

    /** UC-06：热更新敏感词规则。 */
    public int updateRules(List<RuleRepository.SensitiveRule> rules) {
        return opsService.updateRules(rules);
    }

    /** UC-06：违禁词库全量列表。 */
    public List<RuleRepository.SensitiveRule> listRules() {
        return opsService.listRules();
    }

    /** UC-06：新增或更新词条。 */
    public RuleRepository.SensitiveRule saveRule(RuleRepository.SensitiveRule rule) {
        return opsService.saveRule(rule);
    }

    /** UC-06：删除词条。 */
    public boolean removeRule(String ruleId) {
        return opsService.removeRule(ruleId);
    }

    /** UC-06：违禁词命中预览。 */
    public List<String> matchWords(String text) {
        return opsService.matchWords(text);
    }

    /** UC-05：未解决问答列表。 */
    public List<Feedback> listUnsolved(int page, int size) {
        return opsService.listUnsolved(page, size);
    }

    /** UC-05：处理未解决问答。 */
    public boolean handleUnsolved(String feedbackId, String status) {
        return opsService.handleUnsolved(feedbackId, status);
    }

    /** 运营统计报表。 */
    public Map<String, Object> statistics() {
        return opsService.statistics();
    }

    /** 热门问题：按提问次数取 Top N。 */
    public List<String> hotQuestions(int limit) {
        return opsService.hotQuestions(limit);
    }

    /** 热门问题排行榜：问题 + 提问次数。 */
    public List<HotQuestion> hotRanking(int limit) {
        return opsService.hotRanking(limit);
    }

    /** 日志记录：分页查询（仅页面查看，不提供导出）。 */
    public List<OperationLog> listLogs(int page, int size, String category, String keyword) {
        return opsService.listLogs(page, size, category, keyword);
    }

    /** 日志记录：满足筛选条件的总数。 */
    public int countLogs(String category, String keyword) {
        return opsService.countLogs(category, keyword);
    }

    /** 内容审核：复核队列分页查询。 */
    public List<ReviewItem> listReviews(int page, int size, String status, String keyword) {
        return opsService.listReviews(page, size, status, keyword);
    }

    /** 内容审核：复核条目总数。 */
    public int countReviews(String status, String keyword) {
        return opsService.countReviews(status, keyword);
    }

    /** 内容审核：通过 / 标记错误 / 修正入库。 */
    public Optional<ReviewItem> handleReview(String reviewId, String verdict, String note,
                                             String correctedAnswer, String category) {
        return opsService.handleReview(reviewId, verdict, note, correctedAnswer, category);
    }

    /** B1 知识缺口：缺口簇列表。 */
    public List<KnowledgeGap> listGaps(int days, int limit) {
        return opsService.listGaps(days, limit);
    }

    /** B1 知识缺口：缺口簇总数。 */
    public int countGaps(int days) {
        return opsService.countGaps(days);
    }

    /** B2 缺口 → FAQ 草稿（预填问法 / 分类，已存在同问法时回传原条目）。 */
    public Map<String, Object> gapFaqDraft(String question, String category) {
        return opsService.gapFaqDraft(question, category);
    }

    /** B5 负反馈：分页列表。 */
    public List<NegativeFeedback> listNegative(int page, int size) {
        return opsService.listNegative(page, size);
    }

    /** B5 负反馈：总数。 */
    public int countNegative() {
        return opsService.countNegative();
    }

    /** B5 负反馈：修正入库 / 标记回答正确。 */
    public Optional<NegativeFeedback> resolveNegative(String feedbackId, String verdict,
                                                      String answer, String category) {
        return opsService.resolveNegative(feedbackId, verdict, answer, category);
    }

    /** C3 埋点：推荐追问被点击。 */
    public void recordFollowUpClick(String question, String userId) {
        opsService.recordFollowUpClick(question, userId);
    }

    /** UC-04 知识库管理：FAQ 全量列表。 */
    public List<FaqEntry> listFaqs() {
        return opsService.listFaqs();
    }

    /** UC-04 知识库管理：新增或更新 FAQ。 */
    public FaqEntry saveFaq(FaqEntry entry) {
        return opsService.saveFaq(entry);
    }

    /** UC-04 知识库管理：删除 FAQ。 */
    public boolean removeFaq(String faqId) {
        return opsService.removeFaq(faqId);
    }

    /** UC-04 知识库管理：知识文档全量列表。 */
    public List<KnowledgeEntry> listDocs() {
        return opsService.listDocs();
    }

    /** UC-04 知识库管理：新增或更新文档（保存后重建索引）。 */
    public KnowledgeEntry saveDoc(KnowledgeEntry entry) {
        return opsService.saveDoc(entry);
    }

    /** UC-04 知识库管理：下架文档（删除后重建索引）。 */
    public boolean removeDoc(String docId) {
        return opsService.removeDoc(docId);
    }

    /** UC-04 知识库管理：手动重建检索索引。 */
    public String rebuildKnowledgeIndex() {
        return opsService.rebuildKnowledgeIndex();
    }

    /** UC-04 知识库管理：管理端维护的切片条数。 */
    public int managedChunkCount() {
        return opsService.managedChunkCount();
    }

    /** 问答配置：读取当前配置。 */
    public QaConfig loadQaConfig() {
        return opsService.loadQaConfig();
    }

    /** 问答配置：保存配置。 */
    public QaConfig saveQaConfig(QaConfig config) {
        return opsService.saveQaConfig(config);
    }

    /** 模型服务：读取当前配置。 */
    public LlmSettings loadLlmSettings() {
        return opsService.loadLlmSettings();
    }

    /** 模型服务：配置来源。 */
    public String llmSource() {
        return opsService.llmSource();
    }

    /** 模型服务：保存配置并即时生效。 */
    public LlmSettings saveLlmSettings(LlmSettings settings) {
        return opsService.saveLlmSettings(settings);
    }

    /** 模型服务：连通性自检。 */
    public Map<String, Object> testLlm() {
        return opsService.testLlm();
    }

    /** B3 文档解析：docx / pdf 抽取正文（结果不入库）。 */
    public DocParseResult parseDoc(String fileName, byte[] content) {
        return opsService.parseDoc(fileName, content);
    }

    /** B4 抓取来源：列表与最近抓取状态汇总。 */
    public Map<String, Object> sourceSummary() {
        return opsService.sourceSummary();
    }

    /** B4 抓取来源：新增或更新。 */
    public Map<String, Object> saveSource(CrawlSource source) {
        return opsService.saveSource(source);
    }

    /** B4 抓取来源：删除。 */
    public boolean removeSource(String sourceId) {
        return opsService.removeSource(sourceId);
    }

    /** B4 立即抓取单个来源。 */
    public Optional<Map<String, Object>> crawlSource(String sourceId) {
        return opsService.crawlSource(sourceId);
    }

    /** B4 立即抓取全部启用来源。 */
    public List<Map<String, Object>> crawlAllSources() {
        return opsService.crawlAllSources();
    }
}
