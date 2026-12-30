package com.campuswall.qa.application.crawl;

import com.campuswall.qa.api.contract.IPageFetcher;
import com.campuswall.qa.application.knowledge.KnowledgeManageService;
import com.campuswall.qa.domain.model.CrawlSource;
import com.campuswall.qa.domain.model.CrawlState;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.repository.CrawlSourceRepository;
import com.campuswall.qa.domain.repository.CrawlStateRepository;
import com.campuswall.qa.domain.repository.OperationLogRepository;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 官网定时抓取（B4）：来源维护、抓取、去重与知识入库。
 *
 * <p>安全：仅允许 {@code cumt.edu.cn} 及其子域名，禁止内网与本机地址（SSRF 防护）。
 * 抓取正文复用联网检索的清洗逻辑，计算 SHA-256 与上次比对，无变化跳过；
 * 有变化时更新 {@code sourceType=file} 的知识文档并重建索引。失败重试 1 次，
 * 连续失败 3 次在管理端标红，每次抓取写入 {@code CRAWL_RUN} 管理日志。</p>
 */
public class CrawlService {

    /** 单页入库正文字数上限：避免整站导航等噪声把索引撑爆。 */
    private static final int MAX_CONTENT_LENGTH = 20000;
    /** 串行抓取的最小间隔（毫秒）。 */
    private static final long INTERVAL_MILLIS = 2000L;
    /** 允许抓取的站点主域（含子域）。 */
    private static final String ALLOWED_DOMAIN = "cumt.edu.cn";
    /** 抓取时间展示格式。 */
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private CrawlSourceRepository sourceRepository;
    private CrawlStateRepository stateRepository;
    private IPageFetcher pageFetcher;
    private KnowledgeManageService knowledgeManageService;
    private OperationLogRepository operationLogRepository;

    // ---------------------------------------------------------------- 来源维护

    /** 全量抓取来源。 */
    public List<CrawlSource> listSources() {
        return sourceRepository == null ? List.of() : sourceRepository.list();
    }

    /** 按来源标识查询。 */
    public Optional<CrawlSource> findSource(String sourceId) {
        return sourceRepository == null ? Optional.empty() : sourceRepository.find(sourceId);
    }

    /**
     * 新增或更新来源：校验名称、URL 白名单与重复地址，sourceId 留空时按 URL 生成。
     *
     * @throws IllegalArgumentException 名称为空、URL 非法或与已有来源重复
     */
    public CrawlSource saveSource(CrawlSource source) {
        if (sourceRepository == null) {
            throw new IllegalStateException("抓取来源仓储未装配");
        }
        CrawlSource value = source == null
                ? new CrawlSource("", "", "", CrawlSource.DEFAULT_CATEGORY, "", true) : source.normalized();
        if (value.name().isEmpty()) {
            throw new IllegalArgumentException("来源名称不能为空");
        }
        if (value.url().isEmpty()) {
            throw new IllegalArgumentException("来源 URL 不能为空");
        }
        assertAllowedUrl(value.url());
        String id = value.sourceId().isEmpty() ? "src-" + hashPrefix(value.url(), 8) : value.sourceId();
        for (CrawlSource existing : listSources()) {
            if (existing.sourceId().equals(id)) {
                continue;
            }
            if (existing.url().equalsIgnoreCase(value.url())) {
                throw new IllegalArgumentException("该 URL 已存在：" + value.url());
            }
        }
        return sourceRepository.save(new CrawlSource(id, value.name(), value.url(),
                value.category(), value.marker(), value.enabled()));
    }

    /** 删除来源。 */
    public boolean removeSource(String sourceId) {
        return sourceRepository != null && sourceRepository.remove(sourceId);
    }

    /**
     * 校验抓取地址：仅 http / https，且必须是 {@code cumt.edu.cn} 或其子域名。
     *
     * @throws IllegalArgumentException 协议不支持、缺少域名、非校内域名或指向内网
     */
    public static void assertAllowedUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("来源 URL 格式不正确：" + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("来源 URL 仅支持 http / https：" + url);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) {
            throw new IllegalArgumentException("来源 URL 缺少域名：" + url);
        }
        if (isIpLiteral(host) || "localhost".equals(host)) {
            throw new IllegalArgumentException("禁止抓取内网或本机地址：" + host);
        }
        if (!host.equals(ALLOWED_DOMAIN) && !host.endsWith("." + ALLOWED_DOMAIN)) {
            throw new IllegalArgumentException("仅允许抓取 " + ALLOWED_DOMAIN + " 及其子域名：" + host);
        }
    }

    // ---------------------------------------------------------------- 抓取

    /**
     * 抓取单个来源。
     *
     * @param sourceId 来源标识
     * @return 抓取结果视图；来源不存在时返回 empty
     */
    public Optional<Map<String, Object>> crawl(String sourceId) {
        return findSource(sourceId).map(this::doCrawl);
    }

    /** 抓取全部启用来源（串行，间隔 ≥ 2 秒）。 */
    public List<Map<String, Object>> crawlAll() {
        List<CrawlSource> enabled = new ArrayList<>();
        for (CrawlSource source : listSources()) {
            if (source.enabled()) {
                enabled.add(source);
            }
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (int i = 0; i < enabled.size(); i++) {
            if (i > 0) {
                pauseBetweenSources();
            }
            results.add(doCrawl(enabled.get(i)));
        }
        return results;
    }

    /** 执行抓取：取正文 → 哈希比对 → 更新知识文档 / 跳过 / 记失败。 */
    private Map<String, Object> doCrawl(CrawlSource source) {
        CrawlState previous = stateRepository == null
                ? CrawlState.empty(source.sourceId())
                : stateRepository.find(source.sourceId()).orElse(CrawlState.empty(source.sourceId()));
        String now = LocalDateTime.now().format(TIME_FORMAT);
        try {
            String text = fetchWithRetry(source);
            String body = limit(applyMarker(text, source.marker()));
            if (body.isBlank()) {
                throw new IllegalStateException("正文为空，请检查正文标记或页面结构");
            }
            String hash = sha256(body);
            if (hash.equals(previous.contentHash())) {
                saveState(new CrawlState(source.sourceId(), now, CrawlState.STATUS_SKIP, 0, hash));
                record(source, "内容无变化，跳过更新");
                return view(source, CrawlState.STATUS_SKIP, "内容无变化，已跳过", 0);
            }
            if (knowledgeManageService == null) {
                throw new IllegalStateException("知识库服务未装配");
            }
            KnowledgeEntry saved = knowledgeManageService.saveDoc(new KnowledgeEntry(docIdOf(source.url()),
                    source.name(), source.category(), KnowledgeEntry.TYPE_FILE, "官网抓取",
                    source.url(), body, "", true));
            saveState(new CrawlState(source.sourceId(), now, CrawlState.STATUS_OK, 0, hash));
            record(source, "已更新知识文档 " + saved.docId() + "（正文 " + body.length() + " 字）");
            return view(source, CrawlState.STATUS_OK, "已更新知识文档并重建索引", body.length());
        } catch (RuntimeException ex) {
            int fails = previous.failCount() + 1;
            saveState(new CrawlState(source.sourceId(), now, CrawlState.STATUS_FAIL, fails, previous.contentHash()));
            String message = "抓取失败：" + messageOf(ex)
                    + (fails >= CrawlState.ALERT_FAILURES ? "（连续失败 " + fails + " 次，请检查页面结构或正文标记）" : "");
            record(source, message);
            return view(source, CrawlState.STATUS_FAIL, message, 0);
        }
    }

    /** 抓取正文（失败重试 1 次）；空正文按失败处理，便于统计连续失败次数。 */
    private String fetchWithRetry(CrawlSource source) {
        IPageFetcher fetcher = pageFetcher;
        if (fetcher == null) {
            throw new IllegalStateException("联网抓取未启用");
        }
        RuntimeException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String text = fetcher.fetchText(source.url());
                if (text == null || text.isBlank()) {
                    throw new IllegalStateException("页面无正文返回");
                }
                return text;
            } catch (RuntimeException ex) {
                last = ex;
            }
        }
        if (last != null) {
            throw last;
        }
        throw new IllegalStateException("页面无正文返回");
    }

    /** 正文标记：命中时从标记处截取，未命中则保留整页正文。 */
    private static String applyMarker(String text, String marker) {
        String value = marker == null ? "" : marker.trim();
        if (value.isEmpty()) {
            return text;
        }
        int index = text.indexOf(value);
        return index < 0 ? text : text.substring(index);
    }

    /** 正文长度截断。 */
    private static String limit(String text) {
        String value = text == null ? "" : text.trim();
        return value.length() <= MAX_CONTENT_LENGTH ? value : value.substring(0, MAX_CONTENT_LENGTH);
    }

    private void pauseBetweenSources() {
        try {
            Thread.sleep(INTERVAL_MILLIS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void saveState(CrawlState state) {
        if (stateRepository != null) {
            stateRepository.save(state);
        }
    }

    /** 写入 {@code CRAWL_RUN} 管理日志（未装配日志仓储时静默跳过）。 */
    private void record(CrawlSource source, String result) {
        if (operationLogRepository != null) {
            operationLogRepository.append(OperationLog.admin("CRAWL_RUN", source.name(), result));
        }
    }

    // ---------------------------------------------------------------- 视图

    /** 来源视图：配置字段 + 最近抓取状态，供管理页直接渲染。 */
    public Map<String, Object> sourceView(CrawlSource source) {
        CrawlState state = stateRepository == null
                ? CrawlState.empty(source.sourceId())
                : stateRepository.find(source.sourceId()).orElse(CrawlState.empty(source.sourceId()));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("sourceId", source.sourceId());
        view.put("name", source.name());
        view.put("url", source.url());
        view.put("category", source.category());
        view.put("marker", source.marker());
        view.put("enabled", source.enabled());
        view.put("lastCrawledAt", state.lastCrawledAt());
        view.put("lastStatus", state.status());
        view.put("failCount", state.failCount());
        view.put("alert", state.alerted());
        return view;
    }

    /** 来源汇总：总数 / 启用数 / 告警数 + 明细列表。 */
    public Map<String, Object> sourceSummary() {
        List<Map<String, Object>> items = new ArrayList<>();
        int enabled = 0;
        int alert = 0;
        for (CrawlSource source : listSources()) {
            Map<String, Object> view = sourceView(source);
            items.add(view);
            if (source.enabled()) {
                enabled++;
            }
            if (Boolean.TRUE.equals(view.get("alert"))) {
                alert++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", items.size());
        summary.put("enabled", enabled);
        summary.put("alert", alert);
        summary.put("items", items);
        return summary;
    }

    /** 单次抓取结果视图。 */
    private Map<String, Object> view(CrawlSource source, String status, String message, int charCount) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("sourceId", source.sourceId());
        view.put("name", source.name());
        view.put("url", source.url());
        view.put("status", status);
        view.put("message", message);
        view.put("charCount", charCount);
        view.put("changed", CrawlState.STATUS_OK.equals(status));
        return view;
    }

    // ---------------------------------------------------------------- 工具

    /** 知识文档标识：按来源 URL 稳定生成，重复抓取更新同一份文档。 */
    private static String docIdOf(String url) {
        return "crawl-" + hashPrefix(url, 10);
    }

    /** SHA-256 前若干位，用于稳定标识与哈希比对。 */
    private static String hashPrefix(String text, int length) {
        String hash = sha256(text == null ? "" : text);
        return hash.length() <= length ? hash : hash.substring(0, length);
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static String messageOf(RuntimeException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    /** 是否为 IPv4 字面量（内网探测的一种形式）。 */
    private static boolean isIpLiteral(String host) {
        return host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    public void setSourceRepository(CrawlSourceRepository sourceRepository) {
        this.sourceRepository = sourceRepository;
    }

    public void setStateRepository(CrawlStateRepository stateRepository) {
        this.stateRepository = stateRepository;
    }

    public void setPageFetcher(IPageFetcher pageFetcher) {
        this.pageFetcher = pageFetcher;
    }

    public void setKnowledgeManageService(KnowledgeManageService knowledgeManageService) {
        this.knowledgeManageService = knowledgeManageService;
    }

    public void setOperationLogRepository(OperationLogRepository operationLogRepository) {
        this.operationLogRepository = operationLogRepository;
    }
}
