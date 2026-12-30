package com.campuswall.qa.infrastructure.audit;

import com.campuswall.qa.api.contract.IAudit;
import com.campuswall.qa.domain.model.AuditResult;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.infrastructure.rules.QaRuleLibrary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 审核适配器（组件图 AuditAdapter，实现 IAudit；部署图容器 AuditAdapter）。
 * 对应数据流 F13 待审文本（P5 → E4）、F14 审核结果（E4 → P5）。
 * 边界约束：审核必经外部服务；供应商不可用时不得默认放行，应降级为 REVIEW。
 *
 * <p>零第三方依赖实现：直接复用主项目的校园舆情规则库
 * {@code campus-circle/engine/rules/rules.txt}（每行 {@code 词条|分类|严重级别|处置动作}），
 * 与 Node 主链路保持同一套判定口径。</p>
 *
 * <p>处置动作映射：{@code block} → REJECT（不主动作答）、{@code review} → REVIEW（转人工，不作答）、
 * {@code flag} → PASS（放行并记录命中）。风险分按 high 55 / medium 25 / low 10 累计，上限 100。
 * 规则文件缺失时回退内置词表，保证问答链路可用。</p>
 */
public class AuditAdapter implements IAudit {

    /** 严重级别对应的风险分（与主链路一致）。 */
    private static final int SCORE_HIGH = 55;
    private static final int SCORE_MEDIUM = 25;
    private static final int SCORE_LOW = 10;
    /** 风险分累计上限（与主链路一致）。 */
    private static final int SCORE_CAP = 100;

    /** 规则文件候选路径，按顺序探测，适配多目录结构。 */
    private static final List<String> CANDIDATE_PATHS = List.of(
            "../campus-circle/engine/rules/rules.txt",
            "campus-circle/engine/rules/rules.txt",
            "../engine/rules/rules.txt"
    );

    /** 规则文件缺失时的内置词表（仅 block 级，保证不默认放行）。 */
    private static final List<Rule> FALLBACK_RULES = List.of(
            new Rule("赌博", "违法违规", "high", "block"),
            new Rule("色情", "违法违规", "high", "block"),
            new Rule("毒品", "违法违规", "high", "block"),
            new Rule("枪支", "违法违规", "high", "block"),
            new Rule("诈骗", "违法违规", "high", "block"),
            new Rule("传销", "违法违规", "high", "block"),
            new Rule("反动", "涉稳", "high", "block"),
            new Rule("暴力", "人身安全", "medium", "review"),
            new Rule("违禁", "违法违规", "medium", "review")
    );

    private final Path explicitPath;
    private volatile List<Rule> rules;
    private volatile String rulesSource = "UNLOADED";
    /** 问答强规则库（可选）：命中时优先于关键词规则。 */
    private QaRuleLibrary ruleLibrary;
    /** 已加载的规则文件与其最后修改时间，用于热更新探测。 */
    private volatile Path loadedPath;
    private volatile long loadedModified;
    private String provider;

    public AuditAdapter() {
        this(null);
    }

    /**
     * 指定规则文件构造（便于测试与私有部署）。
     *
     * @param rulesPath 规则文件路径；传 {@code null} 表示按候选路径自动探测
     */
    public AuditAdapter(Path rulesPath) {
        this.explicitPath = rulesPath;
    }

    @Override
    public AuditResult audit(String text) {
        long start = System.currentTimeMillis();
        QaRuleLibrary lib = ruleLibrary;
        if (lib != null) {
            if (lib.whitelisted(text)) {
                AuditResult allowed = new AuditResult(AuditStatus.PASS, "NONE", new ArrayList<>());
                allowed.setRiskScore(0);
                allowed.setProvider("QA_RULES_ALLOW");
                allowed.setCostMs(System.currentTimeMillis() - start);
                return allowed;
            }
            var strong = lib.audit(text);
            if (strong.isPresent()) {
                QaRuleLibrary.AuditHit hit = strong.get();
                AuditResult res = new AuditResult(hit.status(), hit.category(), hit.hits());
                res.setRiskScore(hit.riskScore());
                res.setProvider("QA_RULES");
                res.setCostMs(System.currentTimeMillis() - start);
                return res;
            }
        }
        List<String> hits = new ArrayList<>();
        int score = 0;
        int worst = 0;
        String label = "NONE";
        if (text != null && !text.isEmpty()) {
            for (Rule rule : rules()) {
                if (!text.contains(rule.getWord())) {
                    continue;
                }
                hits.add(rule.getWord());
                score += rule.getScore();
                int rank = rankOf(rule.getAction());
                if (rank > worst) {
                    worst = rank;
                    label = rule.getCategory();
                }
            }
        }
        AuditStatus status = statusOf(worst);
        AuditResult result = new AuditResult(status, label, hits);
        result.setRiskScore(Math.min(score, SCORE_CAP));
        result.setProvider(provider == null ? "LOCAL_RULES" : provider);
        result.setCostMs(System.currentTimeMillis() - start);
        return result;
    }

    /** 当前生效的规则来源：规则文件绝对路径，或 {@code BUILTIN} 表示回退词表。 */
    public String getRulesSource() {
        rules();
        return rulesSource;
    }

    /** 当前生效的规则条数。 */
    public int getRuleCount() {
        return rules().size();
    }

    /** 规则动作优先级：block 3 > review 2 > flag 1 > 未命中 0。 */
    private static int rankOf(String action) {
        if ("block".equals(action)) {
            return 3;
        }
        if ("review".equals(action)) {
            return 2;
        }
        if ("flag".equals(action)) {
            return 1;
        }
        return 0;
    }

    /** 最高优先级动作映射为审核状态。 */
    private static AuditStatus statusOf(int rank) {
        if (rank >= 3) {
            return AuditStatus.REJECT;
        }
        if (rank == 2) {
            return AuditStatus.REVIEW;
        }
        return AuditStatus.PASS;
    }

    /** 惰性加载规则；规则文件被修改后自动重载（与主链路热重载一致）。 */
    private List<Rule> rules() {
        List<Rule> local = rules;
        if (local != null && !stale()) {
            return local;
        }
        synchronized (this) {
            if (rules == null || stale()) {
                rules = load();
            }
            return rules;
        }
    }

    /** 立即重新加载规则文件（运维或测试主动触发）。 */
    public synchronized void reload() {
        rules = load();
    }

    /** 规则文件最后修改时间是否已变化；内置词表永不失效。 */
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

    /** 加载规则：显式路径 → 系统属性 → 环境变量 → 候选路径 → 内置词表。 */
    private List<Rule> load() {
        Path path = resolve();
        if (path != null) {
            try {
                List<Rule> parsed = parse(Files.readAllLines(path, StandardCharsets.UTF_8));
                if (!parsed.isEmpty()) {
                    Path absolute = path.toAbsolutePath();
                    rulesSource = absolute.toString();
                    loadedPath = absolute;
                    loadedModified = Files.getLastModifiedTime(absolute).toMillis();
                    return parsed;
                }
            } catch (IOException ex) {
                loadedPath = null;
                rulesSource = "BUILTIN";
                return FALLBACK_RULES;
            }
        }
        loadedPath = null;
        rulesSource = "BUILTIN";
        return FALLBACK_RULES;
    }

    /** 定位规则文件，找不到返回 {@code null}。 */
    private Path resolve() {
        if (explicitPath != null) {
            return Files.exists(explicitPath) ? explicitPath : null;
        }
        String configured = System.getProperty("qa.rules.path");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_RULES_PATH");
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

    /** 解析规则行，跳过注释、空行与格式不合法行。 */
    private static List<Rule> parse(List<String> lines) {
        List<Rule> parsed = new ArrayList<>();
        for (String line : lines) {
            String text = line == null ? "" : line.trim();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            String[] parts = text.split("\\|");
            if (parts.length < 4) {
                continue;
            }
            String word = parts[0].trim();
            if (word.isEmpty()) {
                continue;
            }
            parsed.add(new Rule(word, parts[1].trim(), parts[2].trim(), parts[3].trim()));
        }
        return parsed;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    /** 注入问答强规则库：审核时优先命中强规则（block / review）。 */
    public void setRuleLibrary(QaRuleLibrary ruleLibrary) {
        this.ruleLibrary = ruleLibrary;
    }

    /** 规则条目：词条 + 分类 + 严重级别 + 处置动作。 */
    private static final class Rule {

        private final String word;
        private final String category;
        private final String severity;
        private final String action;
        private final int score;

        Rule(String word, String category, String severity, String action) {
            this.word = word;
            this.category = category;
            this.severity = severity;
            this.action = action;
            this.score = scoreOf(severity);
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

        String getWord() {
            return word;
        }

        String getCategory() {
            return category;
        }

        String getAction() {
            return action;
        }

        int getScore() {
            return score;
        }
    }
}
