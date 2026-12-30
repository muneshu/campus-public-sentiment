package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.CrawlSource;
import com.campuswall.qa.domain.repository.CrawlSourceRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 抓取来源文件实现：{@code config/crawl-sources.txt}。
 *
 * <p>一条记录一行、字段以 {@code |} 分隔，UTF-8 / LF / 表头注释；
 * 文件缺失时按空列表处理，首次保存自动创建。保存后定时任务下一次触发即使用新配置。</p>
 */
public class FileCrawlSourceRepository implements CrawlSourceRepository {

    /** 文件候选路径。 */
    private static final List<String> CANDIDATES = List.of(
            "config/crawl-sources.txt",
            "../config/crawl-sources.txt",
            "campus-wall-qa/config/crawl-sources.txt"
    );

    /** 表头注释：说明字段含义与安全约束。 */
    private static final List<String> HEADER = List.of(
            "# 校园墙 AI 问答 · 官网定时抓取来源（管理后台「抓取来源」维护）",
            "# 由 /admin 页面或 /api/admin/sources 接口读写，保存后立即生效，无需重启。",
            "# 格式：编号|名称|URL|分类|正文标记|启用",
            "#   名称：管理端展示名称，同时作为入库知识文档的标题",
            "#   URL：仅允许 cumt.edu.cn 及其子域名，禁止内网与本机地址",
            "#   分类：教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他",
            "#   正文标记：正文从该文字出现处截取，留空表示使用整页正文",
            "#   启用：true / false（false 不参与每日定时抓取）"
    );

    private final Path explicitPath;
    private final AtomicInteger sequence = new AtomicInteger();

    private volatile List<CrawlSource> sources = List.of();
    private volatile Path path;

    public FileCrawlSourceRepository() {
        this(null);
    }

    /**
     * 指定文件路径构造（便于测试与私有部署）。
     *
     * @param explicitPath 来源文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileCrawlSourceRepository(Path explicitPath) {
        this.explicitPath = explicitPath;
    }

    @Override
    public List<CrawlSource> list() {
        if (path == null && sources.isEmpty()) {
            load();
        }
        return sources;
    }

    @Override
    public Optional<CrawlSource> find(String sourceId) {
        String id = sourceId == null ? "" : sourceId.trim();
        if (id.isEmpty()) {
            return Optional.empty();
        }
        for (CrawlSource source : list()) {
            if (source.sourceId().equals(id)) {
                return Optional.of(source);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized CrawlSource save(CrawlSource source) {
        if (source == null) {
            throw new IllegalArgumentException("抓取来源不能为空");
        }
        CrawlSource value = source.normalized();
        if (value.name().isEmpty()) {
            throw new IllegalArgumentException("来源名称不能为空");
        }
        if (value.url().isEmpty()) {
            throw new IllegalArgumentException("来源 URL 不能为空");
        }
        String id = value.sourceId().isEmpty() ? newId() : value.sourceId();
        CrawlSource saved = new CrawlSource(id, value.name(), value.url(), value.category(),
                value.marker(), value.enabled());
        List<CrawlSource> next = new ArrayList<>(list());
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).sourceId().equals(id)) {
                next.set(i, saved);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(saved);
        }
        this.sources = List.copyOf(next);
        persist();
        return saved;
    }

    @Override
    public synchronized boolean remove(String sourceId) {
        if (sourceId == null || sourceId.isBlank()) {
            return false;
        }
        List<CrawlSource> next = new ArrayList<>(list());
        boolean removed = next.removeIf(source -> source.sourceId().equals(sourceId.trim()));
        if (!removed) {
            return false;
        }
        this.sources = List.copyOf(next);
        persist();
        return true;
    }

    /** 文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String source() {
        list();
        Path file = path;
        return file == null ? "EMPTY" : file.toString();
    }

    // ---------------------------------------------------------------- 加载与落盘

    private synchronized void load() {
        if (path != null) {
            return;
        }
        Path file = resolve();
        List<CrawlSource> parsed = new ArrayList<>();
        if (Files.exists(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    CrawlSource source = parse(line);
                    if (source != null) {
                        parsed.add(source);
                    }
                }
            } catch (IOException ex) {
                parsed = new ArrayList<>();
            }
            path = file.toAbsolutePath();
        }
        sources = List.copyOf(parsed);
    }

    /** 解析一行：编号|名称|URL|分类|正文标记|启用。 */
    private static CrawlSource parse(String line) {
        String text = line == null ? "" : line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return null;
        }
        List<String> fields = RecordCodec.split(text);
        if (fields.size() < 6) {
            return null;
        }
        String id = fields.get(0).trim();
        String name = fields.get(1).trim();
        String url = fields.get(2).trim();
        if (id.isEmpty() || name.isEmpty() || url.isEmpty()) {
            return null;
        }
        return new CrawlSource(id, name, url,
                fields.get(3).trim().isEmpty() ? CrawlSource.DEFAULT_CATEGORY : fields.get(3).trim(),
                fields.get(4).trim(), Boolean.parseBoolean(fields.get(5).trim()));
    }

    /** 回写文件（UTF-8、LF、表头注释）。 */
    private void persist() {
        Path file = path != null ? path : resolve();
        path = file.toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : HEADER) {
            sb.append(line).append('\n');
        }
        for (CrawlSource source : sources) {
            sb.append(source.sourceId()).append('|')
                    .append(RecordCodec.escape(source.name())).append('|')
                    .append(RecordCodec.escape(source.url())).append('|')
                    .append(source.category()).append('|')
                    .append(RecordCodec.escape(source.marker())).append('|')
                    .append(source.enabled()).append('\n');
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("抓取来源写入失败：" + file, ex);
        }
    }

    /** 定位文件：显式路径 → 系统属性 → 环境变量 → 候选路径。 */
    private Path resolve() {
        if (explicitPath != null) {
            return explicitPath;
        }
        String configured = System.getProperty("qa.sources.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_SOURCES_FILE");
        }
        if (configured != null && !configured.isEmpty()) {
            return Paths.get(configured);
        }
        for (String candidate : CANDIDATES) {
            Path file = Paths.get(candidate);
            if (Files.exists(file)) {
                return file;
            }
        }
        return Paths.get(CANDIDATES.get(0));
    }

    private String newId() {
        return "src-" + Long.toString(System.currentTimeMillis(), 36) + "-" + sequence.incrementAndGet();
    }
}
