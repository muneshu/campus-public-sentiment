package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.repository.RuleRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 违禁词库的文件实现（{@code config/banned-words.txt}）。
 *
 * <p>面向管理端可视化维护：一条词条一行，字段以 {@code |} 分隔，
 * 保存后替换内存快照并回写文件，问答主链路下一次审核即生效，无需重启。</p>
 *
 * <p>文件缺失时词库为空；首次保存会自动创建文件（含表头注释）。
 * 词条以「词条内容」作为业务主键，重命名时按旧词条定位、按新词条落库。</p>
 */
public class FileRuleRepository implements RuleRepository {

    /** 词库文件候选路径，按顺序探测，适配多目录结构。 */
    private static final List<String> CANDIDATE_PATHS = List.of(
            "config/banned-words.txt",
            "../config/banned-words.txt",
            "campus-wall-qa/config/banned-words.txt"
    );

    /** 文件表头，保证人工打开文件时可直接理解字段含义。 */
    private static final List<String> HEADER = List.of(
            "# 校园墙 AI 问答 · 违禁词库（管理后台可视化维护）",
            "# 由 /admin 页面或 /api/admin/rules 接口读写，保存后立即生效，无需重启。",
            "# 格式：词条|分类|处置动作|严重级别|启用",
            "#   处置动作：block 拦截 / review 转人工",
            "#   严重级别：high / medium / low（对应风险分 55 / 25 / 10）",
            "#   启用：true / false"
    );

    private final Path explicitPath;
    private volatile List<SensitiveRule> rules = List.of();
    private volatile Path loadedPath;

    public FileRuleRepository() {
        this(null);
    }

    /**
     * 指定词库文件构造（便于测试与私有部署）。
     *
     * @param rulesPath 词库文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileRuleRepository(Path rulesPath) {
        this.explicitPath = rulesPath;
    }

    @Override
    public List<String> matchSensitiveWords(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        for (SensitiveRule rule : list()) {
            if (rule.enabled() && rule.word() != null && !rule.word().isEmpty() && text.contains(rule.word())) {
                hits.add(rule.word());
            }
        }
        return hits;
    }

    @Override
    public int hotUpdate(List<SensitiveRule> rules) {
        synchronized (this) {
            Map<String, SensitiveRule> next = new LinkedHashMap<>();
            for (SensitiveRule rule : rules == null ? List.<SensitiveRule>of() : rules) {
                SensitiveRule normalized = normalize(rule, rule.ruleId());
                next.put(normalized.ruleId(), normalized);
            }
            this.rules = List.copyOf(next.values());
            persist();
            return this.rules.size();
        }
    }

    @Override
    public List<SensitiveRule> list() {
        if (loadedPath == null && rules.isEmpty()) {
            load();
        }
        return rules;
    }

    @Override
    public SensitiveRule save(SensitiveRule rule) {
        if (rule == null || rule.word() == null || rule.word().isBlank()) {
            throw new IllegalArgumentException("词条内容不能为空");
        }
        synchronized (this) {
            Map<String, SensitiveRule> next = new LinkedHashMap<>();
            for (SensitiveRule existing : list()) {
                next.put(existing.ruleId(), existing);
            }
            String word = rule.word().trim();
            String key = rule.ruleId() == null || rule.ruleId().isBlank() ? "" : rule.ruleId().trim();
            for (SensitiveRule existing : next.values()) {
                if (!existing.word().equals(word)) {
                    continue;
                }
                // 新增时同名词条直接拒绝；编辑时允许改处置动作，但不允许改成别的已有词条
                if (key.isEmpty() || !existing.ruleId().equals(key)) {
                    throw new IllegalArgumentException("词条已存在：" + word);
                }
            }
            if (!key.isEmpty()) {
                next.remove(key);
            }
            SensitiveRule saved = normalize(rule, word);
            next.put(saved.ruleId(), saved);
            this.rules = List.copyOf(next.values());
            persist();
            return saved;
        }
    }

    @Override
    public boolean remove(String ruleId) {
        if (ruleId == null || ruleId.isBlank()) {
            return false;
        }
        synchronized (this) {
            Map<String, SensitiveRule> next = new LinkedHashMap<>();
            for (SensitiveRule existing : list()) {
                next.put(existing.ruleId(), existing);
            }
            if (next.remove(ruleId.trim()) == null) {
                return false;
            }
            this.rules = List.copyOf(next.values());
            persist();
            return true;
        }
    }

    /** 当前词库文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String source() {
        list();
        Path path = loadedPath;
        return path == null ? "EMPTY" : path.toString();
    }

    /** 词库文件路径（保存时使用），按显式路径 → 系统属性 → 环境变量 → 候选路径定位。 */
    private Path resolve() {
        if (explicitPath != null) {
            return explicitPath;
        }
        String configured = System.getProperty("qa.banned.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_BANNED_FILE");
        }
        if (configured != null && !configured.isEmpty()) {
            return Paths.get(configured);
        }
        for (String candidate : CANDIDATE_PATHS) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        return Paths.get(CANDIDATE_PATHS.get(0));
    }

    /** 首次访问时加载词库文件；文件缺失时按空词库处理，不阻断问答链路。 */
    private synchronized void load() {
        if (loadedPath != null) {
            return;
        }
        Path path = resolve();
        List<SensitiveRule> parsed = new ArrayList<>();
        if (Files.exists(path)) {
            try {
                for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    SensitiveRule rule = parse(line);
                    if (rule != null) {
                        parsed.add(rule);
                    }
                }
            } catch (IOException ex) {
                parsed = new ArrayList<>();
            }
            loadedPath = path.toAbsolutePath();
        }
        rules = List.copyOf(parsed);
    }

    /** 解析一行词条：词条|分类|处置动作|严重级别|启用。 */
    private static SensitiveRule parse(String line) {
        String text = line == null ? "" : line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return null;
        }
        String[] fields = text.split("\\|", 5);
        if (fields.length < 5) {
            return null;
        }
        String word = fields[0].trim();
        if (word.isEmpty()) {
            return null;
        }
        return normalize(new SensitiveRule(word, word, fields[1].trim(), fields[2].trim(),
                fields[3].trim(), Boolean.parseBoolean(fields[4].trim())), word);
    }

    /** 字段归一化与校验：动作仅接受 block / review，级别仅接受 high / medium / low。 */
    private static SensitiveRule normalize(SensitiveRule rule, String ruleId) {
        String word = rule.word() == null ? "" : rule.word().trim();
        if (word.isEmpty()) {
            throw new IllegalArgumentException("词条内容不能为空");
        }
        String action = "review".equalsIgnoreCase(rule.action()) ? "review" : "block";
        String severity = rule.severity() == null ? "" : rule.severity().toLowerCase();
        if (!"high".equals(severity) && !"medium".equals(severity) && !"low".equals(severity)) {
            severity = "medium";
        }
        String category = rule.category() == null || rule.category().isBlank() ? "其他" : rule.category().trim();
        String id = ruleId == null || ruleId.isBlank() ? word : ruleId.trim();
        return new SensitiveRule(id, word, category, action, severity, rule.enabled());
    }

    /** 回写词库文件（UTF-8、LF、表头注释），失败时抛出 IllegalStateException。 */
    private void persist() {
        Path path = loadedPath != null ? loadedPath : resolve().toAbsolutePath();
        loadedPath = path;
        StringBuilder sb = new StringBuilder();
        for (String line : HEADER) {
            sb.append(line).append('\n');
        }
        for (SensitiveRule rule : rules) {
            sb.append(rule.word()).append('|')
                    .append(rule.category()).append('|')
                    .append(rule.action()).append('|')
                    .append(rule.severity()).append('|')
                    .append(rule.enabled()).append('\n');
        }
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("违禁词库写入失败：" + path, ex);
        }
    }
}
