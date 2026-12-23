package com.campuswall.qa.api.controller;

import com.campuswall.qa.application.OpsService;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.repository.RuleRepository;

import java.util.List;
import java.util.Map;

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
}
