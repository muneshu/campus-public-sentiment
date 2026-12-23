package com.campuswall.qa.application;

import com.campuswall.qa.application.index.KnowledgeIndexService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.knowledge.LlmConfigService;
import com.campuswall.qa.application.knowledge.QaConfigService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.repository.RuleRepository;

import java.util.List;
import java.util.Map;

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

    /** 管理指令入口，按指令类型分派（规则维护 / 未解决处理 / 重新索引 / 统计）。 */
    public String handle(String command) {
        // TODO F18：解析指令类型与参数，记录审计日志（D6）
        return command;
    }

    /** UC-04 维护知识库：重建索引并灰度生效。 */
    public String reindex() {
        return indexService.rebuildAll();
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
        return opsManageService.saveRule(rule);
    }

    /** UC-06：删除词条。 */
    public boolean removeRule(String ruleId) {
        return opsManageService.removeRule(ruleId);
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
        return opsManageService.handleUnsolved(feedbackId, status);
    }

    /** 运营统计报表。 */
    public Map<String, Object> statistics() {
        return opsManageService.statistics();
    }

    /** 热门问题：按提问次数取 Top N。 */
    public List<String> hotQuestions(int limit) {
        return opsManageService.hotQuestions(limit);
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

    // ---------------------------------------------------------------- 知识库管理

    /** 知识库管理：FAQ 全量列表。 */
    public List<FaqEntry> listFaqs() {
        return knowledgeManageService == null ? List.of() : knowledgeManageService.listFaqs();
    }

    /** 知识库管理：新增或更新 FAQ（保存即命中）。 */
    public FaqEntry saveFaq(FaqEntry entry) {
        return require(knowledgeManageService).saveFaq(entry);
    }

    /** 知识库管理：删除 FAQ。 */
    public boolean removeFaq(String faqId) {
        return knowledgeManageService != null && knowledgeManageService.removeFaq(faqId);
    }

    /** 知识库管理：知识文档全量列表。 */
    public List<KnowledgeEntry> listDocs() {
        return knowledgeManageService == null ? List.of() : knowledgeManageService.listDocs();
    }

    /** 知识库管理：新增或更新文档（保存后重建索引）。 */
    public KnowledgeEntry saveDoc(KnowledgeEntry entry) {
        return require(knowledgeManageService).saveDoc(entry);
    }

    /** 知识库管理：下架文档（删除后重建索引）。 */
    public boolean removeDoc(String docId) {
        return knowledgeManageService != null && knowledgeManageService.removeDoc(docId);
    }

    /** 知识库管理：手动重建检索索引。 */
    public String rebuildKnowledgeIndex() {
        return require(knowledgeManageService).rebuildIndex();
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
        return require(qaConfigService).save(config);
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
        return require(llmConfigService).save(settings);
    }

    /** 模型服务：连通性自检。 */
    public Map<String, Object> testLlm() {
        return require(llmConfigService).test();
    }

    /** 装配校验：未装配的服务直接拒绝写操作，避免静默失败。 */
    private static <T> T require(T service) {
        if (service == null) {
            throw new IllegalStateException("管理服务未装配");
        }
        return service;
    }
}
