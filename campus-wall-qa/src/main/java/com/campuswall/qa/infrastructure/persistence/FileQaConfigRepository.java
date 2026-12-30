package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.repository.QaConfigRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 问答配置的文件实现（{@code config/qa-config.txt}）。
 *
 * <p>key=value 形式，一条配置一行；保存后替换内存快照并回写文件，
 * 问答主链路下一次提问即读到新配置，无需重启。文件缺失时使用出厂默认配置。</p>
 */
public class FileQaConfigRepository implements QaConfigRepository {

    /** 配置文件候选路径。 */
    private static final List<String> CANDIDATE_PATHS = List.of(
            "config/qa-config.txt",
            "../config/qa-config.txt",
            "campus-wall-qa/config/qa-config.txt"
    );

    private static final List<String> HEADER = List.of(
            "# 校园墙 AI 问答 · 问答配置（管理后台「问答配置」维护）",
            "# 由 /admin 页面或 /api/admin/config 接口读写，保存后下一条提问即生效。",
            "# 格式：key=value；话术中的换行写作 \\n",
            "#   refusal-text       拒答话术（知识不足 / 无可靠出处时返回）",
            "#   reject-text        拦截话术（命中审核拦截时返回）",
            "#   review-text        转人工话术（需人工复核时返回）",
            "#   model-enabled      模型开关 true / false（关闭后仅输出知识库原文摘要）",
            "#   max-context        最大上下文：注入 Prompt 的历史条数 1~50",
            "#   retrieval-strategy 检索策略 faq-first / rag-first / faq-only",
            "#   general-answer-enabled 知识不足时是否允许模型通用作答 true / false"
    );

    private final Path explicitPath;
    private volatile QaConfig config;
    private volatile Path loadedPath;
    private volatile long loadedModified;

    public FileQaConfigRepository() {
        this(null);
    }

    /**
     * 指定配置文件构造（便于测试与私有部署）。
     *
     * @param configPath 配置文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileQaConfigRepository(Path configPath) {
        this.explicitPath = configPath;
    }

    @Override
    public QaConfig load() {
        Path path = resolve();
        synchronized (this) {
            if (!Files.exists(path)) {
                if (config == null) {
                    config = QaConfig.defaults();
                }
                return config;
            }
            try {
                long modified = Files.getLastModifiedTime(path).toMillis();
                boolean sameFile = path.toAbsolutePath().equals(loadedPath);
                if (config == null || !sameFile || modified != loadedModified) {
                    config = parse(Files.readAllLines(path, StandardCharsets.UTF_8));
                    loadedPath = path.toAbsolutePath();
                    loadedModified = modified;
                }
            } catch (IOException ex) {
                if (config == null) {
                    config = QaConfig.defaults();
                }
            }
            return config;
        }
    }

    @Override
    public synchronized QaConfig save(QaConfig next) {
        QaConfig saved = (next == null ? QaConfig.defaults() : next).normalized();
        Path path = resolve().toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : HEADER) {
            sb.append(line).append('\n');
        }
        sb.append("refusal-text=").append(RecordCodec.escape(saved.refusalText())).append('\n');
        sb.append("reject-text=").append(RecordCodec.escape(saved.rejectText())).append('\n');
        sb.append("review-text=").append(RecordCodec.escape(saved.reviewText())).append('\n');
        sb.append("model-enabled=").append(saved.modelEnabled()).append('\n');
        sb.append("max-context=").append(saved.maxContext()).append('\n');
        sb.append("retrieval-strategy=").append(saved.retrievalStrategy()).append('\n');
        sb.append("general-answer-enabled=").append(saved.generalAnswerEnabled()).append('\n');
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
            config = saved;
            loadedPath = path;
            loadedModified = Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ex) {
            throw new IllegalStateException("问答配置写入失败：" + path, ex);
        }
        return saved;
    }

    /** 配置文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String source() {
        Path path = loadedPath;
        return path == null ? "EMPTY" : path.toString();
    }

    /** 定位文件：显式路径 → 系统属性 → 环境变量 → 候选路径。 */
    private Path resolve() {
        if (explicitPath != null) {
            return explicitPath;
        }
        String configured = System.getProperty("qa.config.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_CONFIG_FILE");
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

    /** 解析 key=value 配置，缺失项回退默认值，最后统一兜底裁剪。 */
    private static QaConfig parse(List<String> lines) {
        QaConfig base = QaConfig.defaults();
        String refusal = base.refusalText();
        String reject = base.rejectText();
        String review = base.reviewText();
        boolean modelEnabled = base.modelEnabled();
        int maxContext = base.maxContext();
        String strategy = base.retrievalStrategy();
        boolean generalAnswer = base.generalAnswerEnabled();
        for (String line : lines) {
            String text = line == null ? "" : line.trim();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            int eq = text.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = text.substring(0, eq).trim().toLowerCase();
            String value = RecordCodec.unescape(text.substring(eq + 1).trim());
            switch (key) {
                case "refusal-text" -> refusal = value.isEmpty() ? refusal : value;
                case "reject-text" -> reject = value.isEmpty() ? reject : value;
                case "review-text" -> review = value.isEmpty() ? review : value;
                case "model-enabled" -> modelEnabled = "true".equalsIgnoreCase(value);
                case "max-context" -> maxContext = parseInt(value, maxContext);
                case "retrieval-strategy" -> strategy = value.isEmpty() ? strategy : value;
                case "general-answer-enabled" -> generalAnswer = "true".equalsIgnoreCase(value);
                default -> {
                    // 未知配置项忽略，保证向后兼容
                }
            }
        }
        return new QaConfig(refusal, reject, review, modelEnabled, maxContext, strategy, generalAnswer).normalized();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
