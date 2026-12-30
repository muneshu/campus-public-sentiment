package com.campuswall.qa.domain.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * AI 回答人工复核条目（内容审核队列）。
 * <p>对应管理后台「内容审核」：审核结论为转人工（REVIEW）的回答进入复核队列，
 * 运营可标记通过、标记错误，或将修正后的标准答案沉淀到知识库 FAQ。</p>
 *
 * @param reviewId  复核条目标识（取回答消息 msgId）
 * @param question  用户原始提问
 * @param answer    AI 回答内容
 * @param reason    进入队列的原因（审核结论）
 * @param status    处置状态：{@link #STATUS_PENDING} 待复核 / {@link #STATUS_WRONG} 待修正 /
 *                  {@link #STATUS_FIXED} 已修正 / {@link #STATUS_APPROVED} 已通过
 * @param note      运营备注
 * @param createdAt 入队时间（yyyy-MM-dd HH:mm:ss）
 * @param handledAt 处置时间（未处置为空串）
 */
public record ReviewItem(
        String reviewId,
        String question,
        String answer,
        String reason,
        String status,
        String note,
        String createdAt,
        String handledAt) {

    /** 待人工复核。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 已标记错误，等待修正知识。 */
    public static final String STATUS_WRONG = "WRONG";
    /** 已修正并沉淀到知识库。 */
    public static final String STATUS_FIXED = "FIXED";
    /** 复核通过，回答无误。 */
    public static final String STATUS_APPROVED = "APPROVED";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int QUESTION_LIMIT = 500;
    private static final int ANSWER_LIMIT = 2000;

    /** 新建待复核条目。 */
    public static ReviewItem pending(String reviewId, String question, String answer, String reason) {
        String id = reviewId == null || reviewId.isBlank() ? UUID.randomUUID().toString() : reviewId;
        return new ReviewItem(id, clip(question, QUESTION_LIMIT), clip(answer, ANSWER_LIMIT),
                reason == null || reason.isBlank() ? "REVIEW" : reason,
                STATUS_PENDING, "", now(), "");
    }

    /** 生成一次处置后的新状态。 */
    public ReviewItem handled(String nextStatus, String nextNote) {
        return new ReviewItem(reviewId, question, answer, reason,
                nextStatus == null || nextStatus.isBlank() ? status : nextStatus,
                clip(nextNote, 300), createdAt, now());
    }

    /** 是否命中查询条件：状态为空表示不过滤，关键词匹配提问 / 回答 / 备注。 */
    public boolean matches(String filterStatus, String keyword) {
        if (filterStatus != null && !filterStatus.isEmpty() && !filterStatus.equals(status)) {
            return false;
        }
        if (keyword == null || keyword.isEmpty()) {
            return true;
        }
        return contains(question, keyword) || contains(answer, keyword) || contains(note, keyword);
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.contains(keyword);
    }

    private static String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    private static String clip(String text, int limit) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim();
        return value.length() <= limit ? value : value.substring(0, limit);
    }
}
