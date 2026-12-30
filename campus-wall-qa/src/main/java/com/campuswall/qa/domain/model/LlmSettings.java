package com.campuswall.qa.domain.model;

/**
 * 大模型服务配置（管理后台「问答配置 → 模型服务」维护）。
 *
 * <p>密钥只落本地配置文件（{@code config/llm.properties}，已在 .gitignore 中排除），
 * 接口与页面只回显掩码，避免明文外泄。</p>
 *
 * @param baseUrl        服务地址（兼容 OpenAI 协议，默认 DeepSeek 开放平台）
 * @param model          模型标识，如 deepseek-chat
 * @param apiKey         访问密钥；为空表示未接入，问答回退模板回答
 * @param timeoutSeconds 单次生成超时秒数
 * @param temperature    采样温度（0~2，越低越稳定）
 */
public record LlmSettings(String baseUrl, String model, String apiKey, int timeoutSeconds, double temperature) {

    /** 默认服务地址（DeepSeek 开放平台，OpenAI 兼容协议）。 */
    public static final String DEFAULT_BASE_URL = "https://api.deepseek.com";
    /** 默认模型标识。 */
    public static final String DEFAULT_MODEL = "deepseek-chat";
    /** 超时下限（秒）。 */
    public static final int MIN_TIMEOUT = 5;
    /** 超时上限（秒）。 */
    public static final int MAX_TIMEOUT = 300;

    /** 出厂默认配置（未写入配置文件时使用）。 */
    public static LlmSettings defaults() {
        return new LlmSettings(DEFAULT_BASE_URL, DEFAULT_MODEL, "", 60, 0.3);
    }

    /** 字段兜底与裁剪：空地址 / 空模型回退默认，超时收敛到 5~300，温度收敛到 0~2。 */
    public LlmSettings normalized() {
        LlmSettings base = defaults();
        String url = blankTo(baseUrl, base.baseUrl());
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        String name = blankTo(model, base.model());
        int timeout = timeoutSeconds < MIN_TIMEOUT || timeoutSeconds > MAX_TIMEOUT
                ? base.timeoutSeconds() : timeoutSeconds;
        double temp = temperature < 0 || temperature > 2 ? base.temperature() : temperature;
        return new LlmSettings(url, name, apiKey == null ? "" : apiKey.trim(), timeout, temp);
    }

    /** 是否已接入真实模型：配置了非空 API Key。 */
    public boolean enabled() {
        return apiKey != null && !apiKey.isBlank();
    }

    /** 会话补全地址（OpenAI 兼容的 /chat/completions）。 */
    public String chatUrl() {
        return normalized().baseUrl() + "/chat/completions";
    }

    /** 密钥掩码：仅暴露首尾各 4 位，用于页面与接口回显。 */
    public String maskedApiKey() {
        String key = apiKey == null ? "" : apiKey.trim();
        if (key.isEmpty()) {
            return "";
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
