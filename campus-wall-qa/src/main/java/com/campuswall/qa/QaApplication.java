package com.campuswall.qa;

import com.campuswall.qa.api.controller.FeedbackController;
import com.campuswall.qa.api.controller.OpsController;
import com.campuswall.qa.api.controller.QaController;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.QuestionReq;
import com.campuswall.qa.api.http.QaHttpServer;
import com.campuswall.qa.application.AnswerTask;
import com.campuswall.qa.application.OpsService;
import com.campuswall.qa.application.QaService;
import com.campuswall.qa.application.RequestDispatcher;
import com.campuswall.qa.application.RequestValidator;
import com.campuswall.qa.application.feedback.FeedbackService;
import com.campuswall.qa.application.index.KnowledgeIndexService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.knowledge.LlmConfigService;
import com.campuswall.qa.application.knowledge.QaConfigService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.application.cache.SemanticCache;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.infrastructure.audit.AuditAdapter;
import com.campuswall.qa.infrastructure.llm.DeepSeekLlmClient;
import com.campuswall.qa.infrastructure.rules.QaRuleLibrary;
import com.campuswall.qa.infrastructure.llm.ModelGateway;
import com.campuswall.qa.infrastructure.persistence.FileKnowledgeRepository;
import com.campuswall.qa.infrastructure.persistence.FileLlmSettingsRepository;
import com.campuswall.qa.infrastructure.persistence.FileQaConfigRepository;
import com.campuswall.qa.infrastructure.persistence.FileRuleRepository;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.infrastructure.persistence.KnowledgeBaseSeeder;
import com.campuswall.qa.infrastructure.retrieval.RetrievalService;
import com.campuswall.qa.infrastructure.retrieval.VectorIndex;
import com.campuswall.qa.infrastructure.web.WebKnowledgeFetcher;

import java.util.List;
import java.util.Map;

/**
 * 应用入口 / 组合根。
 * <p>骨架阶段手工装配替代 Spring 容器，便于在 CodeArts 软件建模导入后直接阅读包依赖；
 * 接入框架时本类替换为 @SpringBootApplication + @Configuration 装配。</p>
 */
public final class QaApplication {

    private QaApplication() {
    }

    public static void main(String[] args) {
        // ---- 数据存储替身（D1~D5），生产替换为 PostgreSQL / pgvector 实现 ----
        InMemoryRepositories.InMemorySessionRepository sessionRepo = new InMemoryRepositories.InMemorySessionRepository();
        InMemoryRepositories.InMemoryMessageRepository messageRepo = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryChunkRepository chunkRepo = new InMemoryRepositories.InMemoryChunkRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbackRepo = new InMemoryRepositories.InMemoryFeedbackRepository();
        // 违禁词库落文件（config/banned-words.txt），管理端可视化维护后即时生效
        FileRuleRepository ruleRepo = new FileRuleRepository();
        // 知识库（FAQ / 文档）与问答配置同样落文件，管理端保存即生效
        FileKnowledgeRepository knowledgeRepo = new FileKnowledgeRepository();
        FileQaConfigRepository qaConfigRepo = new FileQaConfigRepository();
        // 模型服务配置落本地文件（config/llm.properties，含密钥，已排除出版本库）
        FileLlmSettingsRepository llmSettingsRepo = new FileLlmSettingsRepository();

        // ---- 支撑服务层：检索 / 模型 / 审核 ----
        VectorIndex vectorIndex = new VectorIndex("campus_wall_chunks", 1);
        RetrievalService retrievalService = new RetrievalService();
        retrievalService.setVectorIndex(vectorIndex);
        retrievalService.setChunkRepository(chunkRepo);

        // ---- 知识库：管理端文档优先，知识库为空时才用内置语料兜底 ----
        // 管理端已维护知识文档时不再播种内置语料，避免同一条知识以两份切片重复入索引
        boolean seedFallback = knowledgeRepo.listDocs().isEmpty();
        if (seedFallback) {
            chunkRepo.saveAll(KnowledgeBaseSeeder.seed());
        }

        // ---- 管理端维护的知识文档：切片后并入检索索引（重启时按文件恢复） ----
        KnowledgeManageService knowledgeService = new KnowledgeManageService();
        knowledgeService.setRepository(knowledgeRepo);
        knowledgeService.setChunkRepository(chunkRepo);
        knowledgeService.setChunkIndex(vectorIndex);
        System.out.println("知识文档   : " + knowledgeService.rebuildIndex() + "，来源 " + knowledgeRepo.docSource());
        System.out.println("内置语料   : " + (seedFallback ? "已播种（管理端知识库为空时的兜底）" : "已跳过（管理端知识库已生效）"));

        // ---- 应用层：问答编排 ----
        QaService qaService = new QaService();
        qaService.setValidator(new RequestValidator(sessionRepo));
        qaService.setSessionRepository(sessionRepo);
        qaService.setMessageRepository(messageRepo);
        qaService.setFeedbackRepository(feedbackRepo);
        qaService.setPreprocessor(new ProblemPreprocessor());
        qaService.setRetriever(new HybridRetrieverService(retrievalService));
        qaService.setPromptBuilder(new PromptAssembler("qa-citation-v1"));
        // 大模型：配置了 API Key 走真实 DeepSeek 流式生成，否则回退内置模板回答（离线可用）
        DeepSeekLlmClient llmClient = new DeepSeekLlmClient(llmSettingsRepo.load());
        ModelGateway templateGateway = new ModelGateway();
        qaService.setLlmStream(new LlmStreamService((prompt, onToken) -> {
            if (llmClient.getSettings().enabled()) {
                llmClient.generateStream(prompt, onToken);
            } else {
                templateGateway.generateStream(prompt, onToken);
            }
        }));
        // 联网检索：知识库未命中时抓取学校官网等公开页面（-Dqa.web.enabled=false 可关闭）
        boolean webEnabled = !"false".equalsIgnoreCase(System.getProperty("qa.web.enabled", "true"));
        qaService.setWebKnowledge(webEnabled ? new WebKnowledgeFetcher() : null);
        System.out.println("联网检索   : " + (webEnabled ? "已启用（官网等公开页面，30 分钟缓存）" : "已关闭"));
        qaService.setCitationService(new AuditCitationService());
        AuditAdapter auditAdapter = new AuditAdapter();
        QaRuleLibrary strongRules = new QaRuleLibrary();
        strongRules.setBannedWords(ruleRepo);
        strongRules.setFaqLibrary(knowledgeRepo);
        auditAdapter.setRuleLibrary(strongRules);
        System.out.println("规则库来源 : " + auditAdapter.getRulesSource() + "（" + auditAdapter.getRuleCount() + " 条）");
        System.out.println("强规则来源 : " + strongRules.source() + "（审核 " + strongRules.auditRuleCount()
                + " 条 / FAQ " + strongRules.faqCount() + " 条）");
        System.out.println("违禁词库   : " + ruleRepo.source() + "（" + ruleRepo.list().size() + " 条）");
        System.out.println("FAQ 问答对 : " + knowledgeRepo.faqSource() + "（" + knowledgeRepo.listFaqs().size() + " 条）");
        QaConfig qaConfig = qaConfigRepo.load();
        System.out.println("问答配置   : " + qaConfigRepo.source() + "（模型 " + (qaConfig.modelEnabled() ? "开启" : "关闭")
                + " / 上下文 " + qaConfig.maxContext() + " / 策略 " + qaConfig.retrievalStrategy() + "）");
        LlmSettings llmSettings = llmSettingsRepo.load();
        System.out.println("模型服务   : " + llmSettingsRepo.source() + "（" + (llmSettings.enabled()
                ? "已接入 " + llmSettings.model() + " @ " + llmSettings.baseUrl() + "，密钥 " + llmSettings.maskedApiKey()
                : "未配置 API Key，回退模板回答") + "）");
        qaService.setAuditClient(auditAdapter);
        qaService.setRuleLibrary(strongRules);
        qaService.setQaConfigRepository(qaConfigRepo);
        qaService.setResponseAssembler(new ResponseAssembler());
        qaService.setCache(new SemanticCache());

        // ---- 应用层：索引 / 反馈 / 运营 / 调度 ----
        KnowledgeIndexService indexService = new KnowledgeIndexService();
        indexService.setChunkRepository(chunkRepo);

        FeedbackService feedbackService = new FeedbackService();
        feedbackService.setFeedbackRepository(feedbackRepo);

        OpsManageService opsManageService = new OpsManageService();
        opsManageService.setRuleRepository(ruleRepo);
        opsManageService.setFeedbackRepository(feedbackRepo);
        opsManageService.setMessageRepository(messageRepo);

        QaConfigService qaConfigService = new QaConfigService();
        qaConfigService.setRepository(qaConfigRepo);

        // 模型服务配置：保存后即时把新配置推给运行中的客户端，并提供连通性自检
        LlmConfigService llmConfigService = new LlmConfigService();
        llmConfigService.setRepository(llmSettingsRepo);
        llmConfigService.setProbeClient(llmClient);
        llmConfigService.setApplier(llmClient::setSettings);

        OpsService opsService = new OpsService();
        opsService.setOpsManageService(opsManageService);
        opsService.setIndexService(indexService);
        opsService.setKnowledgeManageService(knowledgeService);
        opsService.setQaConfigService(qaConfigService);
        opsService.setLlmConfigService(llmConfigService);

        RequestDispatcher dispatcher = new RequestDispatcher();
        dispatcher.setQaService(qaService);
        dispatcher.setFeedbackService(feedbackService);
        dispatcher.setOpsService(opsService);
        dispatcher.setIndexService(indexService);

        // ---- 冒烟：覆盖成功路径与兜底路径 ----
        // 成功路径：知识库中有匹配 → R3 生成回答
        QuestionReq req = new QuestionReq(
                "s-0001",
                "2021001",
                "图书馆今天几点关门？",
                List.of(),
                System.currentTimeMillis(),
                Map.of());
        AnswerResp resp = (AnswerResp) dispatcher.dispatch(com.campuswall.qa.application.RequestType.ASK, req);

        System.out.println("== 冒烟调用完成 ==");
        System.out.println("msgId      : " + resp.msgId());
        System.out.println("intent     : " + resp.intentType());
        System.out.println("isFallback : " + resp.isFallback());
        System.out.println("answer     : " + resp.answerText());

        // 兜底路径：知识库中无匹配 → R4 FALLBACK
        QuestionReq fallbackReq = new QuestionReq(
                "s-0001",
                "2021001",
                "火星上有没有外星人？",
                List.of(),
                System.currentTimeMillis(),
                Map.of());
        AnswerResp fallbackResp = (AnswerResp) dispatcher.dispatch(com.campuswall.qa.application.RequestType.ASK, fallbackReq);
        System.out.println("fallback   : " + fallbackResp.isFallback());
        System.out.println("SMOKE_FALLBACK_CHECK=" + (fallbackResp.isFallback() ? "FALLBACK" : "OK"));

        // 任务对象可单独驱动（供 SSE 场景使用）
        AnswerTask task = qaService.create(
                new com.campuswall.qa.domain.model.Session("s-0002", "2021002",
                        com.campuswall.qa.domain.model.SessionState.ACTIVE),
                "校园卡丢了去哪里补办？");
        task.run();
        System.out.println("taskState  : " + task.getState());

        // ---- 启动 HTTP 服务器（REST + SSE）----
        // 无 --server 参数时仅做冒烟验证后退出（供 build.ps1 / gate.ps1 冒烟检查）；
        // 带 --server 参数时启动 HTTP 服务常驻。
        boolean startServer = args != null && args.length > 0 && "--server".equals(args[0]);
        if (!startServer) {
            System.out.println("== 冒烟验证完成，未指定 --server，退出 ==");
            return;
        }

        QaController qaController = new QaController(qaService);
        FeedbackController feedbackController = new FeedbackController(feedbackService);
        OpsController opsController = new OpsController(opsService);

        int port = 8080;
        if (args != null && args.length > 1) {
            try {
                port = Integer.parseInt(args[1]);
            } catch (NumberFormatException ignored) {
                // 使用默认端口
            }
        }
        QaHttpServer httpServer = new QaHttpServer(qaController, feedbackController, opsController, port);
        try {
            httpServer.start();
            System.out.println("Web UI   : http://localhost:" + port + "/");
            System.out.println("HTTP API : http://localhost:" + port + "/api/qa/ask");
        } catch (Exception e) {
            System.err.println("HTTP server failed to start: " + e.getMessage());
        }
    }
}
