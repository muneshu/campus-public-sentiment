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
import com.campuswall.qa.application.crawl.CrawlService;
import com.campuswall.qa.application.feedback.FeedbackService;
import com.campuswall.qa.application.index.KnowledgeIndexService;
import com.campuswall.qa.application.knowledge.DocParseService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.knowledge.LlmConfigService;
import com.campuswall.qa.application.knowledge.QaConfigService;
import com.campuswall.qa.application.ops.GapAnalysisService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.application.pipeline.AuditCitationService;
import com.campuswall.qa.application.pipeline.HybridRetrieverService;
import com.campuswall.qa.application.pipeline.LlmStreamService;
import com.campuswall.qa.application.pipeline.ProblemPreprocessor;
import com.campuswall.qa.application.pipeline.PromptAssembler;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.application.qa.ClarifyService;
import com.campuswall.qa.application.qa.ConversationService;
import com.campuswall.qa.application.qa.FollowUpService;
import com.campuswall.qa.application.cache.SemanticCache;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.infrastructure.audit.AuditAdapter;
import com.campuswall.qa.infrastructure.doc.DocxTextExtractor;
import com.campuswall.qa.infrastructure.doc.PdfTextExtractor;
import com.campuswall.qa.infrastructure.llm.DeepSeekLlmClient;
import com.campuswall.qa.infrastructure.rules.QaRuleLibrary;
import com.campuswall.qa.infrastructure.llm.ModelGateway;
import com.campuswall.qa.infrastructure.persistence.FileCrawlSourceRepository;
import com.campuswall.qa.infrastructure.persistence.FileCrawlStateRepository;
import com.campuswall.qa.infrastructure.persistence.FileKnowledgeRepository;
import com.campuswall.qa.infrastructure.persistence.FileLlmSettingsRepository;
import com.campuswall.qa.infrastructure.persistence.FileOperationLogRepository;
import com.campuswall.qa.infrastructure.persistence.FileQaConfigRepository;
import com.campuswall.qa.infrastructure.persistence.FileReviewRepository;
import com.campuswall.qa.infrastructure.persistence.FileRuleRepository;
import com.campuswall.qa.infrastructure.persistence.DemoDataSeeder;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.infrastructure.persistence.KnowledgeBaseSeeder;
import com.campuswall.qa.infrastructure.retrieval.RetrievalService;
import com.campuswall.qa.infrastructure.retrieval.VectorIndex;
import com.campuswall.qa.infrastructure.schedule.ScheduledCrawler;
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
        // 运营日志落文件（logs/qa-operation.log），供管理后台日志记录页查看（不提供导出）
        FileOperationLogRepository operationLogRepo = new FileOperationLogRepository();
        // 内容审核复核队列落文件（logs/qa-review.log），重启后处置状态不丢失
        FileReviewRepository reviewRepo = new FileReviewRepository();

        // 演示数据：各存储为空时注入热榜 / 问答 / 日志 / 复核样例，便于验收各板块
        boolean demoSeed = !"false".equalsIgnoreCase(System.getProperty("qa.demo.seed", "true"));
        if (demoSeed) {
            int seeded = DemoDataSeeder.seed(messageRepo, operationLogRepo, reviewRepo);
            System.out.println("演示数据   : " + (seeded > 0
                    ? "已注入 " + seeded + " 条问答及配套热榜 / 日志 / 复核样例（-Dqa.demo.seed=false 可关闭）"
                    : "已存在数据，跳过注入"));
        }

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
        WebKnowledgeFetcher webFetcher = webEnabled ? new WebKnowledgeFetcher() : null;
        qaService.setWebKnowledge(webFetcher);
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
        qaService.setOperationLogRepository(operationLogRepo);
        qaService.setReviewRepository(reviewRepo);
        // 多轮会话上下文（内存 6 轮 / 30 分钟）、推荐追问（FAQ + 热榜）与澄清追问（C2）
        ConversationService conversationService = new ConversationService();
        FollowUpService followUpService = new FollowUpService();
        followUpService.setKnowledgeRepository(knowledgeRepo);
        followUpService.setMessageRepository(messageRepo);
        ClarifyService clarifyService = new ClarifyService();
        clarifyService.setKnowledgeRepository(knowledgeRepo);
        clarifyService.setMessageRepository(messageRepo);
        qaService.setConversationService(conversationService);
        qaService.setFollowUpService(followUpService);
        qaService.setClarifyService(clarifyService);

        // ---- 应用层：索引 / 反馈 / 运营 / 调度 ----
        KnowledgeIndexService indexService = new KnowledgeIndexService();
        indexService.setChunkRepository(chunkRepo);

        FeedbackService feedbackService = new FeedbackService();
        feedbackService.setFeedbackRepository(feedbackRepo);
        feedbackService.setMessageRepository(messageRepo);

        OpsManageService opsManageService = new OpsManageService();
        opsManageService.setRuleRepository(ruleRepo);
        opsManageService.setFeedbackRepository(feedbackRepo);
        opsManageService.setMessageRepository(messageRepo);
        opsManageService.setOperationLogRepository(operationLogRepo);
        opsManageService.setReviewRepository(reviewRepo);
        // 知识缺口分析：兜底 / 低置信 / 转人工 / 负反馈四类信号聚类（结果缓存 5 分钟）
        GapAnalysisService gapAnalysisService = new GapAnalysisService();
        gapAnalysisService.setMessageRepository(messageRepo);
        gapAnalysisService.setFeedbackRepository(feedbackRepo);
        opsManageService.setGapAnalysisService(gapAnalysisService);
        System.out.println("运营日志   : " + operationLogRepo.source() + "（已留存 " + operationLogRepo.size() + " 条）");
        System.out.println("内容审核   : " + reviewRepo.source() + "（待复核 "
                + reviewRepo.count(ReviewItem.STATUS_PENDING, "") + " 条）");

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

        // B3 文档解析：docx 走 JDK 内置 zip，pdf 调用系统 pdftotext（未安装时页面提示手动粘贴）
        DocParseService docParseService = new DocParseService();
        docParseService.setExtractors(List.of(new DocxTextExtractor(), new PdfTextExtractor()));
        opsService.setDocParseService(docParseService);

        // B4 定时抓取：来源与状态落文件，正文复用联网检索的抓取与清洗能力
        FileCrawlSourceRepository crawlSourceRepo = new FileCrawlSourceRepository();
        FileCrawlStateRepository crawlStateRepo = new FileCrawlStateRepository();
        CrawlService crawlService = new CrawlService();
        crawlService.setSourceRepository(crawlSourceRepo);
        crawlService.setStateRepository(crawlStateRepo);
        crawlService.setPageFetcher(webFetcher);
        crawlService.setKnowledgeManageService(knowledgeService);
        crawlService.setOperationLogRepository(operationLogRepo);
        opsService.setCrawlService(crawlService);
        System.out.println("文档解析   : docx（内置 zip）/ pdf（pdftotext，未安装时降级为手动粘贴）");
        System.out.println("抓取来源   : " + crawlSourceRepo.source() + "（" + crawlSourceRepo.list().size() + " 个）");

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
        // 带 --server 参数或云端注入 PORT 环境变量时启动 HTTP 服务常驻。
        String envPort = System.getenv("PORT");
        boolean startServer = (args != null && args.length > 0 && "--server".equals(args[0]))
                || (envPort != null && !envPort.isBlank());
        if (!startServer) {
            System.out.println("== 冒烟验证完成，未指定 --server，退出 ==");
            return;
        }

        QaController qaController = new QaController(qaService);
        FeedbackController feedbackController = new FeedbackController(feedbackService);
        OpsController opsController = new OpsController(opsService);

        int port = resolvePort(args, envPort);
        QaHttpServer httpServer = new QaHttpServer(qaController, feedbackController, opsController, port);
        try {
            httpServer.start();
            System.out.println("Web UI   : http://localhost:" + port + "/");
            System.out.println("HTTP API : http://localhost:" + port + "/api/qa/ask");
            // B4 定时抓取：每天 03:00 串行抓取启用来源（-Dqa.crawl.cron=false 可关闭）
            boolean crawlCron = !"false".equalsIgnoreCase(System.getProperty("qa.crawl.cron", "true"));
            if (crawlCron) {
                ScheduledCrawler crawler = new ScheduledCrawler();
                crawler.setCrawlService(crawlService);
                crawler.start();
                System.out.println("定时抓取 : 每日 03:00（-Dqa.crawl.cron=false 可关闭）");
            } else {
                System.out.println("定时抓取 : 已关闭（-Dqa.crawl.cron=false）");
            }
        } catch (Exception e) {
            System.err.println("HTTP server failed to start: " + e.getMessage());
        }
    }

    /** 端口解析优先级：--server 参数 > 云端注入的 PORT 环境变量 > 默认 8080。 */
    private static int resolvePort(String[] args, String envPort) {
        if (args != null && args.length > 1) {
            try {
                return Integer.parseInt(args[1]);
            } catch (NumberFormatException ignored) {
                // 参数非法时回退到环境变量 / 默认端口
            }
        }
        if (envPort != null && !envPort.isBlank()) {
            try {
                return Integer.parseInt(envPort.trim());
            } catch (NumberFormatException ignored) {
                // 环境变量非法时回退默认端口
            }
        }
        return 8080;
    }
}
