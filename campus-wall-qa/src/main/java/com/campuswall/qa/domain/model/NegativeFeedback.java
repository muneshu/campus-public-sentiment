package com.campuswall.qa.domain.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 负反馈记录（用户点踩或低评分），供知识缺口识别与「修正入库」闭环使用。
 * <p>同一回答（msgId）只记一条，避免恶意刷踩导致缺口失真；处置后状态变为已修正或已关闭。</p>
 *
 * @param feedbackId 反馈标识
 * @param msgId      被点踩的回答标识
 * @param question   提问原文（提交反馈时按 msgId 关联解析）
 * @param answer     被点踩的 AI 回答
 * @param comment    用户备注（可为空）
 * @param status     处置状态：{@link #STATUS_PENDING} / {@link #STATUS_FIXED} / {@link #STATUS_IGNORED}
 * @param createdAt  反馈时间（yyyy-MM-dd HH:mm:ss）
 */
public record NegativeFeedback(
        String feedbackId,
        String msgId,
        String question,
        String answer,
        String comment,
        String status,
        String createdAt) {

    /** 待处理。 */
    public static final String STATUS_PENDING = "PENDING";
    /** 已修正入库（沉淀为 FAQ）。 */
    public static final String STATUS_FIXED = "FIXED";
    /** 已关闭（经判断回答正确，无需补知识）。 */
    public static final String STATUS_IGNORED = "IGNORED";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 新建一条待处理负反馈。 */
    public static NegativeFeedback pending(String feedbackId, String msgId, String question,
                                           String answer, String comment) {
        return new NegativeFeedback(feedbackId, msgId, clip(question, 500), clip(answer, 800),
                clip(comment, 200), STATUS_PENDING, LocalDateTime.now().format(TIME_FORMAT));
    }

    /** 处置后的新实例（保持原反馈信息不变）。 */
    public NegativeFeedback handled(String nextStatus) {
        return new NegativeFeedback(feedbackId, msgId, question, answer, comment, nextStatus, createdAt);
    }

    /** 反馈时间解析为 LocalDateTime；非法格式返回 {@code null}。 */
    public LocalDateTime createdAtTime() {
        try {
            return createdAt == null || createdAt.isBlank() ? null
                    : LocalDateTime.parse(createdAt, TIME_FORMAT);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String clip(String text, int limit) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').replace('\r', ' ').trim();
        return value.length() <= limit ? value : value.substring(0, limit);
    }
}
