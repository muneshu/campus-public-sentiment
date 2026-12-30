package com.campuswall.qa.api.contract;

/**
 * 强规则库能力契约（应用层依赖接口，不依赖 infra 实现）。
 * <p>仅暴露问答编排所需的 FAQ 强命中与业务硬约束；
 * 审核强规则由 {@link IAudit} 的实现在基础设施层组合，避免应用层感知规则文件细节。</p>
 */
public interface IStrongRules {

    /**
     * FAQ 强命中：问法归一化后精确匹配。
     *
     * @param text 用户问题原文
     * @return 命中的标准问答；未命中返回空
     */
    java.util.Optional<FaqAnswer> matchFaq(String text);

    /** 业务约束：回答是否必须带引用。 */
    boolean requireCitation();

    /** 业务约束：无引用时是否转为兜底。 */
    boolean noCitationFallback();
}
