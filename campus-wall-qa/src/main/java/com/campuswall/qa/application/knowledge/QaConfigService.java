package com.campuswall.qa.application.knowledge;

import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.repository.QaConfigRepository;

/**
 * 问答配置服务（管理后台「问答配置」）。
 * 职责：读取 / 保存拒答话术、拦截话术、转人工话术、模型开关、最大上下文与检索策略。
 */
public class QaConfigService {

    private QaConfigRepository repository;

    /** 当前生效配置（配置文件缺失时返回出厂默认值）。 */
    public QaConfig load() {
        return repository == null ? QaConfig.defaults() : repository.load();
    }

    /** 保存配置（字段兜底裁剪后落库），返回落库结果。 */
    public QaConfig save(QaConfig config) {
        if (repository == null) {
            throw new IllegalStateException("问答配置仓储未装配");
        }
        return repository.save(config);
    }

    public void setRepository(QaConfigRepository repository) {
        this.repository = repository;
    }
}
