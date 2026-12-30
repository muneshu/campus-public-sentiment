package com.campuswall.qa.domain.repository;

import java.util.List;

/**
 * D4 审核与敏感词规则 的仓储接口。
 * 对应数据流 F8 敏感词 / 规则查询（P2 → D4）、用例 UC-06 配置审核规则。
 */
public interface RuleRepository {

    /** 敏感词初筛：命中即需拦截或送审。 */
    List<String> matchSensitiveWords(String text);

    /** 规则热更新，写审计日志（F19）。 */
    int hotUpdate(List<SensitiveRule> rules);

    /** 全量词条列表（管理端维护使用）。 */
    List<SensitiveRule> list();

    /** 新增或更新一条词条（按 ruleId 判定，ruleId 为空视为新增），返回落库后的词条。 */
    SensitiveRule save(SensitiveRule rule);

    /** 删除一条词条，返回是否命中。 */
    boolean remove(String ruleId);

    /**
     * 敏感词规则（D4 一行）。
     *
     * @param ruleId   词条标识
     * @param word     词条内容（命中方式为包含匹配）
     * @param category 违规分类
     * @param action   处置动作：block 拦截 / review 转人工
     * @param severity 严重级别：high / medium / low，决定风险分
     * @param enabled  是否启用
     */
    record SensitiveRule(String ruleId, String word, String category, String action, String severity, boolean enabled) {

        /** 兼容旧口径的构造：未给出严重级别时按 medium 处理。 */
        public SensitiveRule(String ruleId, String word, String category, String action, boolean enabled) {
            this(ruleId, word, category, action, "medium", enabled);
        }
    }
}
