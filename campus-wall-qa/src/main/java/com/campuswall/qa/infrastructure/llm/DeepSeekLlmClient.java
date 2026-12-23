package com.campuswall.qa.infrastructure.llm;

import com.campuswall.qa.api.contract.ILLMClient;
import com.campuswall.qa.domain.model.LlmSettings;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * DeepSeek 大模型客户端（OpenAI 兼容协议，SSE 流式）。
 *
 * <p>零第三方依赖：仅用 JDK 内置 {@link HttpClient} 发起 {@code POST /chat/completions}
 * （{@code stream=true}），逐行解析 {@code data: {...}} 取出 {@code choices[].delta.content}
 * 并回调给编排层，最终 token 由 SSE 通道推给前端。</p>
 *
 * <p>未配置 API Key 时直接抛错，由 AnswerTask 降级为知识库原文摘要，避免整站不可用。</p>
 */
public class DeepSeekLlmClient implements ILLMClient {

    /** 单次生成的系统提示（知识问答场景的合规与风格约束）。 */
    private static final String SYSTEM_PROMPT = String.join("\n",
            "你是中国矿业大学校园墙的智能问答助手。",
            "回答要求：",
            "1. 优先依据用户消息里的[知识片段]作答，引用内容后用 [post_id] 标注来源；",
            "2. 片段不足以回答时，可结合公开常识简要补充，但必须单独说明“以下为通用说明，非校园墙资料”，"
                    + "涉及学校具体规定、金额、时间、面积时用“约”“以学校官方发布为准”表述，不得编造精确数据；",
            "3. 资料与常识冲突时以资料为准；",
            "4. 先给结论，再补充必要细节，使用简体中文，控制在 300 字以内，语气友好、面向学生。");

    /** 连通性测试用的系统提示（不约束知识范围，只看链路是否通）。 */
    private static final String PROBE_SYSTEM_PROMPT = "你是连通性测试助手，只按用户指令回复，不要解释。";

    /** 知识库未命中时的通用作答系统提示：允许常识回答，但禁止编造学校精确数据。 */
    private static final String GENERAL_SYSTEM_PROMPT = String.join("\n",
            "你是中国矿业大学校园墙的智能问答助手。",
            "当前校园墙公开资料未收录用户的问题，请基于公开常识给出简明中文回答：",
            "1. 涉及学校具体规定、金额、时间、面积、人数等，用“约”“以学校官方发布为准”表述，不得编造精确数据；",
            "2. 不确定的内容直接说明不确定，不要臆测；",
            "3. 控制在 200 字以内，结尾提醒用户以学校官方渠道为准。");

    private final HttpClient httpClient;
    private volatile LlmSettings settings;

    public DeepSeekLlmClient(LlmSettings settings) {
        this(settings, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    /**
     * 可注入 HttpClient 构造（便于测试用本地模拟服务替代真实接口）。
     *
     * @param settings   模型配置
     * @param httpClient HTTP 客户端
     */
    public DeepSeekLlmClient(LlmSettings settings, HttpClient httpClient) {
        this.settings = settings == null ? LlmSettings.defaults() : settings.normalized();
        this.httpClient = httpClient;
    }

    /**
     * 更新运行期配置（管理后台保存后即时生效，下一次提问即用新模型与密钥）。
     *
     * @param settings 新配置
     */
    public void setSettings(LlmSettings settings) {
        this.settings = settings == null ? LlmSettings.defaults() : settings.normalized();
    }

    public LlmSettings getSettings() {
        return settings;
    }

    @Override
    public void generateStream(String prompt, Consumer<String> onToken) {
        LlmSettings current = settings;
        if (!current.enabled()) {
            throw new IllegalStateException("模型服务未配置 API Key（请到管理后台「问答配置 → 模型服务」填写）");
        }
        String system = systemPrompt(prompt);
        String payload = payload(current, system, prompt == null ? "" : prompt);
        HttpRequest request = HttpRequest.newBuilder(URI.create(current.chatUrl()))
                .timeout(Duration.ofSeconds(current.timeoutSeconds()))
                .header("Authorization", "Bearer " + current.apiKey())
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    String detail = new String(body.readAllBytes(), StandardCharsets.UTF_8);
                    throw new IllegalStateException("模型服务返回 HTTP " + response.statusCode()
                            + "：" + summarize(detail));
                }
                readStream(body, onToken);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("模型服务连接失败：" + ex.getMessage(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("模型服务调用被中断", ex);
        }
    }

    /** 按 Prompt 标记选择系统提示：知识问答 / 通用作答 / 连通性自检。 */
    private static String systemPrompt(String prompt) {
        String text = prompt == null ? "" : prompt;
        if (text.contains("[知识片段]")) {
            return SYSTEM_PROMPT;
        }
        if (text.contains("[无知识库依据]")) {
            return GENERAL_SYSTEM_PROMPT;
        }
        return PROBE_SYSTEM_PROMPT;
    }

    /** 逐行读取 SSE，回调增量文本；忽略心跳注释与 [DONE]。 */
    private void readStream(InputStream body, Consumer<String> onToken) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        String line;
        boolean received = false;
        while ((line = reader.readLine()) != null) {
            String text = line.trim();
            if (text.isEmpty() || text.startsWith(":")) {
                continue;
            }
            if (!text.startsWith("data:")) {
                continue;
            }
            String data = text.substring(5).trim();
            if (data.isEmpty()) {
                continue;
            }
            if ("[DONE]".equals(data)) {
                break;
            }
            String delta = deltaContent(data);
            if (!delta.isEmpty()) {
                received = true;
                onToken.accept(delta);
            }
        }
        if (!received) {
            throw new IllegalStateException("模型服务未返回内容（请检查模型名与账户额度）");
        }
    }

    /** 从单个 SSE chunk 中取 choices[0].delta.content，并解码 JSON 转义。 */
    private static String deltaContent(String json) {
        int idx = json.indexOf("\"content\":");
        if (idx < 0) {
            return "";
        }
        int cursor = idx + 10;
        while (cursor < json.length() && Character.isWhitespace(json.charAt(cursor))) {
            cursor++;
        }
        if (cursor >= json.length() || json.charAt(cursor) != '"') {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int i = cursor + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(i + 1);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (i + 5 < json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(json.substring(i + 2, i + 6), 16));
                                i += 4;
                            } catch (NumberFormatException ex) {
                                sb.append(next);
                            }
                        }
                    }
                    default -> sb.append(next);
                }
                i += 2;
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    /** 组装 OpenAI 兼容请求体（system + user，流式）。 */
    private static String payload(LlmSettings settings, String system, String prompt) {
        return "{\"model\":" + quote(settings.model())
                + ",\"messages\":[{\"role\":\"system\",\"content\":" + quote(system) + "},"
                + "{\"role\":\"user\",\"content\":" + quote(prompt) + "}]"
                + ",\"stream\":true,\"temperature\":" + settings.temperature() + "}";
    }

    /** JSON 字符串转义（零依赖，仅处理本项目需要的字符）。 */
    private static String quote(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 16);
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** 错误体摘要：截断并只取 message 字段，避免回显过长内容。 */
    private static String summarize(String detail) {
        String text = detail == null ? "" : detail.trim();
        int idx = text.indexOf("\"message\"");
        if (idx >= 0) {
            int start = text.indexOf('"', text.indexOf(':', idx) + 1);
            if (start >= 0) {
                int end = text.indexOf('"', start + 1);
                if (end > start) {
                    text = text.substring(start + 1, end);
                }
            }
        }
        return text.length() > 200 ? text.substring(0, 200) + "…" : text;
    }
}
