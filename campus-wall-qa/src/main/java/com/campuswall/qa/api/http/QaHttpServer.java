package com.campuswall.qa.api.http;

import com.campuswall.qa.api.contract.IQAService;
import com.campuswall.qa.api.contract.DocParseException;
import com.campuswall.qa.api.controller.FeedbackController;
import com.campuswall.qa.api.controller.OpsController;
import com.campuswall.qa.api.controller.QaController;
import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.ApiResponse;
import com.campuswall.qa.api.dto.FeedbackReq;
import com.campuswall.qa.api.dto.QuestionReq;
import com.campuswall.qa.domain.model.CrawlSource;
import com.campuswall.qa.domain.model.DocParseResult;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.FeedbackType;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.model.IntentType;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.KnowledgeGap;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.RuleRepository;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 零第三方依赖的 HTTP 服务器。
 * 使用 JDK 内置 com.sun.net.httpserver.HttpServer 暴露 REST + SSE 接口，
 * 对应设计说明书 4.4 API 契约表。
 */
public class QaHttpServer {

    private final QaController qaController;
    private final FeedbackController feedbackController;
    private final OpsController opsController;
    private final int port;
    /** 管理端密钥（UC-04/05/06 鉴权），可通过 -Dqa.admin.key 或环境变量 ADMIN_KEY 覆盖。 */
    private final String adminKey;
    private HttpServer server;

    /** 管理端密钥默认值（与主链路 ADMIN_KEY 默认口径一致）。 */
    private static final String DEFAULT_ADMIN_KEY = "campus-admin";
    /** 单文件上传上限：5 MB（与文档解析服务保持一致）。 */
    private static final int MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
    /** multipart 请求体上限：文件上限 + 表单头开销。 */
    private static final int MAX_MULTIPART_BYTES = MAX_UPLOAD_BYTES + 512 * 1024;
    /** 知识库冷启动时的热门问题推荐（无真实提问数据时兜底）。 */
    private static final List<String> DEFAULT_HOT = List.of(
            "图书馆今天几点关门？",
            "校园卡丢了去哪里补办？",
            "食堂几点开门？",
            "宿舍几点熄灯？",
            "怎么预约体育馆？"
    );

    /** 内置单页控制台：矿大品牌风页面，见 {@link ConsolePage}。 */
    private static final String INDEX_HTML = ConsolePage.HTML;
    /** 违禁词管理页面，见 {@link AdminPage}。 */
    private static final String ADMIN_HTML = AdminPage.HTML;

    public QaHttpServer(QaController qaController, FeedbackController feedbackController,
                        OpsController opsController, int port) {
        this(qaController, feedbackController, opsController, port, resolveAdminKey());
    }

    /**
     * 指定管理端密钥构造（便于测试与私有部署）。
     *
     * @param adminKey 管理端密钥；{@code null} 或空串时回退默认值
     */
    public QaHttpServer(QaController qaController, FeedbackController feedbackController,
                        OpsController opsController, int port, String adminKey) {
        this.qaController = qaController;
        this.feedbackController = feedbackController;
        this.opsController = opsController;
        this.port = port;
        this.adminKey = adminKey == null || adminKey.isEmpty() ? DEFAULT_ADMIN_KEY : adminKey;
    }

    /** 解析管理端密钥：系统属性 → 环境变量 → 默认值。 */
    private static String resolveAdminKey() {
        String key = System.getProperty("qa.admin.key");
        if (key == null || key.isEmpty()) {
            key = System.getenv("ADMIN_KEY");
        }
        return key == null || key.isEmpty() ? DEFAULT_ADMIN_KEY : key;
    }

    /** 管理端鉴权：支持 X-Admin-Key 请求头或 adminKey 查询参数。 */
    private boolean authorized(HttpExchange exchange) {
        String provided = exchange.getRequestHeaders().getFirst("X-Admin-Key");
        if (provided == null || provided.isEmpty()) {
            provided = parseQuery(exchange.getRequestURI().getRawQuery()).get("adminKey");
        }
        return adminKey.equals(provided);
    }

    /** 管理端未授权时返回 401 并结束处理。 */
    private boolean rejectUnauthorized(HttpExchange exchange) throws IOException {
        sendJson(exchange, 401, ApiResponse.error(401, "Unauthorized: 缺少或错误的 X-Admin-Key"));
        return false;
    }

    /** 启动 HTTP 服务器。 */
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newFixedThreadPool(8));

        server.createContext("/api/qa/ask", this::handleAsk);
        server.createContext("/api/qa/stream", this::handleStream);
        server.createContext("/api/qa/hot", this::handleHot);
        server.createContext("/api/qa/hot/ranking", this::handleHotRanking);
        server.createContext("/api/qa/followup", this::handleFollowUp);
        server.createContext("/api/feedback", this::handleFeedback);
        server.createContext("/api/admin/reindex", this::handleReindex);
        server.createContext("/api/admin/unsolved", this::handleUnsolved);
        server.createContext("/api/admin/statistics", this::handleStatistics);
        server.createContext("/api/admin/logs", this::handleLogs);
        server.createContext("/api/admin/review", this::handleReview);
        server.createContext("/api/admin/gaps", this::handleGaps);
        server.createContext("/api/admin/gaps/faq", this::handleGapFaq);
        server.createContext("/api/admin/feedback/negative", this::handleNegativeList);
        server.createContext("/api/admin/feedback/resolve", this::handleNegativeResolve);
        server.createContext("/api/admin/rules", this::handleRules);
        server.createContext("/api/admin/rules/test", this::handleRuleTest);
        server.createContext("/api/admin/faq", this::handleFaq);
        server.createContext("/api/admin/docs", this::handleDocs);
        server.createContext("/api/admin/docs/parse", this::handleDocParse);
        server.createContext("/api/admin/sources", this::handleSources);
        server.createContext("/api/admin/sources/crawl", this::handleSourceCrawl);
        server.createContext("/api/admin/config", this::handleConfig);
        server.createContext("/api/admin/llm", this::handleLlm);
        server.createContext("/api/admin/llm/test", this::handleLlmTest);
        server.createContext("/api/health", this::handleHealth);
        // 根路径兜底上下文："/" 同时承接未注册路径（最长前缀匹配优先命中上面的具体路径）
        server.createContext("/", this::handleRoot);

        server.start();
        // 启动日志由调用方（QaApplication）输出，此处不使用 System.out（CS-13）
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handleAsk(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        try {
            String body = readBody(exchange);
            QuestionReq req = parseQuestionReq(body);
            AnswerResp resp = qaController.ask(req);
            sendJson(exchange, 200, ApiResponse.ok(resp));
        } catch (Exception ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        }
    }

    private void handleStream(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        String sessionId = params.getOrDefault("sessionId", "s-http-" + System.currentTimeMillis());
        String userId = params.getOrDefault("userId", "http-user");
        String question = params.getOrDefault("questionText", "");

        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.sendResponseHeaders(200, 0);

        QuestionReq req = new QuestionReq(sessionId, userId, question, List.of(), System.currentTimeMillis(), Map.of());
        StringBuilder full = new StringBuilder();
        Consumer<String> tokenSink = token -> {
            full.append(token);
            writeSse(exchange, "token", token);
        };
        Consumer<AnswerResp> onDone = resp -> writeSse(exchange, "done", answerToJson(resp));
        qaController.askStream(req, tokenSink, onDone);

        exchange.getResponseBody().close();
    }

    private void handleHot(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        List<String> hot = opsController.hotQuestions(5);
        sendJson(exchange, 200, ApiResponse.ok(hot.isEmpty() ? DEFAULT_HOT : hot));
    }

    /** 热榜详情：问题 + 累计提问次数，按次数降序（无真实提问时返回空列表，由前端回退推荐问法）。 */
    private void handleHotRanking(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        List<Map<String, Object>> ranking = new ArrayList<>();
        int rank = 1;
        for (HotQuestion item : opsController.hotRanking(10)) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("rank", rank++);
            view.put("question", item.question());
            view.put("count", item.count());
            ranking.add(view);
        }
        sendJson(exchange, 200, ApiResponse.ok(ranking));
    }

    /** 日志记录：分页 + 类型 / 关键词过滤；仅页面查看，不提供导出接口。 */
    private void handleLogs(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int page;
        int size;
        try {
            page = Integer.parseInt(params.getOrDefault("page", "1"));
            size = Integer.parseInt(params.getOrDefault("size", "10"));
        } catch (NumberFormatException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 与 size 必须为整数"));
            return;
        }
        if (page < 1 || size < 1 || size > 100) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 需 ≥ 1，size 需在 1~100 之间"));
            return;
        }
        String category = params.getOrDefault("category", "").trim();
        String keyword = params.getOrDefault("keyword", "").trim();
        List<Map<String, Object>> items = new ArrayList<>();
        for (OperationLog log : opsController.listLogs(page, size, category, keyword)) {
            items.add(logView(log));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", opsController.countLogs(category, keyword));
        view.put("page", page);
        view.put("size", size);
        view.put("items", items);
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    /** 日志条目视图（页面直接渲染）。 */
    private Map<String, Object> logView(OperationLog log) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("logId", log.logId());
        view.put("time", log.createdAt());
        view.put("category", log.category());
        view.put("action", log.action());
        view.put("actor", log.actor());
        view.put("question", log.question());
        view.put("answer", log.answer());
        view.put("status", log.status());
        view.put("latencyMs", log.latencyMs());
        return view;
    }

    /** 内容审核：GET 复核队列（分页 / 状态 / 关键词），POST 通过 / 标记错误 / 修正入库。 */
    private void handleReview(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                handleReviewList(exchange);
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                handleReviewSubmit(exchange);
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "内容审核操作失败：" + ex.getMessage()));
        }
    }

    /** 复核队列列表：待复核 / 待修正 / 已修正 / 已通过分状态统计。 */
    private void handleReviewList(HttpExchange exchange) throws IOException {
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int page;
        int size;
        try {
            page = Integer.parseInt(params.getOrDefault("page", "1"));
            size = Integer.parseInt(params.getOrDefault("size", "10"));
        } catch (NumberFormatException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 与 size 必须为整数"));
            return;
        }
        if (page < 1 || size < 1 || size > 100) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 需 ≥ 1，size 需在 1~100 之间"));
            return;
        }
        String status = params.getOrDefault("status", "").trim();
        String keyword = params.getOrDefault("keyword", "").trim();
        List<Map<String, Object>> items = new ArrayList<>();
        for (ReviewItem item : opsController.listReviews(page, size, status, keyword)) {
            items.add(reviewView(item));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", opsController.countReviews(status, keyword));
        view.put("pending", opsController.countReviews(ReviewItem.STATUS_PENDING, ""));
        view.put("wrong", opsController.countReviews(ReviewItem.STATUS_WRONG, ""));
        view.put("page", page);
        view.put("size", size);
        view.put("items", items);
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    /** 复核处置：reviewId + verdict 必填；FIXED 需带修正后的标准答案。 */
    private void handleReviewSubmit(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        String reviewId = JsonWriter.getString(body, "reviewId", "").trim();
        String verdict = JsonWriter.getString(body, "verdict", "").trim();
        if (reviewId.isEmpty()) {
            sendJson(exchange, 400, ApiResponse.error(400, "reviewId 不能为空"));
            return;
        }
        if (verdict.isEmpty()) {
            sendJson(exchange, 400, ApiResponse.error(400, "verdict 不能为空"));
            return;
        }
        Optional<ReviewItem> saved = opsController.handleReview(reviewId, verdict,
                JsonWriter.getText(body, "note", ""),
                JsonWriter.getText(body, "answer", ""),
                JsonWriter.getString(body, "category", FaqEntry.DEFAULT_CATEGORY));
        if (saved.isEmpty()) {
            sendJson(exchange, 404, ApiResponse.error(404, "未找到复核记录：" + reviewId));
            return;
        }
        sendJson(exchange, 200, ApiResponse.ok(reviewView(saved.get())));
    }

    /** 复核条目视图（页面直接渲染）。 */
    private Map<String, Object> reviewView(ReviewItem item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("reviewId", item.reviewId());
        view.put("time", item.createdAt());
        view.put("question", item.question());
        view.put("answer", item.answer());
        view.put("reason", item.reason());
        view.put("status", item.status());
        view.put("note", item.note());
        view.put("handledAt", item.handledAt());
        return view;
    }

    private void handleFeedback(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        try {
            String body = readBody(exchange);
            FeedbackReq req = parseFeedbackReq(body);
            feedbackController.submit(req);
            sendJson(exchange, 200, ApiResponse.ok(null));
        } catch (Exception ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        }
    }

    /** C3 埋点：推荐追问被点击后直接提问，写入问答留痕用于统计点击率。 */
    private void handleFollowUp(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        try {
            String body = readBody(exchange);
            String question = JsonWriter.getText(body, "question", "");
            if (question == null || question.isBlank()) {
                sendJson(exchange, 400, ApiResponse.error(400, "追问内容不能为空"));
                return;
            }
            opsController.recordFollowUpClick(question.trim(), JsonWriter.getString(body, "userId", "anonymous"));
            sendJson(exchange, 200, ApiResponse.ok(Boolean.TRUE));
        } catch (Exception ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        }
    }

    /** B1 知识缺口看板：按天聚合的缺口簇列表与总数。 */
    private void handleGaps(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int days;
        int limit;
        try {
            days = Integer.parseInt(params.getOrDefault("days", "7"));
            limit = Integer.parseInt(params.getOrDefault("limit", "20"));
        } catch (NumberFormatException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, "days 与 limit 必须为整数"));
            return;
        }
        if (days < 1 || days > 30 || limit < 1 || limit > 100) {
            sendJson(exchange, 400, ApiResponse.error(400, "days 需在 1~30 之间，limit 需在 1~100 之间"));
            return;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (KnowledgeGap gap : opsController.listGaps(days, limit)) {
            items.add(gapView(gap));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("days", days);
        view.put("total", opsController.countGaps(days));
        view.put("items", items);
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    /** B2 缺口 → FAQ 草稿：预填代表问法与建议分类，同问法已存在时回传原条目。 */
    private void handleGapFaq(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        try {
            String body = readBody(exchange);
            Map<String, Object> draft = opsController.gapFaqDraft(
                    JsonWriter.getText(body, "question", ""),
                    JsonWriter.getString(body, "category", ""));
            sendJson(exchange, 200, ApiResponse.ok(draft));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "生成 FAQ 草稿失败：" + ex.getMessage()));
        }
    }

    /** B5 负反馈列表：问题、被点踩回答与用户备注。 */
    private void handleNegativeList(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int page;
        int size;
        try {
            page = Integer.parseInt(params.getOrDefault("page", "1"));
            size = Integer.parseInt(params.getOrDefault("size", "10"));
        } catch (NumberFormatException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 与 size 必须为整数"));
            return;
        }
        if (page < 1 || size < 1 || size > 100) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 需 ≥ 1，size 需在 1~100 之间"));
            return;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (NegativeFeedback item : opsController.listNegative(page, size)) {
            items.add(negativeView(item));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", opsController.countNegative());
        view.put("page", page);
        view.put("size", size);
        view.put("items", items);
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    /** B5 负反馈处置：FIXED 修正入库 / IGNORE 标记回答正确。 */
    private void handleNegativeResolve(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        try {
            String body = readBody(exchange);
            String feedbackId = JsonWriter.getString(body, "feedbackId", "").trim();
            String verdict = JsonWriter.getString(body, "verdict", "").trim();
            if (feedbackId.isEmpty()) {
                sendJson(exchange, 400, ApiResponse.error(400, "feedbackId 不能为空"));
                return;
            }
            if (verdict.isEmpty()) {
                sendJson(exchange, 400, ApiResponse.error(400, "verdict 不能为空"));
                return;
            }
            Optional<NegativeFeedback> saved = opsController.resolveNegative(feedbackId, verdict,
                    JsonWriter.getText(body, "answer", ""),
                    JsonWriter.getString(body, "category", FaqEntry.DEFAULT_CATEGORY));
            if (saved.isEmpty()) {
                sendJson(exchange, 404, ApiResponse.error(404, "未找到负反馈：" + feedbackId));
                return;
            }
            sendJson(exchange, 200, ApiResponse.ok(negativeView(saved.get())));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "负反馈处置失败：" + ex.getMessage()));
        }
    }

    /** 缺口视图（页面直接渲染）。 */
    private Map<String, Object> gapView(KnowledgeGap gap) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("clusterId", gap.clusterId());
        view.put("question", gap.question());
        view.put("count", gap.count());
        view.put("negativeCount", gap.negativeCount());
        view.put("lastSeen", gap.lastSeen());
        view.put("samples", gap.samples());
        view.put("category", gap.category());
        view.put("score", gap.score());
        return view;
    }

    /** 负反馈视图（页面直接渲染）。 */
    private Map<String, Object> negativeView(NegativeFeedback item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("feedbackId", item.feedbackId());
        view.put("msgId", item.msgId());
        view.put("question", item.question());
        view.put("answer", item.answer());
        view.put("comment", item.comment());
        view.put("status", item.status());
        view.put("time", item.createdAt());
        return view;
    }

    private void handleReindex(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String result = opsController.reindex();
        sendJson(exchange, 200, ApiResponse.ok(result));
    }

    private void handleUnsolved(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod()) && !"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        if ("GET".equals(exchange.getRequestMethod())) {
            handleUnsolvedList(exchange, params);
        } else {
            handleUnsolvedUpdate(exchange, params);
        }
    }

    /** UC-05 未解决问答分页查询：page ≥ 1，1 ≤ size ≤ 100。 */
    private void handleUnsolvedList(HttpExchange exchange, Map<String, String> params) throws IOException {
        int page;
        int size;
        try {
            page = Integer.parseInt(params.getOrDefault("page", "1"));
            size = Integer.parseInt(params.getOrDefault("size", "20"));
        } catch (NumberFormatException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 与 size 必须为整数"));
            return;
        }
        if (page < 1 || size < 1 || size > 100) {
            sendJson(exchange, 400, ApiResponse.error(400, "page 需 ≥ 1，size 需在 1~100 之间"));
            return;
        }
        sendJson(exchange, 200, ApiResponse.ok(opsController.listUnsolved(page, size)));
    }

    /** UC-05 标记未解决问答为已处理：feedbackId 必填。 */
    private void handleUnsolvedUpdate(HttpExchange exchange, Map<String, String> params) throws IOException {
        String feedbackId = params.get("feedbackId");
        if (feedbackId == null || feedbackId.isBlank()) {
            sendJson(exchange, 400, ApiResponse.error(400, "feedbackId 不能为空"));
            return;
        }
        String status = params.getOrDefault("status", "RESOLVED");
        boolean ok = opsController.handleUnsolved(feedbackId, status);
        if (!ok) {
            sendJson(exchange, 404, ApiResponse.error(404, "未找到对应的未解决记录：" + feedbackId));
            return;
        }
        sendJson(exchange, 200, ApiResponse.ok(true));
    }

    private void handleStatistics(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        Map<String, Object> stats = opsController.statistics();
        sendJson(exchange, 200, ApiResponse.ok(stats));
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, ApiResponse.ok(Map.of("status", "UP", "service", "campus-wall-qa")));
    }

    /** UC-06 违禁词管理：GET 列表 / POST 保存 / DELETE 删除，均需管理员密钥。 */
    private void handleRules(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
                sendJson(exchange, 200, ApiResponse.ok(rulesView(params)));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                handleRuleSave(exchange);
            } else if ("DELETE".equals(method)) {
                handleRuleDelete(exchange);
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "规则操作失败：" + ex.getMessage()));
        }
    }

    /** 词条列表视图：带关键词与处置筛选，并给出统计口径。 */
    private Map<String, Object> rulesView(Map<String, String> params) {
        String keyword = params.getOrDefault("keyword", "").trim();
        String action = params.getOrDefault("action", "").trim();
        List<Map<String, Object>> items = new ArrayList<>();
        int total = 0;
        int block = 0;
        int review = 0;
        int disabled = 0;
        for (RuleRepository.SensitiveRule rule : opsController.listRules()) {
            total++;
            if ("block".equals(rule.action())) {
                block++;
            } else {
                review++;
            }
            if (!rule.enabled()) {
                disabled++;
            }
            if (!matchesFilter(rule, keyword, action)) {
                continue;
            }
            items.add(ruleView(rule));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", total);
        view.put("block", block);
        view.put("review", review);
        view.put("disabled", disabled);
        view.put("items", items);
        return view;
    }

    /** 列表筛选：关键词匹配词条或分类，处置支持 block / review / off。 */
    private boolean matchesFilter(RuleRepository.SensitiveRule rule, String keyword, String action) {
        if (!keyword.isEmpty() && !rule.word().contains(keyword) && !rule.category().contains(keyword)) {
            return false;
        }
        if ("off".equals(action)) {
            return !rule.enabled();
        }
        if ("block".equals(action) || "review".equals(action)) {
            return action.equals(rule.action());
        }
        return true;
    }

    /** 词条序列化（管理端表格使用）。 */
    private Map<String, Object> ruleView(RuleRepository.SensitiveRule rule) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("ruleId", rule.ruleId());
        view.put("word", rule.word());
        view.put("category", rule.category());
        view.put("action", rule.action());
        view.put("severity", rule.severity());
        view.put("enabled", rule.enabled());
        return view;
    }

    /** UC-06 新增 / 更新词条：词条内容必填，保存后即时生效。 */
    private void handleRuleSave(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        String word = JsonWriter.getString(body, "word", "").trim();
        if (word.isEmpty()) {
            sendJson(exchange, 400, ApiResponse.error(400, "词条内容不能为空"));
            return;
        }
        RuleRepository.SensitiveRule rule = new RuleRepository.SensitiveRule(
                JsonWriter.getString(body, "ruleId", ""),
                word,
                JsonWriter.getString(body, "category", "其他"),
                JsonWriter.getString(body, "action", "block"),
                JsonWriter.getString(body, "severity", "medium"),
                JsonWriter.getBoolean(body, "enabled", Boolean.TRUE));
        RuleRepository.SensitiveRule saved = opsController.saveRule(rule);
        sendJson(exchange, 200, ApiResponse.ok(ruleView(saved)));
    }

    /** UC-06 删除词条：ruleId 必填，未命中返回 404。 */
    private void handleRuleDelete(HttpExchange exchange) throws IOException {
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        String ruleId = params.get("ruleId");
        if (ruleId == null || ruleId.isBlank()) {
            ruleId = params.get("word");
        }
        if (ruleId == null || ruleId.isBlank()) {
            sendJson(exchange, 400, ApiResponse.error(400, "ruleId 不能为空"));
            return;
        }
        if (!opsController.removeRule(ruleId)) {
            sendJson(exchange, 404, ApiResponse.error(404, "未找到词条：" + ruleId));
            return;
        }
        sendJson(exchange, 200, ApiResponse.ok(Boolean.TRUE));
    }

    /** UC-06 命中测试：返回命中词条、最高处置动作与累计风险分。 */
    private void handleRuleTest(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        String text = JsonWriter.getString(readBody(exchange), "text", "");
        if (text.isBlank()) {
            sendJson(exchange, 400, ApiResponse.error(400, "待审文本不能为空"));
            return;
        }
        List<String> hits = new ArrayList<>();
        String action = "none";
        int score = 0;
        for (RuleRepository.SensitiveRule rule : opsController.listRules()) {
            if (!rule.enabled() || !text.contains(rule.word())) {
                continue;
            }
            hits.add(rule.word());
            score += severityScore(rule.severity());
            if ("block".equals(rule.action())) {
                action = "block";
            } else if ("none".equals(action)) {
                action = "review";
            }
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("hit", !hits.isEmpty());
        view.put("words", hits);
        view.put("action", action);
        view.put("riskScore", Math.min(score, 100));
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    /** 严重级别对应的风险分：high 55 / medium 25 / low 10。 */
    private int severityScore(String severity) {
        if ("high".equals(severity)) {
            return 55;
        }
        if ("medium".equals(severity)) {
            return 25;
        }
        return 10;
    }

    // ---------------------------------------------------------------- 知识库管理

    /** 知识库管理 → FAQ：GET 列表 / POST 保存 / DELETE 下架，均需管理员密钥。 */
    private void handleFaq(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                sendJson(exchange, 200, ApiResponse.ok(faqView(parseQuery(exchange.getRequestURI().getRawQuery()))));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                handleFaqSave(exchange);
            } else if ("DELETE".equals(method)) {
                String faqId = parseQuery(exchange.getRequestURI().getRawQuery()).getOrDefault("faqId", "").trim();
                if (faqId.isEmpty()) {
                    sendJson(exchange, 400, ApiResponse.error(400, "faqId 不能为空"));
                    return;
                }
                if (!opsController.removeFaq(faqId)) {
                    sendJson(exchange, 404, ApiResponse.error(404, "未找到 FAQ：" + faqId));
                    return;
                }
                sendJson(exchange, 200, ApiResponse.ok(Boolean.TRUE));
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "FAQ 操作失败：" + ex.getMessage()));
        }
    }

    /** 知识库管理 → 文档：GET 列表 / POST 保存（含索引重建）/ DELETE 下架。 */
    private void handleDocs(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                sendJson(exchange, 200, ApiResponse.ok(docView(parseQuery(exchange.getRequestURI().getRawQuery()))));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                handleDocSave(exchange);
            } else if ("DELETE".equals(method)) {
                String docId = parseQuery(exchange.getRequestURI().getRawQuery()).getOrDefault("docId", "").trim();
                if (docId.isEmpty()) {
                    sendJson(exchange, 400, ApiResponse.error(400, "docId 不能为空"));
                    return;
                }
                if (!opsController.removeDoc(docId)) {
                    sendJson(exchange, 404, ApiResponse.error(404, "未找到文档：" + docId));
                    return;
                }
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("removed", Boolean.TRUE);
                view.put("index", opsController.rebuildKnowledgeIndex());
                sendJson(exchange, 200, ApiResponse.ok(view));
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "文档操作失败：" + ex.getMessage()));
        }
    }

    /** 问答配置：GET 读取 / POST 保存（话术、模型开关、最大上下文、检索策略）。 */
    private void handleConfig(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                sendJson(exchange, 200, ApiResponse.ok(configView(opsController.loadQaConfig())));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                String body = readBody(exchange);
                QaConfig config = new QaConfig(
                        JsonWriter.getText(body, "refusalText", ""),
                        JsonWriter.getText(body, "rejectText", ""),
                        JsonWriter.getText(body, "reviewText", ""),
                        JsonWriter.getBoolean(body, "modelEnabled", Boolean.TRUE),
                        JsonWriter.getInt(body, "maxContext", 10),
                        JsonWriter.getString(body, "retrievalStrategy", QaConfig.STRATEGY_FAQ_FIRST),
                        JsonWriter.getBoolean(body, "generalAnswerEnabled", Boolean.FALSE));
                sendJson(exchange, 200, ApiResponse.ok(configView(opsController.saveQaConfig(config))));
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "配置操作失败：" + ex.getMessage()));
        }
    }

    /** 模型服务配置：GET 读取（密钥只回显掩码）/ POST 保存并即时生效。 */
    private void handleLlm(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                sendJson(exchange, 200, ApiResponse.ok(llmView(opsController.loadLlmSettings())));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                String body = readBody(exchange);
                LlmSettings incoming = new LlmSettings(
                        JsonWriter.getString(body, "baseUrl", ""),
                        JsonWriter.getString(body, "model", ""),
                        JsonWriter.getString(body, "apiKey", ""),
                        JsonWriter.getInt(body, "timeoutSeconds", 60),
                        decimal(body, "temperature", 0.3));
                sendJson(exchange, 200, ApiResponse.ok(llmView(opsController.saveLlmSettings(incoming))));
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "模型配置操作失败：" + ex.getMessage()));
        }
    }

    /** 模型服务连通性自检：POST，返回 ok / 首 token 时延 / 回复或错误原因。 */
    private void handleLlmTest(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        sendJson(exchange, 200, ApiResponse.ok(opsController.testLlm()));
    }

    /** 模型配置视图：密钥仅回显掩码，真实密钥不出服务端。 */
    private Map<String, Object> llmView(LlmSettings settings) {
        LlmSettings safe = settings == null ? LlmSettings.defaults() : settings.normalized();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("baseUrl", safe.baseUrl());
        view.put("model", safe.model());
        view.put("apiKeyMasked", safe.maskedApiKey());
        view.put("apiKeyConfigured", safe.enabled());
        view.put("timeoutSeconds", safe.timeoutSeconds());
        view.put("temperature", safe.temperature());
        view.put("source", opsController.llmSource());
        view.put("enabled", safe.enabled());
        return view;
    }

    /** 读取 JSON 中的浮点字段（JsonWriter 未提供，按字符串转换）。 */
    private static double decimal(String json, String field, double fallback) {
        String raw = JsonWriter.getString(json, field, "");
        try {
            return raw == null || raw.isEmpty() ? fallback : Double.parseDouble(raw);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /** FAQ 列表视图：关键词 / 分类 / 状态筛选，并给出统计口径。 */
    private Map<String, Object> faqView(Map<String, String> params) {        String keyword = params.getOrDefault("keyword", "").trim();
        String category = params.getOrDefault("category", "").trim();
        String status = params.getOrDefault("status", "").trim();
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> items = new ArrayList<>();
        int total = 0;
        int active = 0;
        int pending = 0;
        int disabled = 0;
        for (FaqEntry entry : opsController.listFaqs()) {
            total++;
            String state = faqStatus(entry, today);
            if ("active".equals(state)) {
                active++;
            } else if ("pending".equals(state)) {
                pending++;
            } else {
                disabled++;
            }
            if (!keyword.isEmpty() && !entry.question().contains(keyword) && !entry.answer().contains(keyword)) {
                continue;
            }
            if (!category.isEmpty() && !category.equals(entry.category())) {
                continue;
            }
            if (!status.isEmpty() && !status.equals(state)) {
                continue;
            }
            items.add(faqEntryView(entry, state));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", total);
        view.put("active", active);
        view.put("pending", pending);
        view.put("disabled", disabled);
        view.put("categories", FaqEntry.CATEGORIES);
        view.put("items", items);
        return view;
    }

    /** FAQ 状态：active 生效中 / pending 待生效 / off 已停用。 */
    private String faqStatus(FaqEntry entry, LocalDate today) {
        if (entry.activeOn(today)) {
            return "active";
        }
        return entry.pendingOn(today) ? "pending" : "off";
    }

    private Map<String, Object> faqEntryView(FaqEntry entry, String state) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("faqId", entry.faqId());
        view.put("question", entry.question());
        view.put("answer", entry.answer());
        view.put("category", entry.category());
        view.put("effectiveAt", entry.effectiveAt());
        view.put("enabled", entry.enabled());
        view.put("status", state);
        return view;
    }

    /** 知识库管理新增 / 更新 FAQ：问法与标准答案必填。 */
    private void handleFaqSave(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        FaqEntry entry = new FaqEntry(
                JsonWriter.getString(body, "faqId", ""),
                JsonWriter.getText(body, "question", ""),
                JsonWriter.getText(body, "answer", ""),
                JsonWriter.getString(body, "category", FaqEntry.DEFAULT_CATEGORY),
                JsonWriter.getString(body, "effectiveAt", ""),
                JsonWriter.getBoolean(body, "enabled", Boolean.TRUE));
        FaqEntry saved = opsController.saveFaq(entry);
        sendJson(exchange, 200, ApiResponse.ok(faqEntryView(saved, faqStatus(saved, LocalDate.now()))));
    }

    /** 文档列表视图：关键词 / 分类 / 状态筛选，正文截断以免响应过大。 */
    private Map<String, Object> docView(Map<String, String> params) {
        String keyword = params.getOrDefault("keyword", "").trim();
        String category = params.getOrDefault("category", "").trim();
        String status = params.getOrDefault("status", "").trim();
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> items = new ArrayList<>();
        int total = 0;
        int indexed = 0;
        int disabled = 0;
        for (KnowledgeEntry entry : opsController.listDocs()) {
            total++;
            boolean participating = entry.indexableOn(today);
            if (participating) {
                indexed++;
            } else {
                disabled++;
            }
            if (!keyword.isEmpty() && !entry.title().contains(keyword)
                    && (entry.fileName() == null || !entry.fileName().contains(keyword))) {
                continue;
            }
            if (!category.isEmpty() && !category.equals(entry.category())) {
                continue;
            }
            String state = participating ? "active" : (entry.enabled() && entry.canIndex() ? "pending" : "off");
            if (!status.isEmpty() && !status.equals(state)) {
                continue;
            }
            items.add(docEntryView(entry, state));
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", total);
        view.put("indexed", indexed);
        view.put("disabled", disabled);
        view.put("chunks", opsController.managedChunkCount());
        view.put("categories", FaqEntry.CATEGORIES);
        view.put("items", items);
        return view;
    }

    private Map<String, Object> docEntryView(KnowledgeEntry entry, String state) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("docId", entry.docId());
        view.put("title", entry.title());
        view.put("category", entry.category());
        view.put("sourceType", entry.sourceType());
        view.put("fileName", entry.fileName());
        view.put("sourceUrl", entry.sourceUrl());
        view.put("effectiveAt", entry.effectiveAt());
        view.put("enabled", entry.enabled());
        view.put("status", state);
        String content = entry.content() == null ? "" : entry.content();
        view.put("content", content);
        view.put("contentLength", content.length());
        return view;
    }

    /** 知识库管理新增 / 更新文档：标题必填，保存后立即重建索引。 */
    private void handleDocSave(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        KnowledgeEntry entry = new KnowledgeEntry(
                JsonWriter.getString(body, "docId", ""),
                JsonWriter.getText(body, "title", ""),
                JsonWriter.getString(body, "category", FaqEntry.DEFAULT_CATEGORY),
                JsonWriter.getString(body, "sourceType", KnowledgeEntry.TYPE_MANUAL),
                JsonWriter.getText(body, "fileName", ""),
                JsonWriter.getText(body, "sourceUrl", ""),
                JsonWriter.getText(body, "content", ""),
                JsonWriter.getString(body, "effectiveAt", ""),
                JsonWriter.getBoolean(body, "enabled", Boolean.TRUE));
        KnowledgeEntry saved = opsController.saveDoc(entry);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("doc", docEntryView(saved, saved.indexableOn(LocalDate.now()) ? "active" : "off"));
        view.put("index", opsController.rebuildKnowledgeIndex());
        sendJson(exchange, 200, ApiResponse.ok(view));
    }

    // ---------------------------------------------------------------- 文档解析与抓取来源

    /** B3 文档解析：multipart 上传 docx / pdf，返回正文供编辑器回填（不入库）。 */
    private void handleDocParse(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        try {
            UploadedFile file = readUpload(exchange);
            DocParseResult result = opsController.parseDoc(file.fileName(), file.content());
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("fileName", result.fileName());
            view.put("text", result.text());
            view.put("charCount", result.charCount());
            view.put("parser", result.parser());
            sendJson(exchange, 200, ApiResponse.ok(view));
        } catch (DocParseException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "文档解析失败：" + ex.getMessage()));
        }
    }

    /** B4 抓取来源：GET 列表与状态 / POST 保存 / DELETE 删除。 */
    private void handleSources(HttpExchange exchange) throws IOException {
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        String method = exchange.getRequestMethod();
        try {
            if ("GET".equals(method)) {
                sendJson(exchange, 200, ApiResponse.ok(opsController.sourceSummary()));
            } else if ("POST".equals(method) || "PUT".equals(method)) {
                String body = readBody(exchange);
                Map<String, Object> saved = opsController.saveSource(new CrawlSource(
                        JsonWriter.getString(body, "sourceId", ""),
                        JsonWriter.getText(body, "name", ""),
                        JsonWriter.getText(body, "url", ""),
                        JsonWriter.getString(body, "category", CrawlSource.DEFAULT_CATEGORY),
                        JsonWriter.getText(body, "marker", ""),
                        JsonWriter.getBoolean(body, "enabled", Boolean.TRUE)));
                sendJson(exchange, 200, ApiResponse.ok(saved));
            } else if ("DELETE".equals(method)) {
                String sourceId = parseQuery(exchange.getRequestURI().getRawQuery())
                        .getOrDefault("sourceId", "").trim();
                if (sourceId.isEmpty()) {
                    sendJson(exchange, 400, ApiResponse.error(400, "sourceId 不能为空"));
                    return;
                }
                if (!opsController.removeSource(sourceId)) {
                    sendJson(exchange, 404, ApiResponse.error(404, "未找到抓取来源：" + sourceId));
                    return;
                }
                sendJson(exchange, 200, ApiResponse.ok(Boolean.TRUE));
            } else {
                sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            }
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "抓取来源操作失败：" + ex.getMessage()));
        }
    }

    /** B4 立即抓取：指定 sourceId 抓单个，留空抓全部启用来源。 */
    private void handleSourceCrawl(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        if (!authorized(exchange)) {
            rejectUnauthorized(exchange);
            return;
        }
        try {
            String sourceId = JsonWriter.getString(readBody(exchange), "sourceId", "").trim();
            if (sourceId.isEmpty()) {
                List<Map<String, Object>> items = opsController.crawlAllSources();
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("total", items.size());
                view.put("items", items);
                sendJson(exchange, 200, ApiResponse.ok(view));
                return;
            }
            Optional<Map<String, Object>> result = opsController.crawlSource(sourceId);
            if (result.isEmpty()) {
                sendJson(exchange, 404, ApiResponse.error(404, "未找到抓取来源：" + sourceId));
                return;
            }
            sendJson(exchange, 200, ApiResponse.ok(result.get()));
        } catch (IllegalArgumentException ex) {
            sendJson(exchange, 400, ApiResponse.error(400, ex.getMessage()));
        } catch (Exception ex) {
            sendJson(exchange, 500, ApiResponse.error(500, "抓取执行失败：" + ex.getMessage()));
        }
    }

    /** 问答配置视图：附带可选枚举值，便于管理页直接渲染下拉框。 */
    private Map<String, Object> configView(QaConfig config) {
        QaConfig value = config == null ? QaConfig.defaults() : config.normalized();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("refusalText", value.refusalText());
        view.put("rejectText", value.rejectText());
        view.put("reviewText", value.reviewText());
        view.put("modelEnabled", value.modelEnabled());
        view.put("maxContext", value.maxContext());
        view.put("maxContextLimit", QaConfig.MAX_CONTEXT_LIMIT);
        view.put("retrievalStrategy", value.retrievalStrategy());
        view.put("generalAnswerEnabled", value.generalAnswerEnabled());
        view.put("strategies", List.of(QaConfig.STRATEGY_FAQ_FIRST, QaConfig.STRATEGY_RAG_FIRST,
                QaConfig.STRATEGY_FAQ_ONLY));
        return view;
    }

    /** 根路径：内置问答控制台；/admin：违禁词管理页；其余未注册路径返回 404。 */
    private void handleRoot(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        boolean adminPage = "/admin".equals(path) || "/admin/".equals(path);
        boolean consolePage = "/".equals(path) || "/index.html".equals(path);
        if (!adminPage && !consolePage) {
            sendJson(exchange, 404, ApiResponse.error(404, "Not Found: " + path));
            return;
        }
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendJson(exchange, 405, ApiResponse.error(405, "Method Not Allowed"));
            return;
        }
        sendHtml(exchange, adminPage ? ADMIN_HTML : INDEX_HTML);
    }

    /** 输出内置 HTML 页面。 */
    private void sendHtml(HttpExchange exchange, String html) throws IOException {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    // ---------- 辅助方法 ----------

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    // ---------- multipart 上传（文档解析）

    /** 上传文件（文件名 + 内容）。 */
    private record UploadedFile(String fileName, byte[] content) {
    }

    /** 读取 multipart 请求中的 file 字段：限制大小并校验表单结构。 */
    private UploadedFile readUpload(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            throw new IllegalArgumentException("请使用 multipart/form-data 上传文件（字段名 file）");
        }
        String boundary = boundaryOf(contentType);
        if (boundary.isEmpty()) {
            throw new IllegalArgumentException("multipart 请求缺少 boundary");
        }
        String declared = exchange.getRequestHeaders().getFirst("Content-Length");
        if (declared != null && !declared.isBlank()) {
            long length;
            try {
                length = Long.parseLong(declared.trim());
            } catch (NumberFormatException ex) {
                length = 0L;
            }
            if (length > MAX_MULTIPART_BYTES) {
                throw new IllegalArgumentException("文件大小超过 5 MB 限制");
            }
        }
        byte[] body = exchange.getRequestBody().readNBytes(MAX_MULTIPART_BYTES + 1);
        if (body.length > MAX_MULTIPART_BYTES) {
            throw new IllegalArgumentException("文件大小超过 5 MB 限制");
        }
        return parseMultipart(body, boundary);
    }

    /** 从 multipart 请求体中定位 name="file" 的分段。 */
    private UploadedFile parseMultipart(byte[] body, String boundary) {
        String raw = new String(body, StandardCharsets.ISO_8859_1);
        String delimiter = "--" + boundary;
        int start = raw.indexOf(delimiter);
        while (start >= 0) {
            int headerStart = start + delimiter.length();
            int next = raw.indexOf(delimiter, headerStart);
            if (next < 0) {
                break;
            }
            int headerEnd = raw.indexOf("\r\n\r\n", headerStart);
            if (headerEnd < 0 || headerEnd > next) {
                start = next;
                continue;
            }
            String headers = raw.substring(headerStart, headerEnd);
            int dataStart = headerEnd + 4;
            int dataEnd = next;
            if (dataEnd >= 2 && raw.startsWith("\r\n", dataEnd - 2)) {
                dataEnd -= 2;
            }
            if (headers.contains("name=\"file\"")) {
                return new UploadedFile(fileNameOf(headers), Arrays.copyOfRange(body, dataStart, dataEnd));
            }
            start = next;
        }
        throw new IllegalArgumentException("未找到上传文件（字段名应为 file）");
    }

    /** 取 multipart 分段的 filename（仅用于展示，不参与路径拼接）。 */
    private static String fileNameOf(String headers) {
        int index = headers.toLowerCase(Locale.ROOT).indexOf("filename=\"");
        if (index < 0) {
            return "upload";
        }
        int quoteStart = headers.indexOf('"', index);
        int quoteEnd = quoteStart < 0 ? -1 : headers.indexOf('"', quoteStart + 1);
        if (quoteEnd <= quoteStart || quoteStart < 0) {
            return "upload";
        }
        String name = headers.substring(quoteStart + 1, quoteEnd);
        // 浏览器按原始 UTF-8 字节发送文件名，此处还原中文，避免页面显示乱码
        String decoded = new String(name.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        return decoded.indexOf('\uFFFD') >= 0 ? name : decoded;
    }

    /** 从 Content-Type 中提取 boundary。 */
    private static String boundaryOf(String contentType) {
        for (String part : contentType.split(";")) {
            String item = part.trim();
            if (item.toLowerCase(Locale.ROOT).startsWith("boundary=")) {
                String value = item.substring("boundary=".length()).trim();
                if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                return value;
            }
        }
        return "";
    }

    private void sendJson(HttpExchange exchange, int status, Object data) throws IOException {
        String json = JsonWriter.write(data);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void writeSse(HttpExchange exchange, String event, String data) {
        try {
            String msg = "event: " + event + "\ndata: " + data.replace("\n", "\\n") + "\n\n";
            exchange.getResponseBody().write(msg.getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
        } catch (IOException ignored) {
            // 客户端断开时忽略
        }
    }

    private Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) {
            return map;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = urlDecode(pair.substring(0, eq));
                String val = urlDecode(pair.substring(eq + 1));
                map.put(key, val);
            }
        }
        return map;
    }

    private String urlDecode(String s) {
        try {
            return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }

    private QuestionReq parseQuestionReq(String json) {
        String sessionId = JsonWriter.getString(json, "sessionId", "s-" + System.currentTimeMillis());
        String userId = JsonWriter.getString(json, "userId", "anonymous");
        String questionText = JsonWriter.getString(json, "questionText", "");
        return new QuestionReq(sessionId, userId, questionText, List.of(), System.currentTimeMillis(), Map.of());
    }

    private FeedbackReq parseFeedbackReq(String json) {
        String msgId = JsonWriter.getString(json, "msgId", "");
        String typeStr = JsonWriter.getString(json, "type", "LIKE");
        Integer rating = JsonWriter.getInt(json, "rating", 1);
        String comment = JsonWriter.getString(json, "comment", null);
        FeedbackType type;
        try {
            type = FeedbackType.valueOf(typeStr);
        } catch (Exception e) {
            type = FeedbackType.LIKE;
        }
        return new FeedbackReq(msgId, type, rating, comment);
    }

    private String answerToJson(AnswerResp resp) {
        return JsonWriter.write(resp);
    }
}
