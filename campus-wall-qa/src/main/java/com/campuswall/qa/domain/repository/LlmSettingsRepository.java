package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.LlmSettings;

/**
 * 大模型服务配置仓储（配置来源抽象）。
 * 实现可落在本地配置文件或配置中心，问答链路每次提问实时读取，保存即生效。
 */
public interface LlmSettingsRepository {

    /** 读取当前生效配置（文件缺失时返回出厂默认值）。 */
    LlmSettings load();

    /** 保存配置并立即生效，返回落库后的配置。 */
    LlmSettings save(LlmSettings settings);

    /** 配置来源描述（文件绝对路径或 EMPTY），用于启动日志与后台展示。 */
    String source();
}
