package com.campuswall.qa.application.knowledge;

import com.campuswall.qa.api.contract.ILLMClient;
import com.campuswall.qa.domain.model.LlmSettings;
import com.campuswall.qa.domain.repository.LlmSettingsRepository;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 大模型服务配置服务（管理后台「问答配置 → 模型服务」）。
 *
 * <p>职责：读取 / 保存模型地址、模型名、密钥、超时与温度；保存后通过 {@code applier}
 * 把新配置推给运行中的模型客户端，下一次提问即生效；并提供链路连通性自检。</p>
 */
public class LlmConfigService {

    /** 连通性自检的指令（模型只需回一句，用于确认密钥、地址与额度可用）。 */
    private static final String PROBE_PROMPT = "连通性测试：请只回复“连接正常”四个字。";

    private LlmSettingsRepository repository;
    private ILLMClient probeClient;
    private Consumer<LlmSettings> applier;

    /** 当前生效配置（文件缺失时返回出厂默认值）。 */
    public LlmSettings load() {
        return repository == null ? LlmSettings.defaults() : repository.load();
    }

    /** 配置来源（文件路径或 EMPTY），用于后台提示。 */
    public String source() {
        return repository == null ? "EMPTY" : repository.source();
    }

    /**
     * 保存配置：密钥留空或回传掩码时沿用原密钥，避免后台二次保存把密钥清空。
     *
     * @param incoming 页面提交的配置
     * @return 落库后的配置（含真实密钥，调用方不得直接回显）
     */
    public LlmSettings save(LlmSettings incoming) {
        if (repository == null) {
            throw new IllegalStateException("模型配置仓储未装配");
        }
        LlmSettings base = repository.load();
        LlmSettings raw = incoming == null ? LlmSettings.defaults() : incoming;
        String key = raw.apiKey() == null ? "" : raw.apiKey().trim();
        if (key.isEmpty() || key.contains("****")) {
            key = base.apiKey();
        }
        LlmSettings saved = repository.save(new LlmSettings(raw.baseUrl(), raw.model(), key,
                raw.timeoutSeconds(), raw.temperature()));
        Consumer<LlmSettings> callback = applier;
        if (callback != null) {
            callback.accept(saved);
        }
        return saved;
    }

    /**
     * 连通性自检：向模型发一条最短指令，统计首 token 时延与总耗时。
     *
     * @return 自检结果视图：ok / latencyMs / firstTokenMs / reply / error
     */
    public Map<String, Object> test() {
        Map<String, Object> view = new LinkedHashMap<>();
        ILLMClient client = probeClient;
        if (client == null) {
            view.put("ok", false);
            view.put("error", "模型客户端未装配");
            return view;
        }
        // 自检前先按磁盘最新配置刷新客户端，避免页面改了未保存时测到旧配置
        if (repository != null && applier != null) {
            applier.accept(repository.load());
        }
        long started = System.currentTimeMillis();
        long[] first = {-1};
        StringBuilder reply = new StringBuilder();
        try {
            client.generateStream(PROBE_PROMPT, token -> {
                if (first[0] < 0) {
                    first[0] = System.currentTimeMillis() - started;
                }
                reply.append(token);
            });
            view.put("ok", true);
            view.put("firstTokenMs", first[0] < 0 ? 0 : first[0]);
            view.put("latencyMs", System.currentTimeMillis() - started);
            view.put("reply", reply.toString().trim());
        } catch (RuntimeException ex) {
            view.put("ok", false);
            view.put("latencyMs", System.currentTimeMillis() - started);
            view.put("error", ex.getMessage());
        }
        return view;
    }

    public void setRepository(LlmSettingsRepository repository) {
        this.repository = repository;
    }

    /** 注入用于自检的模型客户端（通常与问答链路同一个实例）。 */
    public void setProbeClient(ILLMClient probeClient) {
        this.probeClient = probeClient;
    }

    /** 注入配置生效回调（保存后把新配置推给运行中的模型客户端）。 */
    public void setApplier(Consumer<LlmSettings> applier) {
        this.applier = applier;
    }
}
