package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.QaConfig;

/**
 * 问答配置仓储（拒绝话术 / 模型开关 / 最大上下文 / 检索策略）。
 * 数据落文件（{@code config/qa-config.txt}），保存后下一条提问即生效。
 */
public interface QaConfigRepository {

    /** 读取当前配置；配置文件缺失时返回默认配置。 */
    QaConfig load();

    /** 保存配置（内部按 {@link QaConfig#normalized()} 兜底裁剪），返回落库后的配置。 */
    QaConfig save(QaConfig config);
}
