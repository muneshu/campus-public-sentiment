package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.repository.LlmSettingsRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 大模型服务配置的文件实现（{@code config/llm.properties}）。
 *
 * <p>key=value 形式，一条配置一行；文件含 API Key，已在 .gitignore 中排除，禁止入库。
 * 保存后替换内存快照并回写文件，问答主链路下一次提问即用新配置，无需重启。</p>
 */
public class FileLlmSettingsRepository implements LlmSettingsRepository {

    /** 配置文件候选路径。 */
    private static final List<String> CANDIDATE_PATHS = List.of(
            "config/llm.properties",
            "../config/llm.properties",
            "campus-wall-qa/config/llm.properties"
    );

    private static final List<String> HEADER = List.of(
            "# 校园墙 AI 问答 · 大模型服务配置（管理后台「问答配置 → 模型服务」维护）",
            "# 本文件含 API Key，已在 .gitignore 中排除，请勿提交到代码仓库或外发。",
            "# 格式：key=value",
            "#   base-url         服务地址（OpenAI 兼容协议），默认 https://api.deepseek.com",
            "#   model            模型标识，默认 deepseek-chat",
            "#   api-key          访问密钥；为空表示未接入，问答回退模板回答",
            "#   timeout-seconds  单次生成超时秒数 5~300",
            "#   temperature      采样温度 0~2"
    );

    private final Path explicitPath;
    private volatile LlmSettings settings;
    private volatile Path loadedPath;
    private volatile long loadedModified;

    public FileLlmSettingsRepository() {
        this(null);
    }

    /**
     * 指定配置文件构造（便于测试与私有部署）。
     *
     * @param configPath 配置文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileLlmSettingsRepository(Path configPath) {
        this.explicitPath = configPath;
    }

    @Override
    public LlmSettings load() {
        Path path = resolve();
        LlmSettings current;
        synchronized (this) {
            if (!Files.exists(path)) {
                if (settings == null) {
                    settings = LlmSettings.defaults();
                }
                current = settings;
            } else {
                try {
                    long modified = Files.getLastModifiedTime(path).toMillis();
                    boolean sameFile = path.toAbsolutePath().equals(loadedPath);
                    if (settings == null || !sameFile || modified != loadedModified) {
                        settings = parse(Files.readAllLines(path, StandardCharsets.UTF_8));
                        loadedPath = path.toAbsolutePath();
                        loadedModified = modified;
                    }
                } catch (IOException ex) {
                    if (settings == null) {
                        settings = LlmSettings.defaults();
                    }
                }
                current = settings;
            }
        }
        String override = overrideApiKey();
        return override == null ? current : new LlmSettings(current.baseUrl(), current.model(), override,
                current.timeoutSeconds(), current.temperature());
    }

    @Override
    public synchronized LlmSettings save(LlmSettings next) {
        LlmSettings saved = (next == null ? LlmSettings.defaults() : next).normalized();
        Path path = resolve().toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : HEADER) {
            sb.append(line).append('\n');
        }
        sb.append("base-url=").append(RecordCodec.escape(saved.baseUrl())).append('\n');
        sb.append("model=").append(RecordCodec.escape(saved.model())).append('\n');
        sb.append("api-key=").append(RecordCodec.escape(saved.apiKey())).append('\n');
        sb.append("timeout-seconds=").append(saved.timeoutSeconds()).append('\n');
        sb.append("temperature=").append(saved.temperature()).append('\n');
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
            settings = saved;
            loadedPath = path;
            loadedModified = Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ex) {
            throw new IllegalStateException("模型配置写入失败：" + path, ex);
        }
        return saved;
    }

    /** 配置文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    @Override
    public String source() {
        Path path = loadedPath;
        return path == null ? "EMPTY" : path.toString();
    }

    /** 密钥覆盖来源：系统属性 qa.llm.api-key → 环境变量 DEEPSEEK_API_KEY（便于容器化部署不落盘）。 */
    private static String overrideApiKey() {
        String key = System.getProperty("qa.llm.api-key");
        if (key == null || key.isBlank()) {
            key = System.getenv("DEEPSEEK_API_KEY");
        }
        return key == null || key.isBlank() ? null : key.trim();
    }

    /** 定位文件：显式路径 → 系统属性 → 环境变量 → 候选路径。 */
    private Path resolve() {
        if (explicitPath != null) {
            return explicitPath;
        }
        String configured = System.getProperty("qa.llm.file");
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv("QA_LLM_FILE");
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
    private static LlmSettings parse(List<String> lines) {
        LlmSettings base = LlmSettings.defaults();
        String url = base.baseUrl();
        String model = base.model();
        String key = base.apiKey();
        int timeout = base.timeoutSeconds();
        double temperature = base.temperature();
        for (String line : lines) {
            String text = line == null ? "" : line.trim();
            if (text.isEmpty() || text.startsWith("#")) {
                continue;
            }
            int eq = text.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = text.substring(0, eq).trim().toLowerCase();
            String value = RecordCodec.unescape(text.substring(eq + 1).trim());
            switch (name) {
                case "base-url" -> url = value.isEmpty() ? url : value;
                case "model" -> model = value.isEmpty() ? model : value;
                case "api-key" -> key = value;
                case "timeout-seconds" -> timeout = parseInt(value, timeout);
                case "temperature" -> temperature = parseDouble(value, temperature);
                default -> {
                    // 未知配置项忽略，保证向后兼容
                }
            }
        }
        return new LlmSettings(url, model, key, timeout, temperature).normalized();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static double parseDouble(String value, double fallback) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
