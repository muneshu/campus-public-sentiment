package com.campuswall.qa.domain.model;

/**
 * 问答配置（管理后台「问答配置」维护的运行参数）。
 *
 * @param refusalText       拒答话术：知识不足或无可靠出处时返回
 * @param rejectText        拦截话术：问题 / 回答命中审核拦截时返回
 * @param reviewText        转人工话术：问题 / 回答需人工复核时返回
 * @param modelEnabled      模型开关：关闭后不调用大模型，仅输出知识库原文摘要
 * @param maxContext        最大上下文：注入 Prompt 的历史消息条数上限
 * @param retrievalStrategy 检索策略：faq-first（默认，先 FAQ 再 RAG）/ rag-first（先 RAG 再 FAQ）/
 *                          faq-only（只走 FAQ，未命中直接拒答）
 * @param generalAnswerEnabled 知识不足时是否允许模型通用作答（回答显式标注“仅供参考”并记录未解决）
 */
public record QaConfig(String refusalText, String rejectText, String reviewText,
                       boolean modelEnabled, int maxContext, String retrievalStrategy,
                       boolean generalAnswerEnabled) {

    /** 默认策略：优先匹配 FAQ（精准），匹配不到再走文档 RAG。 */
    public static final String STRATEGY_FAQ_FIRST = "faq-first";
    /** 先检索生成，候选不足再回退 FAQ 强命中。 */
    public static final String STRATEGY_RAG_FIRST = "rag-first";
    /** 只走 FAQ，未命中直接拒答（最保守，用于严格合规场景）。 */
    public static final String STRATEGY_FAQ_ONLY = "faq-only";
    /** 最大上下文允许的条数上限。 */
    public static final int MAX_CONTEXT_LIMIT = 50;

    /** 出厂默认配置（配置文件缺失时使用）。 */
    public static QaConfig defaults() {
        return new QaConfig(
                "这个问题我暂时没有在校园墙公开内容中找到依据，已记录给运营同学补充。",
                "该问题涉及违规内容，已为你拦截。",
                "该问题需要人工复核，已转交运营同学处理。",
                true,
                10,
                STRATEGY_FAQ_FIRST,
                false);
    }

    /** 字段兜底与裁剪：空话术回退默认值、最大上下文收敛到 1~50、未知策略回退 faq-first。 */
    public QaConfig normalized() {
        QaConfig base = defaults();
        String strategy = retrievalStrategy == null ? "" : retrievalStrategy.trim().toLowerCase();
        if (!STRATEGY_RAG_FIRST.equals(strategy) && !STRATEGY_FAQ_ONLY.equals(strategy)) {
            strategy = STRATEGY_FAQ_FIRST;
        }
        int context = maxContext < 1 ? base.maxContext : Math.min(maxContext, MAX_CONTEXT_LIMIT);
        return new QaConfig(blankTo(refusalText, base.refusalText), blankTo(rejectText, base.rejectText),
                blankTo(reviewText, base.reviewText), modelEnabled, context, strategy, generalAnswerEnabled);
    }

    /** 策略是否「先 FAQ」：faq-first 与 faq-only 都需要在检索前做 FAQ 强命中。 */
    public boolean faqBeforeRetrieval() {
        return !STRATEGY_RAG_FIRST.equals(retrievalStrategy);
    }

    /** 策略是否允许检索（faq-only 不允许走 RAG）。 */
    public boolean retrievalAllowed() {
        return !STRATEGY_FAQ_ONLY.equals(retrievalStrategy);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
