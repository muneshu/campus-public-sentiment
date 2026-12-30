package com.campuswall.qa.domain.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 运营与问答留痕日志（数据存储 D6 审计日志）。
 * <p>对应数据流 F19 审计日志（P6 → D6）：问答主链路记录提问 / 回答 / 用户 / 结论 / 时延，
 * 管理后台记录词条、知识库、配置等写操作，供合规排查使用（仅页面查看，不提供导出）。</p>
 *
 * @param logId     日志标识
 * @param category  日志类型：{@link #CATEGORY_QA} 问答留痕 / {@link #CATEGORY_ADMIN} 管理操作
 * @param action    动作编码（ASK / RULE_SAVE / FAQ_SAVE / DOC_SAVE / CONFIG_SAVE / LLM_SAVE / REINDEX 等）
 * @param actor     操作者（问答侧为会话标识，管理侧为 admin）
 * @param question  提问内容或操作对象
 * @param answer    回答内容或操作结果
 * @param status    结论（PASS / REVIEW / REJECT / FALLBACK / OK）
 * @param latencyMs 端到端时延（管理操作为 0）
 * @param createdAt 记录时间（yyyy-MM-dd HH:mm:ss）
 */
public record OperationLog(
        String logId,
        String category,
        String action,
        String actor,
        String question,
        String answer,
        String status,
        int latencyMs,
        String createdAt) {

    /** 问答留痕类型。 */
    public static final String CATEGORY_QA = "QA";
    /** 管理操作类型。 */
    public static final String CATEGORY_ADMIN = "ADMIN";
    /** 管理端操作者标识（单密钥模式下统一记为 admin）。 */
    public static final String ADMIN_ACTOR = "admin";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int QUESTION_LIMIT = 500;
    private static final int ANSWER_LIMIT = 2000;

    /** 问答留痕：一次提问对应的回答结论。 */
    public static OperationLog qa(String question, String answer, String actor, String status, Integer latencyMs) {
        return qa(question, answer, actor, status, latencyMs, LocalDateTime.now());
    }

    /** 问答留痕：可指定记录时间（演示数据注入与历史回放使用）。 */
    public static OperationLog qa(String question, String answer, String actor, String status,
                                  Integer latencyMs, LocalDateTime createdAt) {
        return new OperationLog(UUID.randomUUID().toString(), CATEGORY_QA, "ASK",
                blankToDefault(actor, "anonymous"), clip(question, QUESTION_LIMIT), clip(answer, ANSWER_LIMIT),
                blankToDefault(status, "PASS"), latencyMs == null ? 0 : Math.max(0, latencyMs),
                format(createdAt));
    }

    /** 管理操作留痕：后台一次成功的写操作。 */
    public static OperationLog admin(String action, String target, String result) {
        return admin(action, target, result, LocalDateTime.now());
    }

    /** 管理操作留痕：可指定记录时间（演示数据注入与历史回放使用）。 */
    public static OperationLog admin(String action, String target, String result, LocalDateTime createdAt) {
        return new OperationLog(UUID.randomUUID().toString(), CATEGORY_ADMIN, blankToDefault(action, "ADMIN"),
                ADMIN_ACTOR, clip(target, QUESTION_LIMIT), clip(result, ANSWER_LIMIT), "OK", 0,
                format(createdAt));
    }

    /** 是否命中查询条件：类型为空表示不过滤，关键词匹配操作对象 / 结果 / 操作者 / 动作。 */
    public boolean matches(String category, String keyword) {
        if (category != null && !category.isEmpty() && !category.equals(this.category)) {
            return false;
        }
        if (keyword == null || keyword.isEmpty()) {
            return true;
        }
        return contains(question, keyword) || contains(answer, keyword)
                || contains(actor, keyword) || contains(action, keyword);
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.contains(keyword);
    }

    private static String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    private static String format(LocalDateTime createdAt) {
        return createdAt == null ? now() : createdAt.format(TIME_FORMAT);
    }

    /** 单行化并截断：日志按行落盘，换行与制表符统一替换为空格。 */
    private static String clip(String text, int limit) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim();
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    private static String blankToDefault(String text, String fallback) {
        return text == null || text.isBlank() ? fallback : text;
    }
}
