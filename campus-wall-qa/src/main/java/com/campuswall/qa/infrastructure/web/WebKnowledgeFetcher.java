package com.campuswall.qa.infrastructure.web;

import com.campuswall.qa.api.contract.IPageFetcher;
import com.campuswall.qa.api.contract.IWebKnowledge;
import com.campuswall.qa.domain.model.Chunk;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 联网知识抓取（零第三方依赖）：从学校官网等权威页面抓取正文，按问题相关性挑选段落。
 *
 * <p>知识库未命中时由问答编排调用，用于回答“师生规模 / 占地面积 / 馆藏”等统计类问题。
 * 抓取结果带 30 分钟缓存与超时保护，网络异常时返回空列表，由上层回退通用作答或拒答。</p>
 */
public class WebKnowledgeFetcher implements IWebKnowledge, IPageFetcher {

    /** 默认抓取源：学校简介与基本数据（含在校生、教职工、占地等权威口径）。 */
    private static final List<Source> DEFAULT_SOURCES = List.of(
            new Source("中国矿业大学 · 学校简介", "https://www.cumt.edu.cn/xxgk/xxjj.htm"),
            new Source("中国矿业大学 · 基本数据", "https://www.cumt.edu.cn/xxgk/jbsj2.htm"));
    /** 页面缓存有效期（毫秒）。 */
    private static final long CACHE_TTL_MS = 30 * 60 * 1000L;
    /** 单页最多返回的段落数。 */
    private static final int MAX_SNIPPETS = 3;
    /** 段落最短长度（过滤导航等碎片）。 */
    private static final int MIN_PARAGRAPH = 60;
    /** 段落最长长度（超长截断，控制 Prompt 体积）。 */
    private static final int MAX_PARAGRAPH = 600;
    /** 问题关键词到页面用词的扩展表，解决“师生 / 在校生”等同义表述。 */
    private static final Map<String, List<String>> EXPANSIONS = Map.ofEntries(
            Map.entry("师生", List.of("学生", "教职工", "在校")),
            Map.entry("学生", List.of("在校", "本科生", "研究生")),
            Map.entry("人数", List.of("在校", "学生", "教职工")),
            Map.entry("规模", List.of("在校", "学生", "教职工")),
            Map.entry("多少", List.of("余人", "在校", "学生")),
            Map.entry("面积", List.of("占地", "亩", "平方米")),
            Map.entry("占地", List.of("面积", "亩")),
            Map.entry("老师", List.of("教职工", "专任教师")),
            Map.entry("教师", List.of("教职工", "专任教师")),
            Map.entry("藏书", List.of("馆藏", "图书")),
            Map.entry("专业", List.of("本科专业", "学院")));

    private final HttpClient httpClient;
    private final List<Source> sources;
    private final Map<String, CachedPage> cache = new ConcurrentHashMap<>();

    public WebKnowledgeFetcher() {
        this(sourcesFromConfig(), HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build());
    }

    /**
     * 可注入抓取源与 HTTP 客户端（便于测试与私有部署）。
     *
     * @param sources    抓取源
     * @param httpClient HTTP 客户端
     */
    public WebKnowledgeFetcher(List<Source> sources, HttpClient httpClient) {
        this.sources = sources == null || sources.isEmpty() ? DEFAULT_SOURCES : sources;
        this.httpClient = httpClient;
    }

    @Override
    public List<Chunk> lookup(String question) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        List<String> hints = hints(question);
        Set<String> questionGrams = bigrams(question);
        List<Scored> scored = new ArrayList<>();
        for (Map.Entry<Source, String> page : pages().entrySet()) {
            String text = page.getValue();
            if (text.isEmpty()) {
                continue;
            }
            for (String paragraph : paragraphs(text)) {
                double score = similarity(hints, questionGrams, paragraph);
                if (score > 0) {
                    scored.add(new Scored(page.getKey(), paragraph, score));
                }
            }
        }
        if (scored.isEmpty()) {
            return List.of();
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<Chunk> chunks = new ArrayList<>();
        int index = 0;
        for (Scored item : scored) {
            if (chunks.size() >= MAX_SNIPPETS) {
                break;
            }
            index++;
            String id = "web-" + index;
            Chunk chunk = new Chunk(id, item.source().url(), item.text(), (float) item.score());
            chunk.setTitle(item.source().title());
            chunk.setSourceUrl(item.source().url());
            chunk.setSourceType("WEB");
            chunks.add(chunk);
        }
        return chunks;
    }

    /**
     * 抓取整页正文（B4 定时抓取复用）：复用同一份 30 分钟缓存与清洗规则。
     *
     * @param url 页面地址
     * @return 纯文本正文；失败返回空串
     */
    @Override
    public String fetchText(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        return pageText(url);
    }

    /** 并行抓取所有来源页面（缓存命中时瞬时），单页失败不影响其它来源。 */
    private Map<Source, String> pages() {
        Map<Source, String> result = new LinkedHashMap<>();
        List<CompletableFuture<Map.Entry<Source, String>>> tasks = new ArrayList<>();
        for (Source source : sources) {
            tasks.add(CompletableFuture.supplyAsync(() -> Map.entry(source, pageText(source.url()))));
        }
        for (CompletableFuture<Map.Entry<Source, String>> task : tasks) {
            try {
                Map.Entry<Source, String> entry = task.join();
                result.put(entry.getKey(), entry.getValue());
            } catch (RuntimeException ex) {
                // 单个来源失败：忽略该来源，继续使用其它资料
            }
        }
        return result;
    }

    /** 页面正文（带 30 分钟缓存）；失败返回空串。 */
    private String pageText(String url) {
        CachedPage cached = cache.get(url);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.loadedAt() < CACHE_TTL_MS) {
            return cached.text();
        }
        String text = fetch(url);
        if (!text.isEmpty()) {
            cache.put(url, new CachedPage(text, now));
        }
        return text;
    }

    /** 抓取并解析网页为纯文本（去脚本 / 样式 / 标签 / 实体）。 */
    private String fetch(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(12))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) CampusWallQaBot/1.0")
                .header("Accept", "text/html,application/xhtml+xml")
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                return "";
            }
            return htmlToText(decode(response.body()));
        } catch (IOException ex) {
            return "";
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "";
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /** 解码：优先 UTF-8，乱码比例高时回退 GB18030（部分高校站点仍为 GBK）。 */
    private static String decode(byte[] body) {
        String utf8 = new String(body, StandardCharsets.UTF_8);
        int bad = 0;
        for (int i = 0; i < utf8.length(); i++) {
            if (utf8.charAt(i) == '\uFFFD') {
                bad++;
            }
        }
        if (bad > 8 && bad > utf8.length() / 200) {
            return new String(body, java.nio.charset.Charset.forName("GB18030"));
        }
        return utf8;
    }

    /** HTML 转纯文本。 */
    private static String htmlToText(String html) {
        String text = html.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?s)<!--.*?-->", " ");
        text = text.replaceAll("(?i)<br\\s*/?>", " ").replaceAll("(?i)</p>", "。")
                .replaceAll("<[^>]+>", " ");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&emsp;", " ").replace("&mdash;", "—");
        return text.replace("\uFEFF", "").replaceAll("[\\t\\x0B\\f\\r\\n]", " ")
                .replaceAll(" {2,}", " ").trim();
    }

    /** 按句切分并合并为 80~600 字的段落，过滤导航碎片。 */
    private static List<String> paragraphs(String text) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String sentence : text.split("(?<=[。！？；])")) {
            String piece = sentence.trim();
            if (piece.isEmpty()) {
                continue;
            }
            if (current.length() + piece.length() > MAX_PARAGRAPH && current.length() >= MIN_PARAGRAPH) {
                if (meaningful(current.toString())) {
                    result.add(current.toString());
                }
                current.setLength(0);
            }
            current.append(piece);
            if (current.length() >= MAX_PARAGRAPH) {
                if (meaningful(current.toString())) {
                    result.add(current.toString());
                }
                current.setLength(0);
            }
        }
        if (current.length() >= MIN_PARAGRAPH && meaningful(current.toString())) {
            result.add(current.toString());
        }
        return result;
    }

    /**
     * 段落有效性：过滤导航等词条堆叠。导航文本重复度高（唯一汉字占比低）且缺少完整句，
     * 这类内容虽命中关键词却无法提供有效信息，进入 Prompt 只会污染回答。
     */
    private static boolean meaningful(String paragraph) {
        String compact = paragraph.replace(" ", "").replace("\u3000", "");
        if (compact.length() < MIN_PARAGRAPH) {
            return false;
        }
        Set<Character> unique = new HashSet<>();
        for (int i = 0; i < compact.length(); i++) {
            unique.add(compact.charAt(i));
        }
        return unique.size() * 1.0 / compact.length() >= 0.22;
    }

    /** 问题关键词扩展：原词 + 同义扩展词，用于匹配页面用词。 */
    private static List<String> hints(String question) {
        List<String> hints = new ArrayList<>();
        hints.add(question);
        for (Map.Entry<String, List<String>> entry : EXPANSIONS.entrySet()) {
            if (question.contains(entry.getKey())) {
                hints.addAll(entry.getValue());
            }
        }
        return hints;
    }

    /** 相关性打分：扩展词命中加权 + 问题二元组重合度，归一化到 0.55~0.92。 */
    private static double similarity(List<String> hints, Set<String> questionGrams, String paragraph) {
        double score = 0;
        for (int i = 1; i < hints.size(); i++) {
            if (paragraph.contains(hints.get(i))) {
                score += 0.30;
            }
        }
        if (!questionGrams.isEmpty()) {
            int hit = 0;
            for (String gram : questionGrams) {
                if (paragraph.contains(gram)) {
                    hit++;
                }
            }
            score += 0.5 * hit / questionGrams.size();
        }
        // 统计数据段落（含数字 / 余 / 百分比）优先于导航类文本
        if (containsDigit(paragraph)) {
            score += 0.25;
        }
        if (paragraph.contains("余") || paragraph.contains("%")) {
            score += 0.10;
        }
        if (score <= 0) {
            return 0;
        }
        return Math.min(0.95, 0.55 + score);
    }

    private static boolean containsDigit(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** 中文二元组（用于计算问题与段落的字面重合）。 */
    private static Set<String> bigrams(String text) {
        Set<String> grams = new HashSet<>();
        String clean = text.replaceAll("[\\s　，。？！、,.?!:：;；\"'（）()\\[\\]]", "");
        for (int i = 0; i + 1 < clean.length(); i++) {
            grams.add(clean.substring(i, i + 2));
        }
        return grams;
    }

    /** 抓取源：系统属性 qa.web.sources 可覆盖，格式 标题|URL,标题|URL 或 仅 URL。 */
    private static List<Source> sourcesFromConfig() {
        String configured = System.getProperty("qa.web.sources");
        if (configured == null || configured.isBlank()) {
            return DEFAULT_SOURCES;
        }
        Map<String, Source> parsed = new LinkedHashMap<>();
        for (String item : configured.split(",")) {
            String entry = item.trim();
            if (entry.isEmpty()) {
                continue;
            }
            int bar = entry.indexOf('|');
            if (bar > 0 && bar < entry.length() - 1) {
                parsed.put(entry, new Source(entry.substring(0, bar).trim(), entry.substring(bar + 1).trim()));
            } else {
                parsed.put(entry, new Source("网络资料", entry));
            }
        }
        return new ArrayList<>(parsed.values());
    }

    /** 抓取源（标题 + 地址）。 */
    public record Source(String title, String url) {
    }

    /** 缓存页面文本。 */
    private record CachedPage(String text, long loadedAt) {
    }

    /** 打分后的段落。 */
    private record Scored(Source source, String text, double score) {
    }
}
