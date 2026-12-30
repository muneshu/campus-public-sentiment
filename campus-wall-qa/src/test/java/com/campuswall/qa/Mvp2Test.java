package com.campuswall.qa;

import com.campuswall.qa.api.contract.DocParseException;
import com.campuswall.qa.api.controller.FeedbackController;
import com.campuswall.qa.api.controller.OpsController;
import com.campuswall.qa.api.controller.QaController;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.http.JsonWriter;
import com.campuswall.qa.api.http.QaHttpServer;
import com.campuswall.qa.application.OpsService;
import com.campuswall.qa.application.QaService;
import com.campuswall.qa.application.crawl.CrawlService;
import com.campuswall.qa.application.feedback.FeedbackService;
import com.campuswall.qa.application.knowledge.DocParseService;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.application.ops.OpsManageService;
import com.campuswall.qa.application.pipeline.ResponseAssembler;
import com.campuswall.qa.application.qa.ClarifyService;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.Clarify;
import com.campuswall.qa.domain.model.ClarifyOption;
import com.campuswall.qa.domain.model.CrawlSource;
import com.campuswall.qa.domain.model.CrawlState;
import com.campuswall.qa.domain.model.DocParseResult;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.infrastructure.doc.DocxTextExtractor;
import com.campuswall.qa.infrastructure.doc.PdfTextExtractor;
import com.campuswall.qa.infrastructure.persistence.FileCrawlSourceRepository;
import com.campuswall.qa.infrastructure.persistence.FileCrawlStateRepository;
import com.campuswall.qa.infrastructure.persistence.InMemoryRepositories;
import com.campuswall.qa.infrastructure.schedule.ScheduledCrawler;
import com.campuswall.qa.support.TestKit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 扩展能力用例（MVP-2）：文档解析（B3）、官网定时抓取（B4）、澄清追问（C2）与新增 HTTP 接口契约。
 * <p>全部用例零外部依赖，直接驱动真实实现，纳入 {@link AllTests} 统一执行。</p>
 */
public final class Mvp2Test {

    /** MVP-2 接口用例端口（与其它套件错开）。 */
    private static final int PORT = 18086;
    /** 目标站点主域，测试构造 URL 用。 */
    private static final String SITE = "https://www.cumt.edu.cn";

    public List<TestKit.Result> run() {
        TestKit kit = new TestKit();
        kit.add("TC-DOCX", "B3", this::docxExtract);
        kit.add("TC-DOC-PARSE", "B3", this::docParseRules);
        kit.add("TC-DOC-PDF", "B3", this::pdfDegrade);
        kit.add("TC-CRAWL-SOURCE", "B4", this::crawlSourceRules);
        kit.add("TC-CRAWL-RUN", "B4", this::crawlRun);
        kit.add("TC-CLARIFY", "C2", this::clarifyService);
        kit.add("TC-CLARIFY-RESP", "C2", this::clarifyResponse);
        kit.add("TC-MVP2-HTTP", "HTTP", this::httpMvp2);
        return kit.run();
    }

    // ---------------------------------------------------------------- B3 文档解析

    private void docxExtract() {
        DocxTextExtractor extractor = new DocxTextExtractor();
        TestKit.assertEquals("docx", extractor.extension(), "解析器扩展名应为 docx");
        String text = extractor.extract(docxBytes("图书馆开放时间说明", "第二段：8:00-22:00"));
        TestKit.assertTrue(text.contains("图书馆开放时间说明"), "应抽取第一段文本");
        TestKit.assertTrue(text.contains("第二段"), "应抽取第二段文本");
        TestKit.assertTrue(text.contains("\n"), "段落之间应保留换行");
        DocParseException broken = TestKit.assertThrows(DocParseException.class,
                () -> extractor.extract(new byte[]{1, 2, 3}), "损坏的 docx 应报解析异常");
        TestKit.assertTrue(broken.getMessage().contains("docx"), "异常信息应说明 docx 解析失败");
        TestKit.assertThrows(DocParseException.class,
                () -> extractor.extract(zipBytes("word/other.xml", "<x/>")), "缺少 document.xml 应报解析异常");
    }

    private void docParseRules() {
        DocParseService service = new DocParseService();
        service.setExtractors(List.of(new DocxTextExtractor()));
        DocParseResult result = service.parse("制度汇编.docx", docxBytes("正文第一段", "正文第二段"));
        TestKit.assertEquals("制度汇编.docx", result.fileName(), "结果应回传原始文件名");
        TestKit.assertEquals("docx", result.parser(), "应标注实际解析器");
        TestKit.assertTrue(result.charCount() > 0, "应统计正文字数");
        TestKit.assertTrue(result.text().contains("正文第一段"), "正文应包含文档内容");

        TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("  ", new byte[]{1}), "缺少文件名应校验失败");
        TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("a.docx", new byte[0]), "空文件应校验失败");
        IllegalArgumentException doc = TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("a.doc", new byte[]{1}), "doc 不支持自动解析");
        TestKit.assertTrue(doc.getMessage().contains(".docx"), "doc 应提示另存为 docx");
        TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("a.txt", new byte[]{1}), "文本文档不走解析接口");
        TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("a.docx", new byte[5 * 1024 * 1024 + 1]), "超过 5 MB 应拒绝");
        TestKit.assertThrows(IllegalArgumentException.class,
                () -> service.parse("a.pdf", new byte[]{1}), "未装配 pdf 解析器时应提示");
        TestKit.assertEquals("docx", DocParseService.extensionOf("A.DOCX"), "扩展名应统一小写");
        TestKit.assertEquals("", DocParseService.extensionOf("README"), "无扩展名应返回空串");
    }

    private void pdfDegrade() {
        TestKit.assertEquals("pdf", new PdfTextExtractor().extension(), "解析器扩展名应为 pdf");
        String previous = System.getProperty("qa.pdf.pdftotext");
        System.setProperty("qa.pdf.pdftotext", "qa-missing-pdftotext-binary");
        try {
            DocParseException ex = TestKit.assertThrows(DocParseException.class,
                    () -> new PdfTextExtractor().extract("%PDF-1.4 demo".getBytes(StandardCharsets.UTF_8)),
                    "缺少 pdftotext 时应抛出可读异常");
            TestKit.assertTrue(ex.getMessage().contains("pdftotext"), "异常应提示安装 pdftotext");
        } finally {
            if (previous == null) {
                System.clearProperty("qa.pdf.pdftotext");
            } else {
                System.setProperty("qa.pdf.pdftotext", previous);
            }
        }
    }

    // ---------------------------------------------------------------- B4 抓取来源

    private void crawlSourceRules() {
        try {
            Path dir = Files.createTempDirectory("qa-mvp2-source");
            Path sourceFile = dir.resolve("crawl-sources.txt");
            FileCrawlSourceRepository repository = new FileCrawlSourceRepository(sourceFile);
            CrawlService service = new CrawlService();
            service.setSourceRepository(repository);
            service.setStateRepository(new FileCrawlStateRepository(dir.resolve("crawl-state.txt")));

            CrawlSource saved = service.saveSource(new CrawlSource("", "学校简介",
                    SITE + "/xxgk/xxjj.htm", "其他", "", true));
            TestKit.assertTrue(saved.sourceId().startsWith("src-"), "来源标识应自动生成");
            TestKit.assertTrue(Files.exists(sourceFile), "保存后应落文件");
            TestKit.assertEquals(1, service.listSources().size(), "应保存一条来源");
            TestKit.assertEquals(1, new FileCrawlSourceRepository(sourceFile).list().size(), "来源应可重新加载");

            TestKit.assertThrows(IllegalArgumentException.class, () -> service.saveSource(
                    new CrawlSource("", "内网来源", "http://192.168.1.10/a", "其他", "", true)), "内网地址应拒绝");
            TestKit.assertThrows(IllegalArgumentException.class, () -> service.saveSource(
                    new CrawlSource("", "外部来源", "https://example.com/a", "其他", "", true)), "非校内域名应拒绝");
            TestKit.assertThrows(IllegalArgumentException.class, () -> service.saveSource(
                    new CrawlSource("", "FTP 来源", "ftp://www.cumt.edu.cn/a", "其他", "", true)), "协议应限制为 http/https");
            TestKit.assertThrows(IllegalArgumentException.class, () -> service.saveSource(
                    new CrawlSource("src-other", "重复来源", SITE + "/xxgk/xxjj.htm", "其他", "", true)),
                    "同一 URL 不允许重复登记");

            CrawlSource updated = service.saveSource(new CrawlSource(saved.sourceId(), "学校简介（改）",
                    SITE + "/xxgk/xxjj.htm", "其他", "学校简介", false));
            TestKit.assertEquals(saved.sourceId(), updated.sourceId(), "编辑应复用原标识");
            TestKit.assertEquals(1, service.listSources().size(), "编辑不应新增条目");
            TestKit.assertFalse(updated.enabled(), "应支持停用来源");
            CrawlService.assertAllowedUrl(SITE + "/x");
            TestKit.assertTrue(service.removeSource(saved.sourceId()), "删除应命中");
            TestKit.assertFalse(service.removeSource("absent"), "重复删除应返回 false");
        } catch (IOException ex) {
            throw new IllegalStateException("抓取来源用例执行失败", ex);
        }
    }

    private void crawlRun() {
        try {
            Path dir = Files.createTempDirectory("qa-mvp2-crawl");
            InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                    new InMemoryRepositories.InMemoryKnowledgeRepository();
            KnowledgeManageService knowledge = knowledgeService(knowledgeRepo);
            InMemoryRepositories.InMemoryOperationLogRepository logs =
                    new InMemoryRepositories.InMemoryOperationLogRepository();
            AtomicReference<String> page = new AtomicReference<>("中国矿业大学在校生 3.6 万余人，教职工 3000 余人。");
            CrawlService service = new CrawlService();
            service.setSourceRepository(new FileCrawlSourceRepository(dir.resolve("crawl-sources.txt")));
            service.setStateRepository(new FileCrawlStateRepository(dir.resolve("crawl-state.txt")));
            service.setKnowledgeManageService(knowledge);
            service.setOperationLogRepository(logs);
            service.setPageFetcher(url -> page.get());

            CrawlSource source = service.saveSource(new CrawlSource("", "学校简介",
                    SITE + "/xxgk/xxjj.htm", "其他", "", true));
            Map<String, Object> first = service.crawl(source.sourceId()).orElseThrow();
            TestKit.assertEquals("OK", first.get("status"), "首次抓取应更新知识");
            TestKit.assertEquals(Boolean.TRUE, first.get("changed"), "内容变化应标记 changed");
            TestKit.assertEquals(1, knowledge.listDocs().size(), "应生成一份抓取文档");
            KnowledgeEntry doc = knowledge.listDocs().get(0);
            TestKit.assertEquals(KnowledgeEntry.TYPE_FILE, doc.sourceType(), "抓取文档应标记为文件来源");
            TestKit.assertEquals(source.url(), doc.sourceUrl(), "抓取文档必须保留来源链接");
            TestKit.assertTrue(doc.content().contains("在校生"), "正文应写入页面内容");

            Map<String, Object> second = service.crawl(source.sourceId()).orElseThrow();
            TestKit.assertEquals("SKIP", second.get("status"), "内容未变应跳过更新");
            TestKit.assertEquals(1, knowledge.listDocs().size(), "跳过时不应新增文档");

            page.set("中国矿业大学在校生 3.8 万余人，教职工 3200 余人。");
            Map<String, Object> third = service.crawl(source.sourceId()).orElseThrow();
            TestKit.assertEquals("OK", third.get("status"), "内容变化应再次更新");
            TestKit.assertEquals(1, knowledge.listDocs().size(), "更新应复用同一文档");
            TestKit.assertTrue(knowledge.listDocs().get(0).content().contains("3.8"), "正文应更新为新内容");

            page.set("");
            for (int i = 0; i < CrawlState.ALERT_FAILURES; i++) {
                Map<String, Object> failed = service.crawl(source.sourceId()).orElseThrow();
                TestKit.assertEquals("FAIL", failed.get("status"), "空正文应判为抓取失败");
            }
            Map<String, Object> summary = service.sourceSummary();
            TestKit.assertEquals(1, summary.get("alert"), "连续失败 3 次应计入告警");
            TestKit.assertTrue(service.crawl("absent").isEmpty(), "不存在的来源应返回 empty");
            TestKit.assertFalse(logs.list(1, 50, "ADMIN", "CRAWL_RUN").isEmpty(), "抓取应写入 CRAWL_RUN 日志");

            long delay = ScheduledCrawler.initialDelayMillis(LocalTime.of(2, 0));
            TestKit.assertTrue(delay == 3600_000L, "02:00 启动应等待 1 小时到 03:00");
            long afterRun = ScheduledCrawler.initialDelayMillis(LocalTime.of(9, 0));
            TestKit.assertTrue(afterRun > 3600_000L && afterRun <= 24 * 3600_000L,
                    "03:00 之后启动应等到次日 03:00，不能立即抓取");
            ScheduledCrawler crawler = new ScheduledCrawler();
            crawler.setCrawlService(service);
            crawler.runOnce();
            crawler.start();
            crawler.stop();
        } catch (IOException ex) {
            throw new IllegalStateException("抓取用例执行失败", ex);
        }
    }

    // ---------------------------------------------------------------- C2 澄清追问

    private void clarifyService() {
        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        knowledgeRepo.saveFaq(new FaqEntry("f-1", "食堂几点开门", "6:30 开门", "后勤", "", true));
        knowledgeRepo.saveFaq(new FaqEntry("f-2", "图书馆几点开门", "8:00 开门", "图书馆", "", true));
        InMemoryRepositories.InMemoryMessageRepository messages = new InMemoryRepositories.InMemoryMessageRepository();
        messages.saveQuestion(new Question("h-1", "s-clarify", "校车几点发车？"));

        ClarifyService service = new ClarifyService();
        service.setKnowledgeRepository(knowledgeRepo);
        service.setMessageRepository(messages);

        List<Chunk> close = List.of(chunk("c1", 0.32f), chunk("c2", 0.30f));
        Clarify clarify = service.suggest("几点开门", close, false);
        TestKit.assertNotNull(clarify, "候选分差过小应触发澄清");
        TestKit.assertTrue(clarify.hasOptions(), "澄清应带候选");
        TestKit.assertTrue(clarify.options().size() <= 4, "候选最多 4 条");
        TestKit.assertTrue(clarify.allowFreeText(), "澄清应允许自由输入");
        TestKit.assertTrue(clarify.options().stream().anyMatch(o -> o.value().contains("开门")),
                "候选应包含相似 FAQ 问法");

        TestKit.assertTrue(service.suggest("图书馆几点开门", close, true) == null, "命中 FAQ 不澄清");
        TestKit.assertTrue(service.suggest("图书馆开放时间",
                List.of(chunk("c3", 0.90f), chunk("c4", 0.50f)), false) == null, "候选明确时不澄清");
        TestKit.assertTrue(service.suggest("食堂", List.of(), true) == null, "命中 FAQ 不澄清");

        Clarify shortOne = service.suggest("食堂", List.of(), false);
        TestKit.assertNotNull(shortOne, "过短问题应触发澄清");
        TestKit.assertTrue(shortOne.options().stream().anyMatch(o -> o.value().contains("食堂")),
                "短问题候选应包含相关 FAQ 问法");
        TestKit.assertEquals("你想问的是下面哪个问题？", shortOne.question(), "澄清应带引导语");
    }

    private void clarifyResponse() {
        ResponseAssembler assembler = new ResponseAssembler();
        Question question = new Question("q-c", "s-c", "食堂");
        question.normalize();
        Answer fallback = new Answer("m-c", "s-c", ClarifyService.GUIDANCE);
        fallback.setIsFallback(Boolean.TRUE);
        Clarify clarify = new Clarify("你想问的是下面哪个问题？",
                List.of(ClarifyOption.of("食堂几点开门")), true);
        AnswerResp resp = assembler.assemble(question, fallback, List.of(), clarify);
        TestKit.assertEquals("CLARIFY", resp.answerType(), "有澄清时回答类型应为 CLARIFY");
        TestKit.assertNotNull(resp.clarify(), "响应应透传澄清对象");
        String json = JsonWriter.write(resp);
        TestKit.assertTrue(json.contains("\"clarify\":{\"question\""), "JSON 应序列化澄清对象");
        TestKit.assertTrue(json.contains("\"allowFreeText\":true"), "JSON 应序列化自由输入开关");
        TestKit.assertTrue(json.contains("\"label\":\"食堂几点开门\""), "JSON 应序列化候选文案");

        Answer plain = new Answer("m-p", "s-c", "兜底");
        plain.setIsFallback(Boolean.TRUE);
        TestKit.assertTrue(JsonWriter.write(assembler.assemble(question, plain)).contains("\"clarify\":null"),
                "无澄清时 clarify 应序列化为 null");
    }

    // ---------------------------------------------------------------- HTTP 契约

    private void httpMvp2() {
        try {
            doHttpMvp2();
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private void doHttpMvp2() throws Exception {
        Path dir = Files.createTempDirectory("qa-mvp2-http");
        InMemoryRepositories.InMemoryKnowledgeRepository knowledgeRepo =
                new InMemoryRepositories.InMemoryKnowledgeRepository();
        KnowledgeManageService knowledge = knowledgeService(knowledgeRepo);
        InMemoryRepositories.InMemoryOperationLogRepository logs =
                new InMemoryRepositories.InMemoryOperationLogRepository();

        CrawlService crawlService = new CrawlService();
        crawlService.setSourceRepository(new FileCrawlSourceRepository(dir.resolve("crawl-sources.txt")));
        crawlService.setStateRepository(new FileCrawlStateRepository(dir.resolve("crawl-state.txt")));
        crawlService.setKnowledgeManageService(knowledge);
        crawlService.setOperationLogRepository(logs);
        crawlService.setPageFetcher(url -> "中国矿业大学官网正文，含在校生与教职工数据。");

        DocParseService docParseService = new DocParseService();
        docParseService.setExtractors(List.of(new DocxTextExtractor(), new PdfTextExtractor()));

        OpsManageService manage = new OpsManageService();
        manage.setOperationLogRepository(logs);
        manage.setMessageRepository(new InMemoryRepositories.InMemoryMessageRepository());
        OpsService ops = new OpsService();
        ops.setOpsManageService(manage);
        ops.setKnowledgeManageService(knowledge);
        ops.setCrawlService(crawlService);
        ops.setDocParseService(docParseService);

        QaHttpServer server = new QaHttpServer(new QaController(new QaService()),
                new FeedbackController(new FeedbackService()), new OpsController(ops), PORT, "test-admin");
        server.start();
        try {
            Resp denied = callRaw("GET", "/api/admin/sources", null, null, null);
            TestKit.assertEquals(401, denied.status(), "抓取来源缺少密钥应返回 401");

            Resp bad = callJson("POST", "/api/admin/sources",
                    "{\"name\":\"坏来源\",\"url\":\"https://example.com/a\"}", "test-admin");
            TestKit.assertEquals(400, bad.status(), "非校内域名应返回 400");

            Resp created = callJson("POST", "/api/admin/sources",
                    "{\"name\":\"学校简介\",\"url\":\"" + SITE + "/xxgk/xxjj.htm\",\"category\":\"其他\""
                            + ",\"marker\":\"\",\"enabled\":true}", "test-admin");
            TestKit.assertEquals(200, created.status(), "新增抓取来源应返回 200");
            TestKit.assertTrue(created.body().contains("src-"), "新增来源应回传标识");
            String sourceId = crawlService.listSources().get(0).sourceId();

            Resp summary = callRaw("GET", "/api/admin/sources", null, null, "test-admin");
            TestKit.assertEquals(200, summary.status(), "来源列表应返回 200");
            TestKit.assertTrue(summary.body().contains("学校简介"), "来源列表应展示名称");
            TestKit.assertTrue(summary.body().contains("\"total\":1"), "来源列表应返回总数");

            Resp crawl = callJson("POST", "/api/admin/sources/crawl",
                    "{\"sourceId\":\"" + sourceId + "\"}", "test-admin");
            TestKit.assertEquals(200, crawl.status(), "立即抓取应返回 200");
            TestKit.assertTrue(crawl.body().contains("\"status\":\"OK\""), "首次抓取应更新知识");

            Resp crawlAbsent = callJson("POST", "/api/admin/sources/crawl",
                    "{\"sourceId\":\"absent\"}", "test-admin");
            TestKit.assertEquals(404, crawlAbsent.status(), "不存在的来源应返回 404");

            Resp crawlAll = callJson("POST", "/api/admin/sources/crawl", "{}", "test-admin");
            TestKit.assertEquals(200, crawlAll.status(), "抓取全部应返回 200");
            TestKit.assertTrue(crawlAll.body().contains("\"total\":1"), "抓取全部应返回处理条数");

            byte[] docx = docxBytes("第一条制度", "第二条制度");
            String boundary = "----qaMvp2Boundary";
            Resp parse = callRaw("POST", "/api/admin/docs/parse",
                    "multipart/form-data; boundary=" + boundary,
                    multipartBody(boundary, "制度.docx", docx), "test-admin");
            TestKit.assertEquals(200, parse.status(), "文档解析应返回 200");
            TestKit.assertTrue(parse.body().contains("\"parser\":\"docx\""), "应回传解析器");
            TestKit.assertTrue(parse.body().contains("第一条制度"), "应回传解析正文");
            TestKit.assertTrue(parse.body().contains("制度.docx"), "应回传原始文件名");

            Resp parseDenied = callRaw("POST", "/api/admin/docs/parse",
                    "multipart/form-data; boundary=" + boundary,
                    multipartBody(boundary, "制度.docx", docx), null);
            TestKit.assertEquals(401, parseDenied.status(), "文档解析缺少密钥应返回 401");

            Resp parsePlain = callRaw("POST", "/api/admin/docs/parse", "application/json",
                    "{}".getBytes(StandardCharsets.UTF_8), "test-admin");
            TestKit.assertEquals(400, parsePlain.status(), "非 multipart 请求应返回 400");

            Resp parseNoFile = callRaw("POST", "/api/admin/docs/parse",
                    "multipart/form-data; boundary=" + boundary,
                    ("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8), "test-admin");
            TestKit.assertEquals(400, parseNoFile.status(), "缺少文件字段应返回 400");

            Resp parseDoc = callRaw("POST", "/api/admin/docs/parse",
                    "multipart/form-data; boundary=" + boundary,
                    multipartBody(boundary, "制度.doc", new byte[]{1, 2}), "test-admin");
            TestKit.assertEquals(400, parseDoc.status(), "doc 文件应返回 400");

            Resp deleted = callRaw("DELETE", "/api/admin/sources?sourceId=" + sourceId, null, null, "test-admin");
            TestKit.assertEquals(200, deleted.status(), "删除来源应返回 200");
            Resp deletedAgain = callRaw("DELETE", "/api/admin/sources?sourceId=" + sourceId, null, null, "test-admin");
            TestKit.assertEquals(404, deletedAgain.status(), "重复删除应返回 404");

            Resp admin = callRaw("GET", "/admin", null, null, null);
            TestKit.assertEquals(200, admin.status(), "管理后台应返回 200");
            TestKit.assertTrue(admin.body().contains("抓取来源"), "管理后台应包含抓取来源菜单");
            TestKit.assertTrue(admin.body().contains("解析正文"), "管理后台应包含文档解析入口");
            TestKit.assertFalse(admin.body().contains("导出"), "合规要求：不得提供导出入口");

            Resp console = callRaw("GET", "/", null, null, null);
            TestKit.assertEquals(200, console.status(), "问答控制台应返回 200");
            TestKit.assertTrue(console.body().contains("clarify"), "控制台应包含澄清候选容器");
            TestKit.assertTrue(console.body().contains("需要澄清"), "控制台应区分澄清回答");
        } finally {
            server.stop();
        }
    }

    // ---------------------------------------------------------------- 组装辅助

    private static KnowledgeManageService knowledgeService(
            InMemoryRepositories.InMemoryKnowledgeRepository repository) {
        KnowledgeManageService service = new KnowledgeManageService();
        service.setRepository(repository);
        service.setChunkRepository(new InMemoryRepositories.InMemoryChunkRepository());
        return service;
    }

    /** 构造最小 docx：两段正文。 */
    private static byte[] docxBytes(String first, String second) {
        String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body>"
                + "<w:p><w:r><w:t>" + first + "</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>" + second + "</w:t></w:r></w:p>"
                + "</w:body></w:document>";
        return zipBytes("word/document.xml", xml);
    }

    /** 构造只含指定条目的 zip。 */
    private static byte[] zipBytes(String entryName, String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(text.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException ex) {
            throw new IllegalStateException("构造测试文档失败", ex);
        }
        return out.toByteArray();
    }

    /** 构造 multipart 请求体（字段名 file）。 */
    private static byte[] multipartBody(String boundary, String fileName, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String head = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n";
        out.writeBytes(head.getBytes(StandardCharsets.UTF_8));
        out.writeBytes(content);
        out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static Chunk chunk(String id, float score) {
        Chunk chunk = new Chunk(id, "d-" + id, "候选知识 " + id, score);
        chunk.setTitle("候选 " + id);
        return chunk;
    }

    /** JSON 请求封装。 */
    private static Resp callJson(String method, String path, String body, String adminKey) throws Exception {
        return callRaw(method, path, "application/json; charset=utf-8",
                body == null ? null : body.getBytes(StandardCharsets.UTF_8), adminKey);
    }

    /** 原始请求封装（返回状态码与响应体）。 */
    private static Resp callRaw(String method, String path, String contentType, byte[] body,
                                String adminKey) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URI("http://localhost:" + PORT + path).toURL().openConnection();
        conn.setRequestMethod(method);
        if (adminKey != null) {
            conn.setRequestProperty("X-Admin-Key", adminKey);
        }
        if (body != null) {
            if (contentType != null) {
                conn.setRequestProperty("Content-Type", contentType);
            }
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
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
