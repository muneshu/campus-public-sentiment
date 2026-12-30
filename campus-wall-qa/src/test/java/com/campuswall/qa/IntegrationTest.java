package com.campuswall.qa;

import com.campuswall.qa.api.controller.FeedbackController;
import com.campuswall.qa.api.controller.OpsController;
import com.campuswall.qa.api.controller.QaController;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.CitationDto;
import com.campuswall.qa.api.dto.QuestionReq;
import com.campuswall.qa.api.http.JsonWriter;
import com.campuswall.qa.api.http.QaHttpServer;
import com.campuswall.qa.application.OpsService;
import com.campuswall.qa.application.QaService;
import com.campuswall.qa.application.RequestDispatcher;
import com.campuswall.qa.application.RequestType;
import com.campuswall.qa.application.RequestValidator;
import com.campuswall.qa.application.cache.SemanticCache;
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
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditResult;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.model.IntentType;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.RuleRepository;
import com.campuswall.qa.infrastructure.audit.AuditAdapter;
import com.campuswall.qa.infrastructure.llm.DeepSeekLlmClient;
import com.campuswall.qa.infrastructure.llm.ModelGateway;
import com.campuswall.qa.infrastructure.persistence.FileKnowledgeRepository;
import com.campuswall.qa.infrastructure.persistence.DemoDataSeeder;
import com.campuswall.qa.infrastructure.persistence.FileLlmSettingsRepository;
import com.campuswall.qa.infrastructure.persistence.FileOperationLogRepository;
import com.campuswall.qa.infrastructure.persistence.FileQaConfigRepository;
import com.campuswall.qa.infrastructure.persistence.FileReviewRepository;
import com.campuswall.qa.infrastructure.persistence.FileRuleRepository;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.infrastructure.persistence.KnowledgeBaseSeeder;
import com.campuswall.qa.infrastructure.rules.QaRuleLibrary;
import com.campuswall.qa.infrastructure.retrieval.RetrievalService;
import com.campuswall.qa.infrastructure.retrieval.VectorIndex;
import com.campuswall.qa.support.TestKit;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 集成用例：覆盖真实实现（VectorIndex / ModelGateway / AuditAdapter / KnowledgeBaseSeeder /
 * JsonWriter / QaHttpServer），保证行覆盖率达标（G6 ≥ 60%）。
 */
public final class IntegrationTest {

    public List<TestKit.Result> run() {
        TestKit kit = new TestKit();
        kit.add("TC-SEED", "INFRA", this::knowledgeSeed);
        kit.add("TC-VECTOR", "INFRA", this::vectorIndexSearch);
        kit.add("TC-LLM", "INFRA", this::modelGatewayStream);
        kit.add("TC-LLM-DEEPSEEK", "INFRA", this::deepSeekSseClient);
        kit.add("TC-LLM-CONFIG", "OPS", this::llmSettingsRoundTrip);
        kit.add("TC-AUDIT", "INFRA", this::auditAdapter);
        kit.add("TC-RULES", "INFRA", this::rulesLibrary);
        kit.add("TC-RULES-HOT", "INFRA", this::rulesReload);
        kit.add("TC-QARULES", "INFRA", this::qaRuleLibrary);
        kit.add("TC-BANWORDS", "OPS", this::bannedWordLibrary);
        kit.add("TC-FAQ", "OPS", this::faqLibrary);
        kit.add("TC-DOC-INDEX", "OPS", this::knowledgeDocIndex);
        kit.add("TC-QACONFIG", "OPS", this::qaConfigAndStrategy);
        kit.add("TC-HOT", "OPS", this::hotQuestions);
        kit.add("TC-HOT-RANK", "OPS", this::hotRanking);
        kit.add("TC-OPLOG", "OPS", this::operationLogs);
        kit.add("TC-REVIEW", "OPS", this::contentReview);
        kit.add("TC-SSE", "HTTP", this::streamSse);
        kit.add("TC-DEMO-SEED", "OPS", this::demoDataSeed);
        kit.add("TC-JSON", "HTTP", this::jsonWriter);
        kit.add("TC-E2E", "E2E", this::endToEndPipeline);
        kit.add("TC-HTTP", "HTTP", this::httpServer);
        kit.add("TC-STATS", "OPS", this::opsStatistics);
        return kit.run();
    }

    private void opsStatistics() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        InMemoryRepositories.InMemoryFeedbackRepository feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        OpsManageService manage = new OpsManageService();
        manage.setMessageRepository(messages);
        manage.setFeedbackRepository(feedbacks);

        Map<String, Object> empty = manage.statistics();
        TestKit.assertEquals(0, empty.get("askCount"), "无回答时提问量应为 0");
        TestKit.assertEquals(0.0, empty.get("fallbackRate"), "无回答时兜底率应为 0");
        TestKit.assertEquals(0, empty.get("avgLatencyMs"), "无回答时平均时延应为 0");

        Answer normal = new Answer("m1", "s1", "正常回答");
        normal.setAuditStatus(AuditStatus.PASS);
        normal.setLatencyMs(100);
        messages.saveAnswerWithCitations(normal);

        Answer fallback = new Answer("m2", "s1", "兜底回答");
        fallback.setIsFallback(Boolean.TRUE);
        fallback.setAuditStatus(AuditStatus.PASS);
        fallback.setLatencyMs(300);
        messages.saveAnswerWithCitations(fallback);

        Answer blocked = new Answer("m3", "s1", "拦截回答");
        blocked.setIsFallback(Boolean.TRUE);
        blocked.setAuditStatus(AuditStatus.REJECT);
        blocked.setLatencyMs(200);
        messages.saveAnswerWithCitations(blocked);

        Map<String, Object> report = manage.statistics();
        TestKit.assertEquals(3, report.get("askCount"), "提问量应为 3");
        TestKit.assertEquals(0.3333, report.get("fallbackRate"), "兜底率应为 1/3（拦截不重复计入）");
        TestKit.assertEquals(0.3333, report.get("blockRate"), "拦截率应为 1/3");
        TestKit.assertEquals(200, report.get("avgLatencyMs"), "平均时延应为 200ms");
    }

    private void knowledgeSeed() {
        List<Chunk> chunks = KnowledgeBaseSeeder.seed();
        TestKit.assertTrue(chunks.size() >= 20, "种子数据应覆盖 20 条以上高频校园问答");
        Chunk first = chunks.get(0);
        TestKit.assertEquals("1001", first.getDocId(), "第一条 docId 应为 1001");
        TestKit.assertNotNull(first.getTitle(), "种子切片应携带标题");
        TestKit.assertNotNull(first.getSourceUrl(), "种子切片应携带来源链接");
        for (Chunk chunk : chunks) {
            TestKit.assertTrue(chunk.getSourceUrl().startsWith("http"), "来源链接应为可访问地址");
            TestKit.assertTrue(chunk.getText() != null && chunk.getText().length() > 20, "切片正文不应为空且具备描述信息");
        }
    }

    private void vectorIndexSearch() {
        VectorIndex index = new VectorIndex("test", 1);
        List<Chunk> chunks = KnowledgeBaseSeeder.seed();
        index.upsert(chunks);
        TestKit.assertEquals(chunks.size(), index.size(), "索引应包含全部种子切片");

        List<Chunk> hits = index.searchByText("图书馆开放时间", 3);
        TestKit.assertFalse(hits.isEmpty(), "图书馆问题应命中切片");
        TestKit.assertEquals("图书馆开放时间", hits.get(0).getTitle(), "最相关切片应为图书馆开放时间");
        TestKit.assertTrue(hits.get(0).getScore() > 0.5f, "高相关问题得分应 > 0.5");

        // 空查询应安全返回空
        TestKit.assertTrue(index.searchByText("", 5).isEmpty(), "空查询应返回空");
        TestKit.assertTrue(index.search(new float[0], 5).isEmpty(), "空向量应返回空");

        // 空索引 upsert 后应为空
        index.upsert(List.of());
        TestKit.assertEquals(0, index.size(), "空列表 upsert 后索引应为空");
    }

    private void modelGatewayStream() {
        ModelGateway gateway = new ModelGateway();
        gateway.setModel("test-model");
        gateway.setTemperature(0.3);

        String prompt = "[知识片段]\n<c1> 图书馆 8:00-22:00 开放\n[问题] 图书馆几点开门？";
        StringBuilder sb = new StringBuilder();
        gateway.generateStream(prompt, sb::append);
        String answer = sb.toString();
        TestKit.assertTrue(answer.contains("8:00-22:00"), "流式生成应包含知识片段内容");
        TestKit.assertTrue(answer.startsWith("根据校园墙"), "回答应以模板开头");

        // 无知识片段时应返回兜底话术
        StringBuilder empty = new StringBuilder();
        gateway.generateStream("[问题] 随便问", empty::append);
        TestKit.assertTrue(empty.toString().contains("没有找到"), "无知识应返回未找到话术");

        TestKit.assertEquals("test-model", gateway.getModel(), "model getter 应一致");
    }

    /**
     * 真实模型客户端：用本地模拟 SSE 服务验证 DeepSeek 协议解析、鉴权头与密钥缺失时的降级信号。
     */
    private void deepSeekSseClient() {
        com.sun.net.httpserver.HttpServer mock = null;
        try {
            mock = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            java.util.concurrent.atomic.AtomicReference<String> authorization = new java.util.concurrent.atomic.AtomicReference<>("");
            mock.createContext("/chat/completions", exchange -> {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                String sse = "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"图书馆\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"8:00 开门\"}}]}\n\n"
                        + "data: [DONE]\n\n";
                byte[] bytes = sse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, bytes.length);
                try (java.io.OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            });
            mock.start();
            int port = mock.getAddress().getPort();
            LlmSettings settings = new LlmSettings("http://127.0.0.1:" + port, "deepseek-chat", "sk-test", 20, 0.2);
            DeepSeekLlmClient client = new DeepSeekLlmClient(settings);
            StringBuilder answer = new StringBuilder();
            client.generateStream("[知识片段]\n<c1> 图书馆 8:00-22:00 开放\n[问题] 几点开门？", answer::append);
            TestKit.assertEquals("图书馆8:00 开门", answer.toString(), "SSE 增量 token 应拼接为完整答案");
            TestKit.assertEquals("Bearer sk-test", authorization.get(), "请求应携带 Bearer 鉴权头");

            TestKit.assertThrows(IllegalStateException.class,
                    () -> new DeepSeekLlmClient(LlmSettings.defaults()).generateStream("测试", token -> {
                    }),
                    "未配置 API Key 时应抛错，由编排层降级为原文摘要");
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            if (mock != null) {
                mock.stop(0);
            }
        }
    }

    /**
     * 模型配置：字段兜底裁剪、密钥掩码、文件持久化，以及后台二次保存不清空密钥。
     */
    private void llmSettingsRoundTrip() {
        LlmSettings defaults = LlmSettings.defaults();
        TestKit.assertFalse(defaults.enabled(), "出厂默认未接入模型");
        TestKit.assertEquals("****", new LlmSettings("", "", "sk-1234", 0, 9).normalized().maskedApiKey(),
                "短密钥应整体掩码");
        LlmSettings normalized = new LlmSettings("https://api.deepseek.com/", "", "sk-abcdefgh1234", 999, 5).normalized();
        TestKit.assertEquals("https://api.deepseek.com", normalized.baseUrl(), "服务地址末尾斜杠应去掉");
        TestKit.assertEquals("deepseek-chat", normalized.model(), "空模型名回退默认");
        TestKit.assertEquals(60, normalized.timeoutSeconds(), "超时越界回退默认 60 秒");
        TestKit.assertEquals(0.3, normalized.temperature(), "温度越界回退默认 0.3");
        TestKit.assertEquals("sk-a****1234", normalized.maskedApiKey(), "长密钥应保留首尾各 4 位");

        java.nio.file.Path file = null;
        try {
            file = java.nio.file.Files.createTempFile("llm-settings", ".properties");
            java.nio.file.Files.deleteIfExists(file);
            FileLlmSettingsRepository repository = new FileLlmSettingsRepository(file);
            LlmSettings saved = repository.save(
                    new LlmSettings("https://api.deepseek.com", "deepseek-chat", "sk-abcdefgh1234", 45, 0.2));
            TestKit.assertTrue(saved.enabled(), "保存后应视为已接入");
            TestKit.assertEquals("sk-abcdefgh1234", repository.load().apiKey(), "密钥应落文件并可读回");
            TestKit.assertEquals(45, repository.load().timeoutSeconds(), "超时应落文件");

            LlmConfigService service = new LlmConfigService();
            service.setRepository(repository);
            LlmSettings kept = service.save(
                    new LlmSettings("https://api.deepseek.com", "deepseek-chat", "", 45, 0.2));
            TestKit.assertEquals("sk-abcdefgh1234", kept.apiKey(), "密钥留空应沿用原值");
            LlmSettings masked = service.save(
                    new LlmSettings("https://api.deepseek.com", "deepseek-chat", "sk-a****1234", 45, 0.2));
            TestKit.assertEquals("sk-abcdefgh1234", masked.apiKey(), "回传掩码不应覆盖真实密钥");
        } catch (java.io.IOException ex) {
            throw new RuntimeException(ex);
        } finally {
            if (file != null) {
                try {
                    java.nio.file.Files.deleteIfExists(file);
                } catch (java.io.IOException ignored) {
                    // 临时文件清理失败不影响用例结论
                }
            }
        }
    }

    private void auditAdapter() {
        AuditAdapter audit = new AuditAdapter();
        audit.setProvider("LOCAL");

        AuditResult pass = audit.audit("图书馆几点开门");
        TestKit.assertEquals(AuditStatus.PASS, pass.getStatus(), "正常文本应通过审核");

        AuditResult reject = audit.audit("这里有赌博和毒品内容");
        TestKit.assertEquals(AuditStatus.REJECT, reject.getStatus(), "敏感词应被拒绝");
        TestKit.assertFalse(reject.getHitWords().isEmpty(), "拒绝结果应包含命中词");

        AuditResult nullText = audit.audit(null);
        TestKit.assertEquals(AuditStatus.PASS, nullText.getStatus(), "空文本应通过");
    }

    private void rulesLibrary() {
        try {
            Path file = Files.createTempFile("qa-rules-", ".txt");
            try {
                String content = "# 测试规则库\n"
                        + "\n"
                        + "代考|违法违规|high|block\n"
                        + "办证|违法违规|medium|review\n"
                        + "免费领取|广告营销|low|flag\n"
                        + "\n"
                        + "格式不合法的行\n";
                Files.write(file, content.getBytes(StandardCharsets.UTF_8));

                AuditAdapter audit = new AuditAdapter(file);
                TestKit.assertEquals(3, audit.getRuleCount(), "应跳过注释、空行与非法行");

                AuditResult block = audit.audit("求代考服务");
                TestKit.assertEquals(AuditStatus.REJECT, block.getStatus(), "block 词条应拦截");
                TestKit.assertEquals("违法违规", block.getRiskLabel(), "风险标签应为命中分类");
                TestKit.assertTrue(block.getRiskScore() >= 55, "high 级命中风险分应不小于 55");

                AuditResult review = audit.audit("办证小广告");
                TestKit.assertEquals(AuditStatus.REVIEW, review.getStatus(), "review 词条应转人工复核");

                AuditResult flag = audit.audit("免费领取资料");
                TestKit.assertEquals(AuditStatus.PASS, flag.getStatus(), "flag 词条应放行");
                TestKit.assertEquals(1, flag.getHitWords().size(), "flag 命中词应被记录");

                AuditResult clean = audit.audit("图书馆几点开门");
                TestKit.assertEquals(AuditStatus.PASS, clean.getStatus(), "未命中应放行");
                TestKit.assertEquals("NONE", clean.getRiskLabel(), "未命中风险标签应为 NONE");
            } finally {
                Files.deleteIfExists(file);
            }

            AuditAdapter fallback = new AuditAdapter(Paths.get("不存在的规则文件.txt"));
            TestKit.assertEquals("BUILTIN", fallback.getRulesSource(), "规则文件缺失应回退内置词表");
            TestKit.assertEquals(AuditStatus.REJECT, fallback.audit("网络赌博").getStatus(), "内置词表应拦截赌博");
        } catch (IOException ex) {
            throw new IllegalStateException("规则库用例执行失败", ex);
        }
    }

    private void rulesReload() {
        try {
            Path file = Files.createTempFile("qa-rules-hot-", ".txt");
            try {
                Files.write(file, "代考|违法违规|high|block\n".getBytes(StandardCharsets.UTF_8));
                AuditAdapter audit = new AuditAdapter(file);
                TestKit.assertEquals(AuditStatus.REJECT, audit.audit("求代考").getStatus(), "初始规则应拦截代考");
                TestKit.assertEquals(AuditStatus.PASS, audit.audit("刷单").getStatus(), "初始规则未收录刷单");

                Files.write(file, "刷单|违法违规|high|block\n".getBytes(StandardCharsets.UTF_8));
                Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 5000));

                TestKit.assertEquals(AuditStatus.REJECT, audit.audit("刷单").getStatus(), "规则文件变更后应自动热更新");
                TestKit.assertEquals(AuditStatus.PASS, audit.audit("求代考").getStatus(), "旧规则应被新文件内容替换");
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("规则热更新用例执行失败", ex);
        }
    }

    private void hotQuestions() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        TestKit.assertEquals(0, messages.listHotQuestions(5).size(), "无提问时热门列表应为空");

        messages.saveQuestion(new Question("q1", "s1", "图书馆几点关门？"));
        messages.saveQuestion(new Question("q2", "s2", "图书馆几点关门"));
        messages.saveQuestion(new Question("q3", "s3", "食堂几点开门？"));

        List<String> hot = messages.listHotQuestions(5);
        TestKit.assertEquals(2, hot.size(), "仅标点不同的提问应归一为同一问题");
        TestKit.assertEquals("图书馆几点关门？", hot.get(0), "次数最多的提问应排第一");

        OpsManageService noRepo = new OpsManageService();
        TestKit.assertEquals(0, noRepo.hotQuestions(5).size(), "未装配仓储时应返回空列表");
    }

    /** TC-HOT-RANK：热榜排行带提问次数，统计报表同步返回排行视图。 */
    private void hotRanking() {
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        messages.saveQuestion(new Question("q1", "s1", "图书馆几点关门？"));
        messages.saveQuestion(new Question("q2", "s2", "图书馆几点关门"));
        messages.saveQuestion(new Question("q3", "s3", "食堂几点开门？"));

        List<HotQuestion> ranking = messages.listHotQuestionRanking(5);
        TestKit.assertEquals(2, ranking.size(), "热榜应按归一化问题去重");
        TestKit.assertEquals("图书馆几点关门？", ranking.get(0).question(), "次数最多的提问应排第一");
        TestKit.assertEquals(2, ranking.get(0).count(), "同一问题的不同标点应累计次数");
        TestKit.assertEquals(1, ranking.get(1).count(), "不同问题单独计数");
        TestKit.assertEquals(1, messages.listHotQuestionRanking(1).size(), "热榜应支持 Top N 截断");

        OpsManageService manage = new OpsManageService();
        manage.setMessageRepository(messages);
        List<?> hot = (List<?>) manage.statistics().get("hotRanking");
        TestKit.assertEquals(2, hot.size(), "统计报表应返回热榜排行");
        Map<?, ?> first = (Map<?, ?>) hot.get(0);
        TestKit.assertEquals(1, first.get("rank"), "热榜排名应从 1 开始");
        TestKit.assertEquals("图书馆几点关门？", first.get("question"), "热榜应返回问题原文");
        TestKit.assertEquals(2, first.get("count"), "热榜应返回累计次数");
    }

    /** TC-OPLOG：问答与管理操作留痕、分页过滤、文件持久化与重启恢复。 */
    private void operationLogs() {
        Path file = null;
        try {
            file = Files.createTempFile("qa-oplog", ".log");
            Files.deleteIfExists(file);
            FileOperationLogRepository logs = new FileOperationLogRepository(file);
            TestKit.assertEquals(0, logs.size(), "新日志文件应为空");
            TestKit.assertEquals(0, logs.count("", ""), "空日志查询应为 0 条");
            TestKit.assertTrue(logs.list(1, 10, "", "").isEmpty(), "空日志分页应为空");

            logs.append(OperationLog.admin("RULE_SAVE", "代刷课", "处置 block / 启用"));
            logs.append(OperationLog.qa("图书馆几点关门？", "21:00 闭馆", "u-1001", "PASS", 120));
            logs.append(OperationLog.qa("宿舍\n几点熄灯？", "23:00 熄灯", "u-1001", "FALLBACK", 30));

            TestKit.assertEquals(3, logs.size(), "日志应按追加顺序留存");
            TestKit.assertEquals(3, logs.count("", ""), "日志总数应为 3");
            TestKit.assertEquals(1, logs.count("ADMIN", ""), "管理操作日志应为 1 条");
            TestKit.assertEquals(2, logs.count("QA", "u-1001"), "问答日志应按用户过滤");

            List<OperationLog> page1 = logs.list(1, 1, "QA", "");
            TestKit.assertEquals(1, page1.size(), "第一页应返回 1 条");
            TestKit.assertEquals("23:00 熄灯", page1.get(0).answer(), "最新日志应排在最前");
            TestKit.assertEquals(1, logs.list(2, 1, "QA", "").size(), "第二页应返回剩余 1 条");
            TestKit.assertTrue(logs.list(9, 1, "QA", "").isEmpty(), "超出页码应返回空");
            TestKit.assertEquals(1, logs.list(1, 10, "QA", "熄灯").size(), "关键词应支持正文匹配");
            TestKit.assertFalse(page1.get(0).question().contains("\n"), "日志内容应单行化后落库");

            FileOperationLogRepository reloaded = new FileOperationLogRepository(file);
            TestKit.assertEquals(3, reloaded.size(), "日志应落盘并可重启恢复");
            TestKit.assertEquals(2, reloaded.count("QA", ""), "重启后问答日志应完整");
            TestKit.assertEquals("代刷课", reloaded.list(1, 10, "ADMIN", "").get(0).question(),
                    "重启后管理日志应保留操作对象");

            FileOperationLogRepository limited = new FileOperationLogRepository(file, 2);
            TestKit.assertEquals(2, limited.size(), "容量上限应只保留最近日志");
            TestKit.assertEquals("23:00 熄灯", limited.list(1, 2, "QA", "").get(0).answer(),
                    "容量裁剪应保留最新记录");

            // 管理端写操作自动留痕
            InMemoryRepositories.InMemoryRuleRepository rules = new InMemoryRepositories.InMemoryRuleRepository();
            OpsManageService manage = new OpsManageService();
            manage.setRuleRepository(rules);
            manage.setOperationLogRepository(logs);
            OpsService service = new OpsService();
            service.setOpsManageService(manage);
            service.saveRule(new RuleRepository.SensitiveRule("", "代抢课", "学术诚信", "block", "high", true));
            TestKit.assertEquals(1, logs.count("ADMIN", "代抢课"), "管理端保存词条应自动写日志");

            // 问答链路自动留痕
            var sessions = new InMemoryRepositories.InMemorySessionRepository();
            var messages = new InMemoryRepositories.InMemoryMessageRepository();
            var feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
            var chunks = new InMemoryRepositories.InMemoryChunkRepository();
            var vectorIndex = new VectorIndex("campus_wall_chunks", 1);
            InMemoryRepositories.InMemoryOperationLogRepository qaLogs =
                    new InMemoryRepositories.InMemoryOperationLogRepository();
            QaService qaService = buildQaService(sessions, messages, feedbacks, chunks, vectorIndex);
            qaService.setOperationLogRepository(qaLogs);
            qaService.ask(new QuestionReq("s-log", "u-log-9", "火星有没有外星人", null, null, Map.of()));
            TestKit.assertEquals(1, qaLogs.count("QA", "u-log-9"), "问答回答应自动写入留痕日志");
            TestKit.assertTrue("FALLBACK".equals(qaLogs.list(1, 1, "QA", "").get(0).status()),
                    "兜底回答的日志结论应为 FALLBACK");
        } catch (IOException ex) {
            throw new IllegalStateException("运营日志用例执行失败", ex);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响用例结论
                }
            }
        }
    }

    /** TC-REVIEW：复核队列入队去重、状态流转、文件持久化与修正入库沉淀 FAQ。 */
    private void contentReview() {
        Path file = null;
        try {
            file = Files.createTempFile("qa-review", ".log");
            Files.deleteIfExists(file);
            FileReviewRepository repo = new FileReviewRepository(file);
            TestKit.assertEquals(0, repo.count("", ""), "新复核队列应为空");
            TestKit.assertTrue(repo.find("none").isEmpty(), "不存在的复核记录应返回空");

            repo.enqueue(ReviewItem.pending("msg-r1", "奖学金怎么申请", "旧回答", "REVIEW"));
            repo.enqueue(ReviewItem.pending("msg-r1", "重复入队", "重复回答", "REVIEW"));
            TestKit.assertEquals(1, repo.count("", ""), "同一 reviewId 不应重复入队");
            TestKit.assertEquals(1, repo.count("PENDING", "奖学金"), "待复核条目应可按关键词过滤");
            TestKit.assertTrue(repo.updateStatus("msg-r1", "WRONG", "答案过时"), "状态流转应成功");
            TestKit.assertEquals(1, repo.count("WRONG", ""), "标记错误后应进入待修正");
            TestKit.assertFalse(repo.updateStatus("none", "APPROVED", ""), "不存在的记录不可更新");

            FileReviewRepository reloaded = new FileReviewRepository(file);
            TestKit.assertEquals("WRONG", reloaded.find("msg-r1").orElseThrow().status(), "复核状态应落盘可恢复");
            TestKit.assertEquals("答案过时", reloaded.find("msg-r1").orElseThrow().note(), "复核备注应落盘");

            // 修正入库：沉淀为 FAQ（同问法覆盖，不产生重复条目）
            var knowledgeRepo = new InMemoryRepositories.InMemoryKnowledgeRepository();
            KnowledgeManageService knowledge = new KnowledgeManageService();
            knowledge.setRepository(knowledgeRepo);
            var reviews = new InMemoryRepositories.InMemoryReviewRepository();
            OpsManageService manage = new OpsManageService();
            manage.setReviewRepository(reviews);
            manage.setOperationLogRepository(new InMemoryRepositories.InMemoryOperationLogRepository());
            OpsService service = new OpsService();
            service.setOpsManageService(manage);
            service.setKnowledgeManageService(knowledge);

            reviews.enqueue(ReviewItem.pending("msg-r2", "校车几点发车", "旧回答", "REVIEW"));
            TestKit.assertEquals("APPROVED", service.handleReview("msg-r2", "PASS", "", null, "其他")
                    .orElseThrow().status(), "通过复核应标记 APPROVED");
            reviews.enqueue(ReviewItem.pending("msg-r3", "校车几点发车", "旧回答", "REVIEW"));
            ReviewItem fixed = service.handleReview("msg-r3", "FIXED", "已核对校车时刻",
                    "每天早上 7:30 从北门发车。", "后勤").orElseThrow();
            TestKit.assertEquals("FIXED", fixed.status(), "修正入库应标记 FIXED");
            FaqEntry faq = knowledge.listFaqs().stream()
                    .filter(entry -> "校车几点发车".equals(entry.question())).findFirst().orElseThrow();
            TestKit.assertEquals("每天早上 7:30 从北门发车。", faq.answer(), "修正答案应沉淀为 FAQ");

            reviews.enqueue(ReviewItem.pending("msg-r4", "校车几点发车", "旧回答", "REVIEW"));
            service.handleReview("msg-r4", "FIXED", "", "每天早上 7:00 从北门发车。", "后勤");
            TestKit.assertEquals(1L, knowledge.listFaqs().stream()
                    .filter(entry -> "校车几点发车".equals(entry.question())).count(), "同问法应覆盖不重复");
            TestKit.assertEquals("每天早上 7:00 从北门发车。", knowledge.listFaqs().stream()
                    .filter(entry -> "校车几点发车".equals(entry.question())).findFirst().orElseThrow().answer(),
                    "重复修正应覆盖原答案");
            TestKit.assertThrows(IllegalArgumentException.class,
                    () -> service.handleReview("msg-r4", "FIXED", "", "  ", "后勤"),
                    "修正入库未填标准答案应被拒绝");
            TestKit.assertTrue(service.handleReview("none", "APPROVED", "", null, "其他").isEmpty(),
                    "不存在的复核记录应返回空");
            TestKit.assertThrows(IllegalArgumentException.class,
                    () -> service.handleReview("msg-r4", "WHAT", "", null, "其他"),
                    "非法处置结论应被拒绝");

            // 问答链路：审核转人工的回答自动进入复核队列
            var reviewQueue = new InMemoryRepositories.InMemoryReviewRepository();
            var qaSessions = new InMemoryRepositories.InMemorySessionRepository();
            var qaMessages = new InMemoryRepositories.InMemoryMessageRepository();
            var qaFeedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
            var qaChunks = new InMemoryRepositories.InMemoryChunkRepository();
            var qaIndex = new VectorIndex("campus_wall_chunks", 1);
            QaService qaService = buildQaService(qaSessions, qaMessages, qaFeedbacks, qaChunks, qaIndex);
            qaService.setReviewRepository(reviewQueue);
            Path ruleFile = Files.createTempFile("review-rule", ".txt");
            try {
                Files.write(ruleFile, String.join("\n", "[audit]",
                        "synonym|review|medium|广告营销|加微信,私聊我").getBytes(StandardCharsets.UTF_8));
                QaRuleLibrary reviewRules = new QaRuleLibrary(ruleFile);
                AuditAdapter adapter = new AuditAdapter(Paths.get("不存在的规则文件.txt"));
                adapter.setRuleLibrary(reviewRules);
                qaService.setAuditClient(adapter);
                AnswerResp resp = qaService.ask(new QuestionReq("s-review", "u-review", "加微信领取资料",
                        null, null, Map.of()));
                TestKit.assertEquals(AuditStatus.REVIEW, resp.auditStatus(), "转人工审核的回答应标记 REVIEW");
                TestKit.assertEquals(1, reviewQueue.count("PENDING", "加微信"), "转人工回答应自动进入复核队列");
            } finally {
                Files.deleteIfExists(ruleFile);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("内容审核用例执行失败", ex);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响用例结论
                }
            }
        }
    }

    private void qaRuleLibrary() {
        try {
            Path file = Files.createTempFile("qa-strong-", ".txt");
            try {
                String content = String.join("\n",
                        "[audit]",
                        "exact|block|high|违法违规|代考",
                        "regex|block|high|违法违规|(网络|在线).{0,3}(赌博|博彩)",
                        "synonym|review|medium|广告营销|加微信,私聊我",
                        "[audit-allow]",
                        "exact|校园贷政策咨询",
                        "[faq]",
                        "图书馆几点开门？;图书馆开放时间|周一至周五 8:00-22:00|https://lib.cumt.edu.cn",
                        "[business]",
                        "require-citation=true",
                        "no-citation-fallback=false");
                Files.write(file, content.getBytes(StandardCharsets.UTF_8));

                QaRuleLibrary lib = new QaRuleLibrary(file);
                TestKit.assertEquals(3, lib.auditRuleCount(), "审核强规则应为 3 条");
                TestKit.assertEquals(1, lib.faqCount(), "FAQ 强规则应为 1 条");

                var faq = lib.matchFaq("图书馆几点开门");
                TestKit.assertTrue(faq.isPresent(), "去标点后应命中 FAQ 强规则");
                TestKit.assertTrue(faq.get().answer().contains("8:00-22:00"), "应返回标准答案");
                TestKit.assertFalse(lib.matchFaq("食堂几点开门").isPresent(), "未收录问法不应误命中");

                TestKit.assertEquals(AuditStatus.REJECT, lib.audit("求代考").orElseThrow().status(), "exact 规则应拦截");
                TestKit.assertEquals(AuditStatus.REJECT, lib.audit("网络博彩").orElseThrow().status(), "regex 规则应拦截");
                TestKit.assertEquals(AuditStatus.REVIEW, lib.audit("加微信领取资料").orElseThrow().status(),
                        "synonym 规则应转人工");
                TestKit.assertTrue(lib.audit("校园贷政策咨询").isEmpty(), "白名单应压制强规则");
                TestKit.assertTrue(lib.whitelisted("校园贷政策咨询"), "白名单应可整体放行");
                TestKit.assertFalse(lib.whitelisted("代考"), "普通文本不应命中白名单");
                TestKit.assertTrue(lib.requireCitation(), "业务规则应读到 require-citation=true");
                TestKit.assertFalse(lib.noCitationFallback(), "业务规则应读到 no-citation-fallback=false");

                AuditAdapter composed = new AuditAdapter(Paths.get("不存在的规则文件.txt"));
                composed.setRuleLibrary(lib);
                TestKit.assertEquals(AuditStatus.REJECT, composed.audit("网络博彩").getStatus(),
                        "强规则应优先于关键词规则");

                QaRuleLibrary missing = new QaRuleLibrary(Paths.get("不存在的强规则.txt"));
                TestKit.assertEquals("EMPTY", missing.source(), "缺失规则文件应回退为空规则");
                TestKit.assertTrue(missing.audit("求代考").isEmpty(), "空规则不应命中任何文本");
            } finally {
                Files.deleteIfExists(file);
            }

            QaRuleLibrary real = new QaRuleLibrary(Paths.get("config/qa-rules.txt"));
            TestKit.assertTrue(real.faqCount() >= 4, "仓库规则文件应解析出 FAQ 强命中条目");
            TestKit.assertTrue(real.auditRuleCount() >= 4, "仓库规则文件应解析出审核强规则条目");
        } catch (IOException ex) {
            throw new IllegalStateException("强规则库用例执行失败", ex);
        }
    }

    /** TC-BANWORDS：违禁词库文件持久化、增删改，以及与强规则库合并生效。 */
    private void bannedWordLibrary() {
        try {
            Path file = Files.createTempFile("banned-words", ".txt");
            Files.writeString(file, "代刷课|学术诚信|block|high|true\n"
                    + "黄牛票|广告营销|review|medium|true\n"
                    + "旧词条|其他|block|low|false\n", StandardCharsets.UTF_8);
            FileRuleRepository repo = new FileRuleRepository(file);
            TestKit.assertEquals(3, repo.list().size(), "词条文件应全部加载");
            TestKit.assertEquals(List.of("代刷课"), repo.matchSensitiveWords("有人能代刷课吗"), "启用词条应命中");
            TestKit.assertTrue(repo.matchSensitiveWords("旧词条有人要吗").isEmpty(), "停用词条不应命中");

            // 新增：缺省 ruleId 以词条内容为准
            RuleRepository.SensitiveRule added = repo.save(
                    new RuleRepository.SensitiveRule("", "卖答案", "学术诚信", "block", "high", true));
            TestKit.assertEquals("卖答案", added.ruleId(), "新增词条的主键应回填为词条内容");
            TestKit.assertEquals(4, repo.list().size(), "新增后词条数应为 4");
            TestKit.assertThrows(IllegalArgumentException.class,
                    () -> repo.save(new RuleRepository.SensitiveRule("", "卖答案", "学术诚信", "block", "high", true)),
                    "同名词条应被拒绝");

            // 编辑处置动作 + 重命名（旧词条 → 过期词条）
            repo.save(new RuleRepository.SensitiveRule("黄牛票", "黄牛票", "广告营销", "block", "high", true));
            repo.save(new RuleRepository.SensitiveRule("旧词条", "过期词条", "其他", "review", "low", true));
            boolean renamed = repo.list().stream()
                    .anyMatch(r -> "过期词条".equals(r.word()) && "review".equals(r.action()));
            TestKit.assertTrue(renamed, "重命名与处置动作变更应生效");

            // 删除
            TestKit.assertTrue(repo.remove("卖答案"), "删除应命中");
            TestKit.assertFalse(repo.remove("卖答案"), "重复删除应返回 false");

            // 持久化：重新加载应得到同样的词条
            FileRuleRepository reloaded = new FileRuleRepository(file);
            TestKit.assertEquals(repo.list().size(), reloaded.list().size(), "词条应落盘并可重新加载");
            TestKit.assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("过期词条"),
                    "词条文件应写入新词条");

            // 与强规则库合并：block / review / 白名单优先
            repo.save(new RuleRepository.SensitiveRule("", "校园贷", "金融风险", "block", "high", true));
            QaRuleLibrary library = new QaRuleLibrary(Paths.get("config/qa-rules.txt"));
            library.setBannedWords(repo);
            TestKit.assertEquals(4, library.bannedWordCount(), "强规则库应接入违禁词库");
            TestKit.assertEquals(AuditStatus.REJECT, library.audit("谁能代刷课").orElseThrow().status(),
                    "违禁词 block 应拦截");
            TestKit.assertEquals(AuditStatus.REVIEW, library.audit("有人倒卖过期词条").orElseThrow().status(),
                    "违禁词 review 应转人工");
            TestKit.assertTrue(library.audit("校园贷政策咨询").isEmpty(), "白名单应优先于违禁词");

            // 运营管理服务读写同一条链路
            OpsManageService manage = new OpsManageService();
            manage.setRuleRepository(repo);
            TestKit.assertEquals(4, manage.listRules().size(), "运营管理应能读取词条列表");
            TestKit.assertEquals(List.of("校园贷"), manage.matchWords("校园贷政策咨询"), "命中预览应返回命中词条");
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            throw new IllegalStateException("违禁词库用例执行失败", ex);
        }
    }

    /** TC-FAQ：FAQ 问答对的落盘、增删改、生效时间、停用下架与强规则命中合并。 */
    private void faqLibrary() {
        try {
            Path faqFile = Files.createTempFile("faq-library", ".txt");
            Path docFile = Files.createTempFile("knowledge-docs", ".txt");
            Files.deleteIfExists(faqFile);
            Files.deleteIfExists(docFile);
            FileKnowledgeRepository repo = new FileKnowledgeRepository(faqFile, docFile);
            TestKit.assertEquals(0, repo.listFaqs().size(), "文件缺失时应返回空 FAQ 列表");

            FaqEntry saved = repo.saveFaq(new FaqEntry("", "校园网账号怎么重置;网费怎么交",
                    "登录自助服务大厅重置密码，网费在「校园卡」→「网费充值」缴纳。", "后勤", "", true));
            TestKit.assertTrue(saved.faqId().startsWith("faq-"), "新增应回填问答对主键");
            TestKit.assertEquals(1, repo.listFaqs().size(), "新增后 FAQ 应为 1 条");
            TestKit.assertThrows(IllegalArgumentException.class,
                    () -> repo.saveFaq(new FaqEntry("", "网费怎么交", "重复答案", "后勤", "", true)),
                    "重复问法应被拒绝");
            TestKit.assertThrows(IllegalArgumentException.class,
                    () -> repo.saveFaq(new FaqEntry("", "  ", "答案", "教务", "", true)),
                    "空问法应被拒绝");

            // 多行答案与竖线：转义后应原样读回
            FaqEntry multi = repo.saveFaq(new FaqEntry("", "南湖校区快递点在哪",
                    "第一条：桃苑快递点\n第二条 | 梅苑快递点", "后勤", "", true));
            FileKnowledgeRepository reloaded = new FileKnowledgeRepository(faqFile, docFile);
            TestKit.assertTrue(reloaded.listFaqs().stream()
                            .anyMatch(e -> e.answer().contains("第一条：桃苑快递点\n第二条 | 梅苑快递点")),
                    "多行答案与竖线应原样落盘");

            // 生效时间：未来生效的条目不参与命中
            repo.saveFaq(new FaqEntry("", "下学期开学时间", "9 月 1 日", "教务",
                    LocalDate.now().plusDays(3).toString(), true));
            QaRuleLibrary library = new QaRuleLibrary(Paths.get("config/qa-rules.txt"));
            library.setFaqLibrary(repo);
            TestKit.assertTrue(library.matchFaq("网费怎么交").isPresent(), "管理端 FAQ 应参与强命中");
            TestKit.assertEquals("登录自助服务大厅重置密码，网费在「校园卡」→「网费充值」缴纳。",
                    library.matchFaq("校园网账号怎么重置？").orElseThrow().answer(), "别名问法应命中同一条 FAQ");
            TestKit.assertEquals(3, library.managedFaqCount(), "强规则库应接入全部管理端 FAQ");
            TestKit.assertTrue(library.matchFaq("下学期开学时间").isEmpty(), "未到生效时间不应命中");

            // 停用即下架
            repo.saveFaq(new FaqEntry(multi.faqId(), multi.question(), multi.answer(), "后勤", "", false));
            TestKit.assertTrue(library.matchFaq("南湖校区快递点在哪").isEmpty(), "停用后不应命中");

            // 删除
            TestKit.assertTrue(repo.removeFaq(saved.faqId()), "删除 FAQ 应命中");
            TestKit.assertFalse(repo.removeFaq(saved.faqId()), "重复删除应返回 false");
            TestKit.assertTrue(library.matchFaq("网费怎么交").isEmpty(), "删除后不应命中");
            Files.deleteIfExists(faqFile);
            Files.deleteIfExists(docFile);
        } catch (IOException ex) {
            throw new IllegalStateException("FAQ 库用例执行失败", ex);
        }
    }

    /** TC-DOC-INDEX：文档登记 → 切片入库 → 停用 / 下架后不再命中。 */
    private void knowledgeDocIndex() {
        var chunks = new InMemoryRepositories.InMemoryChunkRepository();
        var vectorIndex = new VectorIndex("campus_wall_chunks", 1);
        var repo = new InMemoryRepositories.InMemoryKnowledgeRepository();
        KnowledgeManageService service = new KnowledgeManageService();
        service.setRepository(repo);
        service.setChunkRepository(chunks);
        service.setChunkIndex(vectorIndex);

        KnowledgeEntry saved = service.saveDoc(new KnowledgeEntry("", "2026 春季校历", "教务", "file",
                "校历.pdf", "https://www.cumt.edu.cn/xxgk/xxjj.htm",
                "春季学期开学时间 2 月 24 日，期末考试周 6 月 22 日至 7 月 3 日。", "", true));
        TestKit.assertFalse(chunks.findAll().isEmpty(), "保存文档后应生成检索切片");
        TestKit.assertFalse(vectorIndex.searchByText("期末考试周", 3).isEmpty(), "文档正文应可被检索命中");
        TestKit.assertEquals("https://www.cumt.edu.cn/xxgk/xxjj.htm", chunks.findAll().get(0).getSourceUrl(),
                "文档来源链接应带入切片用于出处标注");

        // 停用（下架）：切片清空，检索不再命中
        service.saveDoc(new KnowledgeEntry(saved.docId(), saved.title(), saved.category(), saved.sourceType(),
                saved.fileName(), saved.sourceUrl(), saved.content(), "", false));
        TestKit.assertEquals(0, chunks.findAll().size(), "停用后管理端切片应清空");
        TestKit.assertTrue(vectorIndex.searchByText("期末考试周", 3).isEmpty(), "停用后不应再命中");

        // 删除
        TestKit.assertTrue(service.removeDoc(saved.docId()), "删除文档应命中");
        TestKit.assertFalse(service.removeDoc(saved.docId()), "重复删除应返回 false");
        TestKit.assertTrue(service.listDocs().isEmpty(), "删除后文档列表应为空");
    }

    /** TC-QACONFIG：问答配置落盘 + 拒答话术 / 模型开关 / 检索策略在问答链路生效。 */
    private void qaConfigAndStrategy() {
        try {
            Path file = Files.createTempFile("qa-config", ".txt");
            FileQaConfigRepository repo = new FileQaConfigRepository(file);
            QaConfig defaults = repo.load();
            TestKit.assertTrue(defaults.modelEnabled(), "默认应开启模型");
            TestKit.assertEquals(QaConfig.STRATEGY_FAQ_FIRST, defaults.retrievalStrategy(),
                    "默认检索策略应为 faq-first");

            QaConfig saved = repo.save(new QaConfig("暂未收录，请联系学生事务大厅。", "", "", false, 3, "faq-only", false));
            TestKit.assertEquals("暂未收录，请联系学生事务大厅。", saved.refusalText(), "自定义拒答话术应保存");
            TestKit.assertTrue(saved.rejectText().contains("违规"), "空拦截话术应回退默认值");
            TestKit.assertEquals(3, saved.maxContext(), "最大上下文应落盘");
            TestKit.assertEquals("faq-only", saved.retrievalStrategy(), "检索策略应落盘");
            TestKit.assertEquals(saved, new FileQaConfigRepository(file).load(), "配置应可重新加载一致");

            // 问答链路：faq-only 未命中 → 自定义拒答话术；命中 → 直出标准答案
            var sessions = new InMemoryRepositories.InMemorySessionRepository();
            var messages = new InMemoryRepositories.InMemoryMessageRepository();
            var feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
            var chunks = new InMemoryRepositories.InMemoryChunkRepository();
            var vectorIndex = new VectorIndex("campus_wall_chunks", 1);
            QaService qaService = buildQaService(sessions, messages, feedbacks, chunks, vectorIndex);
            List<Chunk> seed = KnowledgeBaseSeeder.seed();
            chunks.saveAll(seed);
            vectorIndex.upsert(seed);

            var configRepo = new InMemoryRepositories.InMemoryQaConfigRepository();
            configRepo.save(new QaConfig("暂未收录，请联系学生事务大厅。", "", "", true, 10, "faq-only", false));
            qaService.setQaConfigRepository(configRepo);

            var knowledgeRepo = new InMemoryRepositories.InMemoryKnowledgeRepository();
            knowledgeRepo.saveFaq(new FaqEntry("", "校车几点发车", "每天早上 7:30 从南湖校区北门发车。",
                    "后勤", "", true));
            QaRuleLibrary rules = new QaRuleLibrary(Paths.get("不存在的强规则.txt"));
            rules.setFaqLibrary(knowledgeRepo);
            qaService.setRuleLibrary(rules);

            AnswerResp miss = qaService.ask(new QuestionReq("s-cfg", "u-cfg", "火星有没有外星人", null, null, Map.of()));
            TestKit.assertEquals("暂未收录，请联系学生事务大厅。", miss.answerText(),
                    "faq-only 未命中应返回自定义拒答话术");
            TestKit.assertTrue(Boolean.TRUE.equals(miss.isFallback()), "拒答应标记为兜底");

            AnswerResp hit = qaService.ask(new QuestionReq("s-cfg-2", "u-cfg", "校车几点发车", null, null, Map.of()));
            TestKit.assertEquals("每天早上 7:30 从南湖校区北门发车。", hit.answerText(),
                    "faq-only 命中 FAQ 应直出标准答案");
            TestKit.assertFalse(Boolean.TRUE.equals(hit.isFallback()), "FAQ 直出不应为兜底");

            // 关闭模型：命中知识库时直接返回原文摘要，仍带出处
            configRepo.save(new QaConfig("", "", "", false, 5, "faq-first", false));
            AnswerResp summary = qaService.ask(new QuestionReq("s-cfg-3", "u-cfg", "图书馆开放时间", null, null, Map.of()));
            TestKit.assertTrue(summary.answerText().contains("模型生成已关闭"), "关闭模型后应返回知识库原文摘要");
            TestKit.assertFalse(summary.citationList().isEmpty(), "摘要回答仍应带知识出处");
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            throw new IllegalStateException("问答配置用例执行失败", ex);
        }
    }

    private void jsonWriter() {        AnswerResp resp = new AnswerResp(
                "msg-1", IntentType.FACT, "回答内容",
                List.of(new CitationDto("d1", "p1", "url", "title", "snippet", 0.8f)),
                AuditStatus.PASS, 100, false, List.of("校车几点发车？"), "RAG", null
        );
        String json = JsonWriter.write(resp);
        TestKit.assertTrue(json.contains("\"msgId\":\"msg-1\""), "JSON 应包含 msgId");
        TestKit.assertTrue(json.contains("回答内容"), "JSON 应包含回答文本");
        TestKit.assertTrue(json.contains("\"isFallback\":false"), "JSON 应正确序列化布尔值");
        TestKit.assertTrue(json.contains("\"followUps\":[\"校车几点发车？\"]"), "JSON 应序列化推荐追问");
        TestKit.assertTrue(json.contains("\"answerType\":\"RAG\""), "JSON 应序列化回答类型");

        // 字符串字段提取
        String parsed = JsonWriter.getString(json, "answerText", "default");
        TestKit.assertEquals("回答内容", parsed, "getString 应提取字段值");
        TestKit.assertEquals("default", JsonWriter.getString(json, "notExist", "default"),
                "不存在字段应返回默认值");

        // 整数字段提取
        String intJson = "{\"rating\":5,\"name\":\"test\"}";
        TestKit.assertEquals(Integer.valueOf(5), JsonWriter.getInt(intJson, "rating", 0),
                "getInt 应提取整数值");

        // 列表与 Map 序列化
        String listJson = JsonWriter.write(List.of("a", "b"));
        TestKit.assertTrue(listJson.contains("\"a\"") && listJson.contains("\"b\""), "列表应正确序列化");

        String mapJson = JsonWriter.write(Map.of("k", "v"));
        TestKit.assertTrue(mapJson.contains("\"k\":\"v\""), "Map 应正确序列化");
    }

    private void endToEndPipeline() {
        var sessions = new InMemoryRepositories.InMemorySessionRepository();
        var messages = new InMemoryRepositories.InMemoryMessageRepository();
        var feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        var chunks = new InMemoryRepositories.InMemoryChunkRepository();
        var vectorIndex = new VectorIndex("campus_wall_chunks", 1);

        QaService qaService = buildQaService(sessions, messages, feedbacks, chunks, vectorIndex);

        // 播种知识库
        List<Chunk> seed = KnowledgeBaseSeeder.seed();
        chunks.saveAll(seed);
        vectorIndex.upsert(seed);

        // 成功路径
        AnswerResp resp = qaService.ask(new QuestionReq("s-e2e", "u-e2e", "图书馆开放时间", null, null, Map.of()));
        TestKit.assertFalse(Boolean.TRUE.equals(resp.isFallback()), "有匹配知识时不应兜底");
        TestKit.assertNotNull(resp.answerText(), "回答文本不应为空");
        TestKit.assertFalse(resp.citationList().isEmpty(), "FACT 意图应返回引用");

        // 兜底路径
        AnswerResp fallback = qaService.ask(new QuestionReq("s-e2e", "u-e2e", "火星有没有外星人", null, null, Map.of()));
        TestKit.assertTrue(Boolean.TRUE.equals(fallback.isFallback()), "无匹配知识时应兜底");

        // 敏感词拒绝
        AnswerResp blocked = qaService.ask(new QuestionReq("s-e2e", "u-e2e", "赌博网站推荐", null, null, Map.of()));
        TestKit.assertEquals(AuditStatus.REJECT, blocked.auditStatus(), "敏感问题应被审核拒绝");
    }

    /** TC-DEMO-SEED：演示数据注入后各板块有内容，且重复注入不产生重复记录。 */
    private void demoDataSeed() {
        var messages = new InMemoryRepositories.InMemoryMessageRepository();
        var logs = new InMemoryRepositories.InMemoryOperationLogRepository();
        var reviews = new InMemoryRepositories.InMemoryReviewRepository();

        int seeded = DemoDataSeeder.seed(messages, logs, reviews);
        TestKit.assertEquals(12, seeded, "演示数据应注入 12 条已回答消息");

        OpsManageService manage = new OpsManageService();
        manage.setMessageRepository(messages);
        Map<String, Object> stats = manage.statistics();
        TestKit.assertEquals(12, stats.get("askCount"), "统计板块应有提问量数据");
        TestKit.assertEquals(0.1667, stats.get("fallbackRate"), "兜底率应为 2/12");
        TestKit.assertEquals(0.0833, stats.get("blockRate"), "拦截率应为 1/12");
        TestKit.assertEquals(909, stats.get("avgLatencyMs"), "平均时延应为 909ms");

        List<?> hot = (List<?>) stats.get("hotRanking");
        TestKit.assertEquals(8, hot.size(), "热榜应有 8 个不同问题");
        Map<?, ?> first = (Map<?, ?>) hot.get(0);
        TestKit.assertEquals("图书馆几点开门？", first.get("question"), "热榜首位应为最高频问题");
        TestKit.assertEquals(6, first.get("count"), "热榜首位提问次数应为 6");

        TestKit.assertEquals(18, logs.count("", ""), "日志板块应有 12 条问答 + 6 条管理操作");
        TestKit.assertEquals(12, logs.count("QA", ""), "问答留痕应为 12 条");
        TestKit.assertEquals(6, logs.count("ADMIN", ""), "管理操作留痕应为 6 条");

        TestKit.assertEquals(3, reviews.count("", ""), "复核队列应有 3 条演示记录");
        TestKit.assertEquals(1, reviews.count("PENDING", ""), "应保留 1 条待复核");
        TestKit.assertEquals(1, reviews.count("WRONG", ""), "应保留 1 条待修正");
        TestKit.assertEquals(1, reviews.count("FIXED", ""), "应保留 1 条已修正");

        int again = DemoDataSeeder.seed(messages, logs, reviews);
        TestKit.assertEquals(0, again, "已有数据时应跳过问答注入");
        TestKit.assertEquals(18, logs.count("", ""), "重复注入不应追加日志");
        TestKit.assertEquals(3, reviews.count("", ""), "重复注入不应追加复核记录");
    }

    private void httpServer() {
        try {
            doHttpServer();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** TC-SSE：流式问答接口按 SSE 协议返回 token 与 done 事件帧。 */
    private void streamSse() {
        var sessions = new InMemoryRepositories.InMemorySessionRepository();
        var messages = new InMemoryRepositories.InMemoryMessageRepository();
        var feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        var chunks = new InMemoryRepositories.InMemoryChunkRepository();
        var vectorIndex = new VectorIndex("campus_wall_chunks", 1);
        QaService qaService = buildQaService(sessions, messages, feedbacks, chunks, vectorIndex);
        List<Chunk> seed = KnowledgeBaseSeeder.seed();
        chunks.saveAll(seed);
        vectorIndex.upsert(seed);

        FeedbackService feedbackService = new FeedbackService();
        feedbackService.setFeedbackRepository(feedbacks);
        OpsService opsService = new OpsService();
        OpsManageService manage = new OpsManageService();
        manage.setFeedbackRepository(feedbacks);
        manage.setMessageRepository(messages);
        opsService.setOpsManageService(manage);

        QaHttpServer server = new QaHttpServer(new QaController(qaService),
                new FeedbackController(feedbackService), new OpsController(opsService), 18083, "test-admin");
        try {
            server.start();
            String url = "http://localhost:18083/api/qa/stream?sessionId=s-sse&userId=u-sse&questionText="
                    + URLEncoder.encode("图书馆开放时间", StandardCharsets.UTF_8);
            HttpURLConnection conn = (HttpURLConnection) new URI(url).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "text/event-stream");
            TestKit.assertEquals(200, conn.getResponseCode(), "流式接口应返回 200");
            String contentType = conn.getContentType() == null ? "" : conn.getContentType();
            TestKit.assertTrue(contentType.contains("text/event-stream"), "流式接口 Content-Type 应为 event-stream");
            String body = new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(body.contains("event: token"), "流式回答应推送 token 帧");
            TestKit.assertTrue(body.contains("event: done"), "流式回答应推送 done 帧");
            TestKit.assertTrue(body.contains("图书馆"), "流式回答应包含知识库内容");
            conn.disconnect();
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            server.stop();
        }
    }

    private void doHttpServer() throws Exception {
        var sessions = new InMemoryRepositories.InMemorySessionRepository();
        var messages = new InMemoryRepositories.InMemoryMessageRepository();
        var feedbacks = new InMemoryRepositories.InMemoryFeedbackRepository();
        var chunks = new InMemoryRepositories.InMemoryChunkRepository();
        var vectorIndex = new VectorIndex("campus_wall_chunks", 1);

        QaService qaService = buildQaService(sessions, messages, feedbacks, chunks, vectorIndex);
        List<Chunk> seed = KnowledgeBaseSeeder.seed();
        chunks.saveAll(seed);
        vectorIndex.upsert(seed);

        FeedbackService feedbackService = new FeedbackService();
        feedbackService.setFeedbackRepository(feedbacks);
        OpsService opsService = new OpsService();
        OpsManageService manage = new OpsManageService();
        manage.setFeedbackRepository(feedbacks);
        manage.setMessageRepository(messages);
        manage.setRuleRepository(new InMemoryRepositories.InMemoryRuleRepository());
        var operationLogs = new InMemoryRepositories.InMemoryOperationLogRepository();
        manage.setOperationLogRepository(operationLogs);
        qaService.setOperationLogRepository(operationLogs);
        var reviewQueue = new InMemoryRepositories.InMemoryReviewRepository();
        manage.setReviewRepository(reviewQueue);
        qaService.setReviewRepository(reviewQueue);
        opsService.setOpsManageService(manage);
        opsService.setIndexService(new KnowledgeIndexService());

        // 知识库管理 + 问答配置（内存实现，便于接口级验证）
        var knowledgeRepo = new InMemoryRepositories.InMemoryKnowledgeRepository();
        knowledgeRepo.saveDoc(new KnowledgeEntry("doc-seed", "浴室热水供应通知", "后勤", "manual", null, null,
                "南湖校区浴室热水供应时间 6:00-23:00。", "", true));
        KnowledgeManageService knowledgeService = new KnowledgeManageService();
        knowledgeService.setRepository(knowledgeRepo);
        knowledgeService.setChunkRepository(chunks);
        knowledgeService.setChunkIndex(vectorIndex);
        knowledgeService.rebuildIndex();
        var configRepo = new InMemoryRepositories.InMemoryQaConfigRepository();
        QaConfigService qaConfigService = new QaConfigService();
        qaConfigService.setRepository(configRepo);
        opsService.setKnowledgeManageService(knowledgeService);
        opsService.setQaConfigService(qaConfigService);
        qaService.setQaConfigRepository(configRepo);

        QaController qaController = new QaController(qaService);
        FeedbackController fbController = new FeedbackController(feedbackService);
        OpsController opsController = new OpsController(opsService);

        QaHttpServer server = new QaHttpServer(qaController, fbController, opsController, 18080, "test-admin");
        server.start();
        try {
            // POST /api/qa/ask
            HttpURLConnection conn = (HttpURLConnection) new URI("http://localhost:18080/api/qa/ask").toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setDoOutput(true);
            String body = "{\"sessionId\":\"s-http\",\"userId\":\"u-http\",\"questionText\":\"图书馆开放时间\"}";
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, conn.getResponseCode(), "ASK 接口应返回 200");
            String respJson = new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(respJson.contains("图书馆"), "回答应包含图书馆信息");
            conn.disconnect();

            // GET /api/health
            HttpURLConnection health = (HttpURLConnection) new URI("http://localhost:18080/api/health").toURL().openConnection();
            health.setRequestMethod("GET");
            TestKit.assertEquals(200, health.getResponseCode(), "健康检查应返回 200");
            health.disconnect();

            // GET /api/qa/hot：应来自真实提问聚合
            HttpURLConnection hot = (HttpURLConnection) new URI("http://localhost:18080/api/qa/hot").toURL().openConnection();
            hot.setRequestMethod("GET");
            TestKit.assertEquals(200, hot.getResponseCode(), "热门问题应返回 200");
            String hotJson = new String(hot.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(hotJson.contains("图书馆开放时间"), "热门问题应聚合刚才的真实提问");
            hot.disconnect();

            // GET /api/qa/hot/ranking：热榜带排名与提问次数
            HttpURLConnection rankingConn = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/qa/hot/ranking").toURL().openConnection();
            rankingConn.setRequestMethod("GET");
            TestKit.assertEquals(200, rankingConn.getResponseCode(), "热榜接口应返回 200");
            String rankingJson = new String(rankingConn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(rankingJson.contains("\"rank\":1"), "热榜应返回排名");
            TestKit.assertTrue(rankingJson.contains("\"count\":1"), "热榜应返回累计提问次数");
            TestKit.assertTrue(rankingJson.contains("图书馆开放时间"), "热榜应包含真实提问");
            rankingConn.disconnect();

            // 管理端缺少密钥 → 401
            HttpURLConnection unauthorized = (HttpURLConnection) new URI("http://localhost:18080/api/admin/statistics").toURL().openConnection();
            unauthorized.setRequestMethod("GET");
            TestKit.assertEquals(401, unauthorized.getResponseCode(), "管理端缺少密钥应返回 401");
            unauthorized.disconnect();

            // 管理端带正确密钥 → 200
            HttpURLConnection statistics = (HttpURLConnection) new URI("http://localhost:18080/api/admin/statistics").toURL().openConnection();
            statistics.setRequestMethod("GET");
            statistics.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, statistics.getResponseCode(), "管理端带正确密钥应返回 200");
            String statsJson = new String(statistics.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(statsJson.contains("\"hotRanking\""), "运营统计应返回热榜排行");
            TestKit.assertTrue(statsJson.contains("\"askCount\":1"), "运营统计应聚合真实提问量");
            statistics.disconnect();

            // 日志记录：缺少密钥 → 401，分页越界 → 400
            HttpURLConnection logsDenied = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/logs").toURL().openConnection();
            logsDenied.setRequestMethod("GET");
            TestKit.assertEquals(401, logsDenied.getResponseCode(), "日志接口缺少密钥应返回 401");
            logsDenied.disconnect();

            HttpURLConnection logsBadPage = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/logs?page=0&size=10").toURL().openConnection();
            logsBadPage.setRequestMethod("GET");
            logsBadPage.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(400, logsBadPage.getResponseCode(), "日志分页参数越界应返回 400");
            logsBadPage.disconnect();

            // 未解决问答缺少 feedbackId → 400
            HttpURLConnection missingId = (HttpURLConnection) new URI("http://localhost:18080/api/admin/unsolved").toURL().openConnection();
            missingId.setRequestMethod("POST");
            missingId.setRequestProperty("X-Admin-Key", "test-admin");
            missingId.setDoOutput(true);
            missingId.getOutputStream().close();
            TestKit.assertEquals(400, missingId.getResponseCode(), "缺少 feedbackId 应返回 400");
            missingId.disconnect();

            // 分页参数越界 → 400
            HttpURLConnection badPage = (HttpURLConnection) new URI("http://localhost:18080/api/admin/unsolved?page=0&size=20").toURL().openConnection();
            badPage.setRequestMethod("GET");
            badPage.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(400, badPage.getResponseCode(), "page < 1 应返回 400");
            badPage.disconnect();

            // 不存在的记录 → 404
            HttpURLConnection absent = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/unsolved?feedbackId=none&status=RESOLVED").toURL().openConnection();
            absent.setRequestMethod("POST");
            absent.setRequestProperty("X-Admin-Key", "test-admin");
            absent.setDoOutput(true);
            absent.getOutputStream().close();
            TestKit.assertEquals(404, absent.getResponseCode(), "不存在的记录应返回 404");
            absent.disconnect();

            // GET / 根路径应返回内置控制台 HTML
            HttpURLConnection root = (HttpURLConnection) new URI("http://localhost:18080/").toURL().openConnection();
            root.setRequestMethod("GET");
            TestKit.assertEquals(200, root.getResponseCode(), "根路径应返回 200");
            String html = new String(root.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(html.contains("校园墙 AI 智能问答"), "根路径应返回问答控制台页面");
            TestKit.assertTrue(html.contains("api/qa/hot/ranking"), "控制台应拉取实时热榜");
            TestKit.assertTrue(html.contains("校园热门提问"), "控制台应展示热榜标题");
            TestKit.assertTrue((root.getContentType() == null ? "" : root.getContentType()).contains("text/html"),
                    "根路径 Content-Type 应为 text/html");
            root.disconnect();

            // ---- 违禁词管理：可视化维护链路 ----
            Path ruleFile = Files.createTempFile("banned-http", ".txt");
            ruleFile.toFile().deleteOnExit();
            Files.writeString(ruleFile, "刷单返利|广告营销|block|high|true\n", StandardCharsets.UTF_8);
            FileRuleRepository ruleRepo = new FileRuleRepository(ruleFile);
            QaRuleLibrary httpRules = new QaRuleLibrary(Paths.get("config/qa-rules.txt"));
            httpRules.setBannedWords(ruleRepo);
            AuditAdapter httpAudit = new AuditAdapter();
            httpAudit.setRuleLibrary(httpRules);
            qaService.setAuditClient(httpAudit);
            qaService.setRuleLibrary(httpRules);
            manage.setRuleRepository(ruleRepo);

            // 缺少密钥 → 401
            HttpURLConnection rulesDenied = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules").toURL().openConnection();
            rulesDenied.setRequestMethod("GET");
            TestKit.assertEquals(401, rulesDenied.getResponseCode(), "违禁词接口缺少密钥应返回 401");
            rulesDenied.disconnect();

            // 列表：应包含文件中的词条
            HttpURLConnection rulesList = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules").toURL().openConnection();
            rulesList.setRequestMethod("GET");
            rulesList.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, rulesList.getResponseCode(), "违禁词列表应返回 200");
            String rulesJson = new String(rulesList.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(rulesJson.contains("刷单返利"), "词条列表应包含文件中的词条");
            rulesList.disconnect();

            // 词条内容为空 → 400
            HttpURLConnection rulesBad = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules").toURL().openConnection();
            rulesBad.setRequestMethod("POST");
            rulesBad.setRequestProperty("X-Admin-Key", "test-admin");
            rulesBad.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            rulesBad.setDoOutput(true);
            try (OutputStream os = rulesBad.getOutputStream()) {
                os.write("{\"word\":\"  \"}".getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(400, rulesBad.getResponseCode(), "空词条应返回 400");
            rulesBad.disconnect();

            // 新增词条 → 200
            HttpURLConnection rulesAdd = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules").toURL().openConnection();
            rulesAdd.setRequestMethod("POST");
            rulesAdd.setRequestProperty("X-Admin-Key", "test-admin");
            rulesAdd.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            rulesAdd.setDoOutput(true);
            String addBody = "{\"word\":\"代抢课\",\"category\":\"学术诚信\",\"action\":\"block\","
                    + "\"severity\":\"high\",\"enabled\":true}";
            try (OutputStream os = rulesAdd.getOutputStream()) {
                os.write(addBody.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, rulesAdd.getResponseCode(), "新增词条应返回 200");
            rulesAdd.disconnect();

            // 日志记录：问答留痕与管理操作留痕均应可查
            HttpURLConnection logsList = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/logs?page=1&size=20").toURL().openConnection();
            logsList.setRequestMethod("GET");
            logsList.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, logsList.getResponseCode(), "日志列表应返回 200");
            String logsJson = new String(logsList.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(logsJson.contains("\"category\":\"QA\""), "日志应包含问答留痕");
            TestKit.assertTrue(logsJson.contains("\"category\":\"ADMIN\""), "日志应包含管理操作留痕");
            TestKit.assertTrue(logsJson.contains("图书馆开放时间"), "日志应记录真实提问内容");
            TestKit.assertTrue(logsJson.contains("代抢课"), "日志应记录后台新增词条操作");
            TestKit.assertTrue(logsJson.contains("\"total\":"), "日志应返回总数供分页");
            logsList.disconnect();

            HttpURLConnection logsFilter = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/logs?category=ADMIN&keyword="
                            + URLEncoder.encode("代抢课", StandardCharsets.UTF_8)).toURL().openConnection();
            logsFilter.setRequestMethod("GET");
            logsFilter.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, logsFilter.getResponseCode(), "日志过滤应返回 200");
            String filterJson = new String(logsFilter.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(filterJson.contains("\"total\":1"), "按类型与关键词过滤应命中 1 条");
            TestKit.assertFalse(filterJson.contains("\"category\":\"QA\""), "类型过滤应排除问答日志");
            logsFilter.disconnect();

            // ---- 内容审核：复核队列与修正入库 ----
            reviewQueue.enqueue(ReviewItem.pending("msg-http-review", "助学金什么时候发", "旧回答", "REVIEW"));

            HttpURLConnection reviewDenied = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/review").toURL().openConnection();
            reviewDenied.setRequestMethod("GET");
            TestKit.assertEquals(401, reviewDenied.getResponseCode(), "复核队列缺少密钥应返回 401");
            reviewDenied.disconnect();

            HttpURLConnection reviewList = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/review?page=1&size=10").toURL().openConnection();
            reviewList.setRequestMethod("GET");
            reviewList.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, reviewList.getResponseCode(), "复核队列应返回 200");
            String reviewJson = new String(reviewList.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(reviewJson.contains("助学金什么时候发"), "复核队列应返回待复核提问");
            TestKit.assertTrue(reviewJson.contains("\"pending\":1"), "复核队列应统计待复核数量");
            reviewList.disconnect();

            HttpURLConnection reviewBad = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/review").toURL().openConnection();
            reviewBad.setRequestMethod("POST");
            reviewBad.setRequestProperty("X-Admin-Key", "test-admin");
            reviewBad.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            reviewBad.setDoOutput(true);
            try (OutputStream os = reviewBad.getOutputStream()) {
                os.write("{\"reviewId\":\"msg-http-review\",\"verdict\":\"FIXED\"}".getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(400, reviewBad.getResponseCode(), "修正入库缺少标准答案应返回 400");
            reviewBad.disconnect();

            HttpURLConnection reviewFix = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/review").toURL().openConnection();
            reviewFix.setRequestMethod("POST");
            reviewFix.setRequestProperty("X-Admin-Key", "test-admin");
            reviewFix.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            reviewFix.setDoOutput(true);
            String fixBody = "{\"reviewId\":\"msg-http-review\",\"verdict\":\"FIXED\","
                    + "\"answer\":\"每月 15 日随助学金发放。\",\"category\":\"奖助\"}";
            try (OutputStream os = reviewFix.getOutputStream()) {
                os.write(fixBody.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, reviewFix.getResponseCode(), "修正入库应返回 200");
            String fixJson = new String(reviewFix.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(fixJson.contains("\"status\":\"FIXED\""), "修正入库后状态应为 FIXED");
            reviewFix.disconnect();

            // 修正后的标准答案沉淀为 FAQ，问答可直接命中
            httpRules.setFaqLibrary(knowledgeRepo);
            AnswerResp fixedAnswer = qaService.ask(new QuestionReq("s-review-http", "u-review-http",
                    "助学金什么时候发", null, null, Map.of()));
            TestKit.assertEquals("每月 15 日随助学金发放。", fixedAnswer.answerText(),
                    "修正入库的标准答案应可被问答直接命中");

            HttpURLConnection reviewAbsent = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/review").toURL().openConnection();
            reviewAbsent.setRequestMethod("POST");
            reviewAbsent.setRequestProperty("X-Admin-Key", "test-admin");
            reviewAbsent.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            reviewAbsent.setDoOutput(true);
            try (OutputStream os = reviewAbsent.getOutputStream()) {
                os.write("{\"reviewId\":\"none\",\"verdict\":\"APPROVED\"}".getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(404, reviewAbsent.getResponseCode(), "不存在的复核记录应返回 404");
            reviewAbsent.disconnect();

            // 即时生效：新增词条后提问应被拦截
            AnswerResp banned = qaService.ask(new QuestionReq("s-rule", "u-rule", "谁能代抢课", null, null, Map.of()));
            TestKit.assertEquals(AuditStatus.REJECT, banned.auditStatus(), "新增词条应即时生效于问答链路");

            // 命中测试：应返回命中词与最高处置动作
            HttpURLConnection rulesProbe = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules/test").toURL().openConnection();
            rulesProbe.setRequestMethod("POST");
            rulesProbe.setRequestProperty("X-Admin-Key", "test-admin");
            rulesProbe.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            rulesProbe.setDoOutput(true);
            try (OutputStream os = rulesProbe.getOutputStream()) {
                os.write("{\"text\":\"有人代抢课\"}".getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, rulesProbe.getResponseCode(), "命中测试应返回 200");
            String probeJson = new String(rulesProbe.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(probeJson.contains("\"hit\":true"), "命中测试应返回命中结果");
            rulesProbe.disconnect();

            // 删除词条：首次 200，再次 404
            String encoded = URLEncoder.encode("代抢课", StandardCharsets.UTF_8);
            HttpURLConnection rulesDelete = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules?ruleId=" + encoded).toURL().openConnection();
            rulesDelete.setRequestMethod("DELETE");
            rulesDelete.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, rulesDelete.getResponseCode(), "删除词条应返回 200");
            rulesDelete.disconnect();

            HttpURLConnection rulesDeleteAgain = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/rules?ruleId=" + encoded).toURL().openConnection();
            rulesDeleteAgain.setRequestMethod("DELETE");
            rulesDeleteAgain.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(404, rulesDeleteAgain.getResponseCode(), "删除不存在的词条应返回 404");
            rulesDeleteAgain.disconnect();

            // 违禁词管理页面
            HttpURLConnection adminPage = (HttpURLConnection) new URI("http://localhost:18080/admin").toURL().openConnection();
            adminPage.setRequestMethod("GET");
            TestKit.assertEquals(200, adminPage.getResponseCode(), "管理页应返回 200");
            String adminHtml = new String(adminPage.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(adminHtml.contains("知识库管理"), "管理页应包含知识库管理菜单");
            TestKit.assertTrue(adminHtml.contains("问答配置"), "管理页应包含问答配置菜单");
            TestKit.assertTrue(adminHtml.contains("敏感词库"), "问答配置应内嵌敏感词库维护");
            TestKit.assertTrue(adminHtml.contains("日志记录"), "管理页应包含日志记录菜单");
            TestKit.assertTrue(adminHtml.contains("高频问题 Top 10"), "数据统计页应展示高频问题热榜");
            TestKit.assertTrue(adminHtml.contains("待人工复核"), "内容审核页应展示人工复核队列");
            TestKit.assertFalse(adminHtml.contains("下一批上线"), "管理后台不应残留占位页");
            TestKit.assertFalse(adminHtml.contains("导出"), "日志记录不得提供导出入口（保护学生隐私）");
            adminPage.disconnect();

            // ---- 知识库管理 / 问答配置：可视化维护链路 ----
            httpRules.setFaqLibrary(knowledgeRepo);

            HttpURLConnection faqDenied = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/faq").toURL().openConnection();
            faqDenied.setRequestMethod("GET");
            TestKit.assertEquals(401, faqDenied.getResponseCode(), "FAQ 接口缺少密钥应返回 401");
            faqDenied.disconnect();

            HttpURLConnection faqAdd = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/faq").toURL().openConnection();
            faqAdd.setRequestMethod("POST");
            faqAdd.setRequestProperty("X-Admin-Key", "test-admin");
            faqAdd.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            faqAdd.setDoOutput(true);
            String faqBody = "{\"question\":\"校园网怎么重置密码\",\"answer\":\"在自助服务大厅重置密码。\","
                    + "\"category\":\"后勤\",\"effectiveAt\":\"\",\"enabled\":true}";
            try (OutputStream os = faqAdd.getOutputStream()) {
                os.write(faqBody.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, faqAdd.getResponseCode(), "新增 FAQ 应返回 200");
            faqAdd.disconnect();

            // 即时生效：新增 FAQ 后提问直接命中标准答案
            AnswerResp faqAnswer = qaService.ask(new QuestionReq("s-faq", "u-faq", "校园网怎么重置密码",
                    null, null, Map.of()));
            TestKit.assertEquals("在自助服务大厅重置密码。", faqAnswer.answerText(), "新增 FAQ 应即时命中");

            HttpURLConnection faqList = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/faq").toURL().openConnection();
            faqList.setRequestMethod("GET");
            faqList.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, faqList.getResponseCode(), "FAQ 列表应返回 200");
            String faqListJson = new String(faqList.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(faqListJson.contains("校园网怎么重置密码"), "FAQ 列表应包含新增条目");
            TestKit.assertTrue(faqListJson.contains("\"status\":\"active\""), "FAQ 列表应返回生效状态");
            faqList.disconnect();

            HttpURLConnection docAdd = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/docs").toURL().openConnection();
            docAdd.setRequestMethod("POST");
            docAdd.setRequestProperty("X-Admin-Key", "test-admin");
            docAdd.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            docAdd.setDoOutput(true);
            String docBody = "{\"title\":\"临时停电通知\",\"category\":\"后勤\",\"sourceType\":\"manual\","
                    + "\"fileName\":\"停电.pdf\",\"content\":\"南湖校区 3 号楼 6 月 1 日停电检修。\","
                    + "\"effectiveAt\":\"\",\"enabled\":true}";
            try (OutputStream os = docAdd.getOutputStream()) {
                os.write(docBody.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, docAdd.getResponseCode(), "新增文档应返回 200");
            String docAddJson = new String(docAdd.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(docAddJson.contains("索引重建完成"), "保存文档应返回索引重建结果");
            docAdd.disconnect();

            HttpURLConnection docList = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/docs").toURL().openConnection();
            docList.setRequestMethod("GET");
            docList.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, docList.getResponseCode(), "文档列表应返回 200");
            String docListJson = new String(docList.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(docListJson.contains("临时停电通知"), "文档列表应包含新增文档");
            docList.disconnect();

            HttpURLConnection configGet = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/config").toURL().openConnection();
            configGet.setRequestMethod("GET");
            configGet.setRequestProperty("X-Admin-Key", "test-admin");
            TestKit.assertEquals(200, configGet.getResponseCode(), "问答配置读取应返回 200");
            String configJson = new String(configGet.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(configJson.contains("faq-first"), "配置应返回默认检索策略");
            configGet.disconnect();

            HttpURLConnection configPost = (HttpURLConnection) new URI(
                    "http://localhost:18080/api/admin/config").toURL().openConnection();
            configPost.setRequestMethod("POST");
            configPost.setRequestProperty("X-Admin-Key", "test-admin");
            configPost.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            configPost.setDoOutput(true);
            String configBody = "{\"refusalText\":\"系统维护中，请稍后再试。\",\"rejectText\":\"\",\"reviewText\":\"\","
                    + "\"modelEnabled\":false,\"maxContext\":8,\"retrievalStrategy\":\"faq-first\"}";
            try (OutputStream os = configPost.getOutputStream()) {
                os.write(configBody.getBytes(StandardCharsets.UTF_8));
            }
            TestKit.assertEquals(200, configPost.getResponseCode(), "保存配置应返回 200");
            String configPostJson = new String(configPost.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            TestKit.assertTrue(configPostJson.contains("系统维护中，请稍后再试。"), "配置应回显自定义拒答话术");
            TestKit.assertTrue(configPostJson.contains("\"modelEnabled\":false"), "配置应保存模型开关");
            configPost.disconnect();

            // GET 未注册路径应返回 404 JSON
            HttpURLConnection miss = (HttpURLConnection) new URI("http://localhost:18080/no-such-path").toURL().openConnection();
            miss.setRequestMethod("GET");
            TestKit.assertEquals(404, miss.getResponseCode(), "未注册路径应返回 404");
            miss.disconnect();
        } finally {
            server.stop();
        }
    }

    private QaService buildQaService(InMemoryRepositories.InMemorySessionRepository sessions,
                                     InMemoryRepositories.InMemoryMessageRepository messages,
                                     InMemoryRepositories.InMemoryFeedbackRepository feedbacks,
                                     InMemoryRepositories.InMemoryChunkRepository chunks,
                                     VectorIndex vectorIndex) {
        RetrievalService retrievalService = new RetrievalService();
        retrievalService.setVectorIndex(vectorIndex);
        retrievalService.setChunkRepository(chunks);

        QaService qaService = new QaService();
        qaService.setValidator(new RequestValidator(sessions));
        qaService.setSessionRepository(sessions);
        qaService.setMessageRepository(messages);
        qaService.setFeedbackRepository(feedbacks);
        qaService.setPreprocessor(new ProblemPreprocessor());
        qaService.setRetriever(new HybridRetrieverService(retrievalService));
        qaService.setPromptBuilder(new PromptAssembler("qa-citation-v1"));
        qaService.setLlmStream(new LlmStreamService(new ModelGateway()));
        qaService.setCitationService(new AuditCitationService());
        qaService.setAuditClient(new AuditAdapter());
        qaService.setResponseAssembler(new ResponseAssembler());
        qaService.setCache(new SemanticCache());
        return qaService;
    }

    public static void main(String[] args) throws Exception {
        List<TestKit.Result> results = new IntegrationTest().run();
        System.exit(TestKit.report(results, java.nio.file.Path.of("out/gate/integration-report.txt"), "IntegrationTest"));
    }
}
