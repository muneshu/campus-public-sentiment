package com.campuswall.qa.infrastructure.rules;

import com.campuswall.qa.api.contract.FaqAnswer;
import com.campuswall.qa.api.contract.IStrongRules;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.repository.KnowledgeRepository;
import com.campuswall.qa.domain.repository.RuleRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 问答强规则库（{@code config/qa-rules.txt}）。
 *
 * <p>承载三类强规则：</p>
 * <ul>
 *   <li><b>审核强规则</b> —— 精确 / 正则 / 同义词匹配，命中即 block（拦截）或 review（转人工），
 *       并支持白名单压制误杀；</li>
 *   <li><b>FAQ 强命中</b> —— 问法归一化后精确命中则直接返回标准答案，跳过检索与生成；</li>
 *   <li><b>业务硬约束</b> —— 例如"回答必须带引用、无引用转兜底"的可配置开关。</li>
 * </ul>
 *
 * <p>规则文件按修改时间自动热更新；文件缺失时强规则为空，问答走原有检索链路。</p>
 */
public final class QaRuleLibrary implements IStrongRules {

    private static final int SCORE_HIGH = 55;
    private static final int SCORE_MEDIUM = 25;
    private static final int SCORE_LOW = 10;
    private static final int SCORE_CAP = 100;
    /** 归一化时剔除的空白与常见标点。 */
    private static final String NOISE = "[\\s？?。！!，,、~;；:：\"'（）()\\[\\]]+";
    private static final List<String> CANDIDATE_PATHS = List.of(
            "config/qa-rules.txt",
            "../config/qa-rules.txt",
            "campus-wall-qa/config/qa-rules.txt"
    );

    private final Path explicitPath;
    private volatile Snapshot snapshot;
    private volatile Path loadedPath;
    private volatile long loadedModified;
    /** 管理端维护的违禁词库（可选）：与文件强规则一并生效，改动即时可见。 */
    private volatile RuleRepository bannedWords;
    /** 管理端维护的 FAQ 问答对（可选）：与文件 FAQ 一并参与强命中。 */
    private volatile KnowledgeRepository faqLibrary;

    public QaRuleLibrary() {
        this(null);
    }

    /**
     * 指定规则文件构造（便于测试与私有部署）。
     *
     * @param rulesPath 规则文件路径；{@code null} 表示按候选路径自动探测
     */
    public QaRuleLibrary(Path rulesPath) {
        this.explicitPath = rulesPath;
    }

    /** 当前生效的规则来源：文件绝对路径或 {@code EMPTY}（未加载到规则文件）。 */
    public String source() {
        return data().source;
    }

    /** 审核强规则条数。 */
    public int auditRuleCount() {
        return data().audits.size();
    }

    /** FAQ 强命中条数。 */
    public int faqCount() {
        return data().faqs.size();
    }

    /** 业务规则：回答是否必须带引用。 */
    @Override
    public boolean requireCitation() {
        return data().requireCitation;
    }

    /** 业务规则：无引用时是否转为兜底。 */
    @Override
    public boolean noCitationFallback() {
        return data().noCitationFallback;
    }

    /** 立即重新加载规则文件（运维或测试主动触发）。 */
    public synchronized void reload() {
        snapshot = load();
    }

    /**
     * 注入管理端维护的违禁词库：词条与文件强规则一并生效，白名单仍然优先。
     *
     * @param bannedWords 违禁词仓储（可为空）
     */
    public void setBannedWords(RuleRepository bannedWords) {
        this.bannedWords = bannedWords;
    }

    /** 已接入的违禁词条数（未接入时为 0）。 */
    public int bannedWordCount() {
        RuleRepository words = bannedWords;
        return words == null ? 0 : words.list().size();
    }

    /**
     * FAQ 强命中：问法归一化后精确匹配。
     * <p>先匹配 {@code config/qa-rules.txt} 的 [faq] 段（随文件热更新），
     * 再匹配管理后台维护的 FAQ 问答对（仅启用且已生效的条目）。</p>
     *
     * @param text 用户问题原文
     * @return 命中的标准问答；未命中返回空
     */
    @Override
    public Optional<FaqAnswer> matchFaq(String text) {
        String key = normalize(text);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        for (FaqRule rule : data().faqs) {
            if (rule.keys.contains(key)) {
                return Optional.of(new FaqAnswer(rule.question, rule.answer, rule.url));
            }
        }
        KnowledgeRepository library = faqLibrary;
        if (library == null) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now();
        for (FaqEntry entry : library.listFaqs()) {
            if (!entry.activeOn(today)) {
                continue;
            }
            for (String question : entry.questions()) {
                if (key.equals(normalize(question))) {
                    return Optional.of(new FaqAnswer(question, entry.answer(), "FAQ:" + entry.faqId()));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 注入管理后台维护的 FAQ 问答对：与文件 [faq] 段一并参与强命中。
     *
     * @param faqLibrary 知识库仓储（可为空）
     */
    public void setFaqLibrary(KnowledgeRepository faqLibrary) {
        this.faqLibrary = faqLibrary;
    }

    /** 管理端维护的 FAQ 条数（未接入时为 0）。 */
    public int managedFaqCount() {
        KnowledgeRepository library = faqLibrary;
        return library == null ? 0 : library.listFaqs().size();
    }

    /**
     * 审核强规则判定：白名单优先，其次按 block &gt; review 取最高优先级。
     *
     * @param text 待审文本
     * @return 命中结果；未命中或命中白名单返回空
     */
    public Optional<AuditHit> audit(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        Snapshot data = data();
        for (AllowRule allow : data.allows) {
            if (allow.matches(text)) {
                return Optional.empty();
            }
        }
        List<String> hits = new ArrayList<>();
        int score = 0;
        AuditStatus worst = AuditStatus.PASS;
        String category = "NONE";
        for (AuditRule rule : data.audits) {
            if (!rule.matches(text)) {
                continue;
            }
            hits.add(rule.value);
            score += rule.score;
            if (rule.status == AuditStatus.REJECT && worst != AuditStatus.REJECT) {
                worst = AuditStatus.REJECT;
                category = rule.category;
            } else if (rule.status == AuditStatus.REVIEW && worst == AuditStatus.PASS) {
                worst = AuditStatus.REVIEW;
                category = rule.category;
            }
        }
        // 合并管理端维护的违禁词库：block 优先于 review，风险分按严重级别累计
        RuleRepository words = bannedWords;
        if (words != null) {
            for (RuleRepository.SensitiveRule rule : words.list()) {
                if (!rule.enabled() || rule.word() == null || rule.word().isEmpty() || !text.contains(rule.word())) {
                    continue;
                }
                hits.add(rule.word());
                score += scoreOf(rule.severity());
                if ("block".equals(rule.action())) {
                    if (worst != AuditStatus.REJECT) {
                        worst = AuditStatus.REJECT;
                        category = rule.category();
                    }
                } else if (worst == AuditStatus.PASS) {
                    worst = AuditStatus.REVIEW;
                    category = rule.category();
                }
            }
        }
        if (worst == AuditStatus.PASS) {
            return Optional.empty();
        }
        return Optional.of(new AuditHit(worst, category, hits, Math.min(score, SCORE_CAP)));
    }
    /** 是否命中白名单（用于压制关键词规则的误杀）。 */
    public boolean whitelisted(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (AllowRule allow : data().allows) {
            if (allow.matches(text)) {
                return true;
            }
        }
        return false;
    }

    /** 归一化：去空白与标点，用于 FAQ 问法比对。 */
    static String normalize(String text) {
        return text == null ? "" : text.replaceAll(NOISE, "");
    }

    // ---------------------------------------------------------------- 加载

    private Snapshot data() {
        Snapshot local = snapshot;
        if (local != null && !stale()) {
            return local;
        }
        synchronized (this) {
            if (snapshot == null || stale()) {
                snapshot = load();
            }
            return snapshot;
        }
    }

    private boolean stale() {
        Path path = loadedPath;
        if (path == null) {
            return false;
        }
        try {
            return Files.getLastModifiedTime(path).toMillis() != loadedModified;
        } catch (IOException ex) {
            return false;
        }
    }

    private Snapshot load() {
        Path path = resolve();
        if (path == null) {
            loadedPath = null;
            return new Snapshot("EMPTY", new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), false, false);
        }
        try {
            Snapshot parsed = parse(Files.readAllLines(path, StandardCharsets.UTF_8), path.toAbsolutePath().toString());
            loadedPath = path.toAbsolutePath();
            loadedModified = Files.getLastModifiedTime(loadedPath).toMillis();
            return parsed;
        } catch (IOException ex) {
            loadedPath = null;
            return new Snapshot("EMPTY", new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), false, false);
        }
    }

    private Path resolve() {
        if (explicitPath != null) {
            return Files.exists(explicitPath) ? explicitPath : null;
        }
        String configured = System.getProperty("qa.rules.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_RULES_FILE");
        }
        if (configured != null && !configured.isEmpty()) {
            Path path = Paths.get(configured);
            if (Files.exists(path)) {
                return path;
            }
        }
        for (String candidate : CANDIDATE_PATHS) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        return null;
    }

    private static Snapshot parse(List<String> lines, String source) {
        List<AuditRule> audits = new ArrayList<>();
        List<AllowRule> allows = new ArrayList<>();
        List<FaqRule> faqs = new ArrayList<>();
        boolean requireCitation = false;
        boolean noCitationFallback = false;
        String section = "";
        for (String line : lines) {
            String text = line == null ? "" : line.trim();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            if (text.startsWith("[") && text.endsWith("]")) {
                section = text.substring(1, text.length() - 1).trim().toLowerCase();
                continue;
            }
            // 按段限制切分列数，保证正则内的 | 不被当作分隔符
            if ("audit".equals(section)) {
                String[] f = text.split("\\|", 5);
                if (f.length == 5) {
                    AuditRule rule = AuditRule.of(f[0].trim(), f[1].trim(), f[2].trim(), f[3].trim(), f[4].trim());
                    if (rule != null) {
                        audits.add(rule);
                    }
                }
            } else if ("audit-allow".equals(section)) {
                String[] f = text.split("\\|", 2);
                if (f.length == 2) {
                    AllowRule allow = AllowRule.of(f[0].trim(), f[1].trim());
                    if (allow != null) {
                        allows.add(allow);
                    }
                }
            } else if ("faq".equals(section)) {
                String[] f = text.split("\\|", 3);
                if (f.length == 3) {
                    faqs.add(FaqRule.of(f[0].trim(), f[1].trim(), f[2].trim()));
                }
            } else if ("business".equals(section)) {
                // 业务开关支持 key=value 与 key|value 两种写法
                String[] f = text.split("[=|]", 2);
                if (f.length == 2) {
                    String key = f[0].trim().toLowerCase();
                    boolean on = "true".equalsIgnoreCase(f[1].trim());
                    if ("require-citation".equals(key)) {
                        requireCitation = on;
                    } else if ("no-citation-fallback".equals(key)) {
                        noCitationFallback = on;
                    }
                }
            }
        }
        return new Snapshot(source, audits, allows, faqs, requireCitation, noCitationFallback);
    }

    private static int scoreOf(String severity) {
        if ("high".equals(severity)) {
            return SCORE_HIGH;
        }
        if ("medium".equals(severity)) {
            return SCORE_MEDIUM;
        }
        return SCORE_LOW;
    }

    // ---------------------------------------------------------------- 规则模型

    /** FAQ 标准问答。 */
    public static final class FaqRule {

        private final String question;
        private final String answer;
        private final String url;
        private final List<String> keys;

        private FaqRule(String question, String answer, String url, List<String> keys) {
            this.question = question;
            this.answer = answer;
            this.url = url;
            this.keys = keys;
        }

        static FaqRule of(String questions, String answer, String url) {
            List<String> keys = new ArrayList<>();
            for (String q : questions.split("[;；]")) {
                String key = normalize(q);
                if (!key.isEmpty()) {
                    keys.add(key);
                }
            }
            return new FaqRule(questions.split("[;；]")[0].trim(), answer, url, keys);
        }

        /** 规则主问法。 */
        public String question() {
            return question;
        }

        /** 标准答案。 */
        public String answer() {
            return answer;
        }

        /** 出处链接。 */
        public String url() {
            return url;
        }
    }

    /** 强审核命中结果。 */
    public record AuditHit(AuditStatus status, String category, List<String> hits, int riskScore) {
    }

    /** 单条强审核规则。 */
    private static final class AuditRule {

        private final String raw;
        private final String mode;
        private final AuditStatus status;
        private final String category;
        private final String value;
        private final int score;
        private final Pattern pattern;

        private AuditRule(String mode, AuditStatus status, String category, String value, int score, Pattern pattern) {
            this.raw = value;
            this.mode = mode;
            this.status = status;
            this.category = category;
            this.value = value;
            this.score = score;
            this.pattern = pattern;
        }

        static AuditRule of(String mode, String action, String severity, String category, String value) {
            if (value.isEmpty()) {
                return null;
            }
            AuditStatus status = "block".equals(action) ? AuditStatus.REJECT : AuditStatus.REVIEW;
            int score = scoreOf(severity);
            Pattern pattern = null;
            if ("regex".equals(mode)) {
                try {
                    pattern = Pattern.compile(value);
                } catch (PatternSyntaxException ex) {
                    return null;
                }
            }
            return new AuditRule(mode, status, category, value, score, pattern);
        }

        boolean matches(String text) {
            if ("regex".equals(mode)) {
                return pattern != null && pattern.matcher(text).find();
            }
            if ("synonym".equals(mode)) {
                for (String word : raw.split(",")) {
                    if (!word.isEmpty() && text.contains(word.trim())) {
                        return true;
                    }
                }
                return false;
            }
            return text.contains(raw);
        }
    }

    /** 白名单规则。 */
    private static final class AllowRule {

        private final String mode;
        private final String value;
        private final Pattern pattern;

        private AllowRule(String mode, String value, Pattern pattern) {
            this.mode = mode;
            this.value = value;
            this.pattern = pattern;
        }

        static AllowRule of(String mode, String value) {
            if (value.isEmpty()) {
                return null;
            }
            Pattern pattern = null;
            if ("regex".equals(mode)) {
                try {
                    pattern = Pattern.compile(value);
                } catch (PatternSyntaxException ex) {
                    return null;
                }
            }
            return new AllowRule(mode, value, pattern);
        }

        boolean matches(String text) {
            return pattern != null ? pattern.matcher(text).find() : text.contains(value);
        }
    }

    /** 一次加载的规则快照。 */
    private static final class Snapshot {

        private final String source;
        private final List<AuditRule> audits;
        private final List<AllowRule> allows;
        private final List<FaqRule> faqs;
        private final boolean requireCitation;
        private final boolean noCitationFallback;

        Snapshot(String source, List<AuditRule> audits, List<AllowRule> allows, List<FaqRule> faqs,
                 boolean requireCitation, boolean noCitationFallback) {
            this.source = source;
            this.audits = audits;
            this.allows = allows;
            this.faqs = faqs;
            this.requireCitation = requireCitation;
            this.noCitationFallback = noCitationFallback;
        }
    }
}
