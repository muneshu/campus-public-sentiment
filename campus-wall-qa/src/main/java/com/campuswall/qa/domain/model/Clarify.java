package com.campuswall.qa.domain.model;

import java.util.List;

/**
 * 澄清追问（C2）：问题过于简短或候选知识区分度不足时，返回可选问法引导用户明确意图。
 *
 * <p>前端渲染为候选卡片，点击后以 {@code value} 重新提问，不消耗回答次数；
 * 用户也可以忽略候选直接补充输入（{@link #allowFreeText()}）。</p>
 *
 * @param question      引导语（如「你想问的是下面哪个问题？」）
 * @param options       候选问法（最多 4 条）
 * @param allowFreeText 是否允许自由输入
 */
public record Clarify(String question, List<ClarifyOption> options, boolean allowFreeText) {

    public Clarify {
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** 是否包含可选候选。 */
    public boolean hasOptions() {
        return !options.isEmpty();
    }
}
