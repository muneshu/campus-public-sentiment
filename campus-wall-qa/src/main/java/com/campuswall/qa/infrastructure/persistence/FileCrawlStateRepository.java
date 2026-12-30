package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.CrawlState;
import com.campuswall.qa.domain.repository.CrawlStateRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 抓取状态文件实现：{@code config/crawl-state.txt}。
 *
 * <p>记录每个来源的最近抓取时间、结果、连续失败次数与内容哈希，仅由抓取任务维护；
 * 文件缺失时按「从未抓取」处理，首次抓取后自动创建。</p>
 */
public class FileCrawlStateRepository implements CrawlStateRepository {

    /** 文件候选路径。 */
    private static final List<String> CANDIDATES = List.of(
            "config/crawl-state.txt",
            "../config/crawl-state.txt",
            "campus-wall-qa/config/crawl-state.txt"
    );

    /** 表头注释。 */
    private static final List<String> HEADER = List.of(
            "# 校园墙 AI 问答 · 官网抓取状态（抓取任务自动维护，勿手工编辑）",
            "# 格式：编号|最近抓取时间|结果|连续失败次数|内容哈希",
            "#   结果：OK 已更新 / SKIP 无变化 / FAIL 失败",
            "#   连续失败 3 次时管理端「抓取来源」页标红提醒"
    );

    private final Path explicitPath;
    private volatile List<CrawlState> states = List.of();
    private volatile Path path;

    public FileCrawlStateRepository() {
        this(null);
    }

    /**
     * 指定文件路径构造（便于测试与私有部署）。
     *
     * @param explicitPath 状态文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileCrawlStateRepository(Path explicitPath) {
        this.explicitPath = explicitPath;
    }

    @Override
    public Optional<CrawlState> find(String sourceId) {
        String id = sourceId == null ? "" : sourceId.trim();
        if (id.isEmpty()) {
            return Optional.empty();
        }
        for (CrawlState state : list()) {
            if (state.sourceId().equals(id)) {
                return Optional.of(state);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized void save(CrawlState state) {
        if (state == null || state.sourceId() == null || state.sourceId().isBlank()) {
            throw new IllegalArgumentException("抓取状态缺少来源标识");
        }
        CrawlState value = new CrawlState(state.sourceId().trim(), nullToEmpty(state.lastCrawledAt()),
                nullToEmpty(state.status()), state.failCount(), nullToEmpty(state.contentHash()));
        List<CrawlState> next = new ArrayList<>(list());
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).sourceId().equals(value.sourceId())) {
                next.set(i, value);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(value);
        }
        this.states = List.copyOf(next);
        persist();
    }

    @Override
    public List<CrawlState> list() {
        if (path == null && states.isEmpty()) {
            load();
        }
        return states;
    }

    /** 文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String source() {
        list();
        Path file = path;
        return file == null ? "EMPTY" : file.toString();
    }

    private synchronized void load() {
        if (path != null) {
            return;
        }
        Path file = resolve();
        List<CrawlState> parsed = new ArrayList<>();
        if (Files.exists(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    CrawlState state = parse(line);
                    if (state != null) {
                        parsed.add(state);
                    }
                }
            } catch (IOException ex) {
                parsed = new ArrayList<>();
            }
            path = file.toAbsolutePath();
        }
        states = List.copyOf(parsed);
    }

    /** 解析一行：编号|最近抓取时间|结果|连续失败次数|内容哈希。 */
    private static CrawlState parse(String line) {
        String text = line == null ? "" : line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return null;
        }
        List<String> fields = RecordCodec.split(text);
        if (fields.size() < 4) {
            return null;
        }
        String id = fields.get(0).trim();
        if (id.isEmpty()) {
            return null;
        }
        int failCount;
        try {
            failCount = Integer.parseInt(fields.get(3).trim());
        } catch (NumberFormatException ex) {
            failCount = 0;
        }
        String hash = fields.size() > 4 ? fields.get(4).trim() : "";
        return new CrawlState(id, fields.get(1).trim(), fields.get(2).trim(), failCount, hash);
    }

    /** 回写文件（UTF-8、LF、表头注释）。 */
    private void persist() {
        Path file = path != null ? path : resolve();
        path = file.toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : HEADER) {
            sb.append(line).append('\n');
        }
        for (CrawlState state : states) {
            sb.append(state.sourceId()).append('|')
                    .append(state.lastCrawledAt()).append('|')
                    .append(state.status()).append('|')
                    .append(state.failCount()).append('|')
                    .append(state.contentHash()).append('\n');
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("抓取状态写入失败：" + file, ex);
        }
    }

    private Path resolve() {
        if (explicitPath != null) {
            return explicitPath;
        }
        String configured = System.getProperty("qa.crawl.state.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_CRAWL_STATE_FILE");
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

    private static String nullToEmpty(String text) {
        return text == null ? "" : text.trim();
    }
}
